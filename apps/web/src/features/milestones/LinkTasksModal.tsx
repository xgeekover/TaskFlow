import { zodResolver } from '@hookform/resolvers/zod';
import { Alert, Button, Group, List, Modal, MultiSelect, Stack, Text } from '@mantine/core';
import { useQueryClient } from '@tanstack/react-query';
import { useState } from 'react';
import { Controller, useForm } from 'react-hook-form';
import { useTranslation } from 'react-i18next';
import { z } from 'zod';

import { isApiError } from '@/api/errors';
import { ErrorAlert } from '@/components/ErrorAlert';
import { InfoIcon } from '@/components/icons';
import { type Project, refreshProject } from '@/features/projects/api';
import { taskQuery, type TaskSummary } from '@/features/tasks/api';
import { useTranslateMessage } from '@/i18n/messages';
import { LIMITS } from '@/lib/limits';

import { type Milestone, type MilestoneRef, refreshMilestones } from './api';
import { relinkTasks, type TaskToMove } from './relink';
import { useProjectTaskSearch } from './task-search';

const linkSchema = z.object({
  taskIds: z
    .array(z.string())
    .min(1, 'milestone:link.required')
    .max(LIMITS.milestoneLinkTasksMax, 'milestone:link.tooMany'),
});

type LinkValues = z.infer<typeof linkSchema>;

/** What the dialog knows of a chosen task: its title and the milestone it is linked to now. */
interface Chosen {
  id: string;
  title: string;
  milestone: MilestoneRef | null;
}

function chosenOf(task: Pick<TaskSummary, 'id' | 'title' | 'milestone'>): Chosen {
  return { id: task.id, title: task.title, milestone: task.milestone };
}

/** The chosen tasks that are linked to another milestone — each must be unlinked there first (D-047). */
function movesOf(taskIds: readonly string[], chosen: ReadonlyMap<string, Chosen>, milestoneId: string): TaskToMove[] {
  return taskIds.flatMap((id) => {
    const task = chosen.get(id);
    return task?.milestone && task.milestone.id !== milestoneId
      ? [{ taskId: id, title: task.title, fromMilestoneId: task.milestone.id, fromName: task.milestone.name }]
      : [];
  });
}

interface LinkTasksModalProps {
  opened: boolean;
  /** Every opening starts from an empty choice. */
  sessionKey: number;
  project: Project;
  milestone: Milestone;
  onClose: () => void;
  onLinked: (milestone: Milestone, count: number) => void;
}

/**
 * Links tasks of the project to a milestone (FR-124 — MEMBER and above), several at once, all or nothing. A task
 * already linked to another milestone is never moved silently (D-047): the dialog names it before anything is sent —
 * `TaskSummary.milestone` says where each task is (D-065) — and asks "unlink from the current milestone and link
 * here?"; agreed, it unlinks those first and then links. When the links changed meanwhile (409
 * `TASK_ALREADY_IN_MILESTONE`, which does not say which task), the chosen tasks are read again and the question is
 * asked again with what is true now.
 */
export function LinkTasksModal({ opened, sessionKey, project, milestone, onClose, onLinked }: LinkTasksModalProps) {
  const { t } = useTranslation('milestone');
  const { t: tCommon } = useTranslation();

  return (
    <Modal
      opened={opened}
      onClose={onClose}
      title={t('link.title', { name: milestone.name })}
      closeButtonProps={{ 'aria-label': tCommon('actions.close') }}
      size="lg"
    >
      <LinkTasksForm
        key={sessionKey}
        project={project}
        milestone={milestone}
        onCancel={onClose}
        onLinked={onLinked}
      />
    </Modal>
  );
}

interface Failure {
  error: unknown;
  lines: string[];
}

function LinkTasksForm({
  project,
  milestone,
  onCancel,
  onLinked,
}: Pick<LinkTasksModalProps, 'project' | 'milestone' | 'onLinked'> & { onCancel: () => void }) {
  const { t } = useTranslation('milestone');
  const { t: tCommon } = useTranslation();
  const queryClient = useQueryClient();
  const translate = useTranslateMessage();
  const form = useForm<LinkValues>({ resolver: zodResolver(linkSchema), defaultValues: { taskIds: [] } });
  const [search, setSearch] = useState('');
  const [chosen, setChosen] = useState<ReadonlyMap<string, Chosen>>(() => new Map());
  const [confirming, setConfirming] = useState<TaskToMove[] | null>(null);
  const [rechecked, setRechecked] = useState(false);
  const [failure, setFailure] = useState<Failure | null>(null);
  const [pending, setPending] = useState(false);
  const found = useProjectTaskSearch(project.id, search);
  // Tasks already in this milestone are not offered; the chosen ones stay listed (their pills need a label).
  const candidates = found.tasks.filter((task) => task.milestone?.id !== milestone.id);
  const options = new Map<string, Chosen>([...chosen, ...candidates.map((task) => [task.id, chosenOf(task)] as const)]);
  const data = [...options.values()].map((task) => ({
    value: task.id,
    label:
      task.milestone && task.milestone.id !== milestone.id
        ? t('link.optionElsewhere', { title: task.title, milestone: task.milestone.name })
        : task.title,
  }));

  const run = async (taskIds: string[], moves: TaskToMove[]) => {
    setPending(true);
    setFailure(null);
    const outcome = await relinkTasks(milestone.id, taskIds, moves);
    // Whatever happened, links may have changed: every view and the milestones' counts are loaded again.
    await refreshMilestones(queryClient, project.id).catch(() => undefined);
    if (outcome.kind === 'linked') {
      setPending(false);
      onLinked(outcome.milestone, taskIds.length);
      return;
    }
    const { error } = outcome;
    if (outcome.kind === 'linkFailed' && isApiError(error, 'TASK_ALREADY_IN_MILESTONE')) {
      // Linked elsewhere meanwhile — which one is not said (D-065): read the chosen tasks again and ask again.
      const fresh = await Promise.all(
        taskIds.map((id) => queryClient.fetchQuery({ ...taskQuery(id), staleTime: 0 }).catch(() => null)),
      );
      const next = new Map(chosen);
      for (const task of fresh) {
        if (task) {
          next.set(task.id, chosenOf(task));
        }
      }
      setChosen(next);
      setRechecked(true);
      setPending(false);
      const freshMoves = movesOf(taskIds, next, milestone.id);
      setConfirming(freshMoves.length > 0 ? freshMoves : null);
      return;
    }
    if (isApiError(error, 'ACCESS_DENIED') || isApiError(error, 'PROJECT_ARCHIVED')) {
      void refreshProject(queryClient, project.id);
    }
    const lines =
      outcome.kind === 'unlinkFailed'
        ? [
            t('link.unlinkFailed', { title: outcome.task.title }),
            ...(outcome.unlinked.length > 0
              ? [t('link.partlyUnlinked', { titles: outcome.unlinked.map((task) => task.title).join(', ') })]
              : []),
          ]
        : outcome.unlinked.length > 0
          ? [t('link.linkFailedAfterUnlink', { titles: outcome.unlinked.map((task) => task.title).join(', ') })]
          : [];
    setFailure({ error, lines });
    setConfirming(null);
    setPending(false);
  };

  const submit = form.handleSubmit(({ taskIds }) => {
    const moves = movesOf(taskIds, chosen, milestone.id);
    if (moves.length > 0) {
      setConfirming(moves);
      return;
    }
    void run(taskIds, []);
  });

  if (confirming) {
    return (
      <Stack gap="md">
        {rechecked ? (
          <Alert color="yellow" variant="light" icon={<InfoIcon />}>
            <Text size="sm">{t('link.recheckedNotice')}</Text>
          </Alert>
        ) : null}
        <Text fw={700}>{t('link.confirmTitle')}</Text>
        <Text size="sm">{t('link.confirmDescription')}</Text>
        <List size="sm" spacing={4}>
          {confirming.map((move) => (
            <List.Item key={move.taskId}>{t('link.confirmItem', { title: move.title, milestone: move.fromName })}</List.Item>
          ))}
        </List>
        <Text fw={700}>{t('link.confirmQuestion')}</Text>
        <Group justify="flex-end" gap="sm">
          <Button variant="default" onClick={() => setConfirming(null)} disabled={pending}>
            {t('link.back')}
          </Button>
          <Button loading={pending} data-autofocus onClick={() => void run(form.getValues('taskIds'), confirming)}>
            {t('link.confirmSubmit')}
          </Button>
        </Group>
      </Stack>
    );
  }

  return (
    <form noValidate onSubmit={(event) => void submit(event)}>
      <Stack gap="md">
        {rechecked ? (
          <Alert color="yellow" variant="light" icon={<InfoIcon />}>
            <Text size="sm">{t('link.recheckedNotice')}</Text>
          </Alert>
        ) : null}
        {failure ? (
          <ErrorAlert error={failure.error} focusOnShow>
            {failure.lines.map((line) => (
              <Text key={line} size="sm">
                {line}
              </Text>
            ))}
          </ErrorAlert>
        ) : null}
        <Controller
          control={form.control}
          name="taskIds"
          render={({ field, fieldState }) => (
            <MultiSelect
              ref={field.ref}
              label={t('link.tasks')}
              description={t('link.tasksHint', LIMITS)}
              data={data}
              value={field.value}
              onChange={(ids) => {
                setChosen((current) => {
                  const next = new Map<string, Chosen>();
                  for (const id of ids) {
                    const task = current.get(id) ?? options.get(id);
                    if (task) {
                      next.set(id, task);
                    }
                  }
                  return next;
                });
                field.onChange(ids);
              }}
              onBlur={field.onBlur}
              searchable
              searchValue={search}
              onSearchChange={setSearch}
              hidePickedOptions
              maxValues={LIMITS.milestoneLinkTasksMax}
              nothingFoundMessage={found.loading ? tCommon('loading') : t('link.nothingFound')}
              data-autofocus
              error={translate(fieldState.error?.message)}
            />
          )}
        />
        <Group justify="flex-end" gap="sm">
          <Button variant="default" onClick={onCancel} disabled={pending}>
            {tCommon('actions.cancel')}
          </Button>
          <Button type="submit" loading={pending}>
            {t('link.submit')}
          </Button>
        </Group>
      </Stack>
    </form>
  );
}
