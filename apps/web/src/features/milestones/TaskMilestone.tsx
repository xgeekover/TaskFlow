import { zodResolver } from '@hookform/resolvers/zod';
import { Anchor, Button, Group, Modal, Select, Skeleton, Stack, Text, VisuallyHidden } from '@mantine/core';
import { useQuery, useQueryClient } from '@tanstack/react-query';
import { useState } from 'react';
import { Controller, useForm, useWatch } from 'react-hook-form';
import { useTranslation } from 'react-i18next';
import { Link } from 'react-router';
import { z } from 'zod';

import { isApiError } from '@/api/errors';
import { ErrorAlert } from '@/components/ErrorAlert';
import { useErrorText } from '@/components/use-error-text';
import { useFormatters } from '@/features/account/use-formatters';
import { refreshProject } from '@/features/projects/api';
import { projectViewPath } from '@/features/projects/paths';
import { refreshTaskViews, type Task, taskKeys } from '@/features/tasks/api';
import { useTranslateMessage } from '@/i18n/messages';
import { notifyError, notifySuccess } from '@/lib/notify';

import { milestonesQuery, unlinkMilestoneTask } from './api';
import { MilestoneIcon } from './MilestoneIcon';
import { relinkTasks } from './relink';

const chooseSchema = z.object({ milestoneId: z.string().min(1, 'milestone:task.chooseRequired') });
type ChooseValues = z.infer<typeof chooseSchema>;

interface TaskMilestoneProps {
  task: Task;
  /** MEMBER or above, task and project not archived (FR-124). */
  editable: boolean;
}

/**
 * SCR-14 milestone of a task (FR-124): which milestone it is linked to (an archived one too — the link stays, D-064),
 * and for members linking, changing and unlinking. A task has one milestone at most and is never moved silently:
 * changing it asks "unlink from the current milestone and link here?" and then does both (D-047). Links change no task
 * `version` (D-064), so the task and its views are reloaded afterwards.
 */
export function TaskMilestone({ task, editable }: TaskMilestoneProps) {
  const { t } = useTranslation('milestone');
  const queryClient = useQueryClient();
  const errorText = useErrorText();
  const [session, setSession] = useState<{ key: number; open: boolean } | null>(null);
  const [unlinking, setUnlinking] = useState(false);
  const current = task.milestone;

  const unlink = () => {
    if (!current || unlinking) {
      return;
    }
    setUnlinking(true);
    unlinkMilestoneTask(current.id, task.id)
      .then(
        () => notifySuccess(t('task.unlinked', { name: current.name })),
        (error: unknown) => {
          if (isApiError(error, 'RESOURCE_NOT_FOUND')) {
            notifyError(t('task.changedElsewhere'));
            return;
          }
          if (isApiError(error, 'ACCESS_DENIED') || isApiError(error, 'PROJECT_ARCHIVED')) {
            void refreshProject(queryClient, task.projectId);
          }
          notifyError(errorText(error).message);
        },
      )
      .then(() => refreshTaskViews(queryClient, task, { keepDetail: false }))
      .catch(() => undefined)
      .finally(() => setUnlinking(false));
  };

  return (
    <Stack gap="sm">
      {current ? (
        <Group gap={6} wrap="wrap" align="center">
          <MilestoneIcon size={14} color="var(--mantine-color-violet-7)" />
          <Text size="sm">{t('task.current', { name: current.name })}</Text>
          <Anchor
            component={Link}
            to={`${projectViewPath(task.projectId, 'milestones')}?milestone=${current.id}`}
            size="sm"
          >
            {t('task.openList')}
          </Anchor>
        </Group>
      ) : (
        <Text size="sm">{t('task.none')}</Text>
      )}
      {editable ? (
        <Group gap="sm">
          <Button variant="default" onClick={() => setSession({ key: Date.now(), open: true })}>
            {current ? t('task.change') : t('task.link')}
          </Button>
          {current ? (
            <Button variant="default" loading={unlinking} onClick={unlink}>
              {t('task.unlink')}
            </Button>
          ) : null}
        </Group>
      ) : null}
      {editable ? (
        <ChooseMilestoneModal
          opened={session?.open ?? false}
          sessionKey={session?.key ?? 0}
          task={task}
          onClose={() => setSession((open) => (open ? { ...open, open: false } : null))}
        />
      ) : null}
    </Stack>
  );
}

interface ChooseMilestoneModalProps {
  opened: boolean;
  sessionKey: number;
  task: Task;
  onClose: () => void;
}

function ChooseMilestoneModal({ opened, sessionKey, task, onClose }: ChooseMilestoneModalProps) {
  const { t } = useTranslation('milestone');
  const { t: tCommon } = useTranslation();
  return (
    <Modal
      opened={opened}
      onClose={onClose}
      title={t('task.dialogTitle', { title: task.title })}
      closeButtonProps={{ 'aria-label': tCommon('actions.close') }}
    >
      {opened ? <ChooseMilestoneForm key={sessionKey} task={task} onDone={onClose} onCancel={onClose} /> : null}
    </Modal>
  );
}

function ChooseMilestoneForm({ task, onDone, onCancel }: { task: Task; onDone: () => void; onCancel: () => void }) {
  const { t } = useTranslation('milestone');
  const { t: tCommon } = useTranslation();
  const queryClient = useQueryClient();
  const translate = useTranslateMessage();
  const { date } = useFormatters();
  const milestones = useQuery(milestonesQuery(task.projectId));
  const form = useForm<ChooseValues>({ resolver: zodResolver(chooseSchema), defaultValues: { milestoneId: '' } });
  const chosenId = useWatch({ control: form.control, name: 'milestoneId' });
  const [failure, setFailure] = useState<{ error: unknown; line: string | null } | null>(null);
  const [pending, setPending] = useState(false);
  const current = task.milestone;
  const options = (milestones.data ?? [])
    .filter((milestone) => milestone.id !== current?.id)
    .map((milestone) => ({
      value: milestone.id,
      label: `${milestone.name} (${date(milestone.dueDate)})`,
      name: milestone.name,
    }));
  const chosen = options.find((option) => option.value === chosenId) ?? null;
  // An active list without the current milestone means it is archived (the link stays — FR-123).
  const currentArchived = current !== null && milestones.isSuccess && !milestones.data.some((m) => m.id === current.id);

  const submit = form.handleSubmit(async ({ milestoneId }) => {
    const target = options.find((option) => option.value === milestoneId);
    if (!target) {
      return;
    }
    setPending(true);
    setFailure(null);
    const moves = current
      ? [{ taskId: task.id, title: task.title, fromMilestoneId: current.id, fromName: current.name }]
      : [];
    const outcome = await relinkTasks(milestoneId, [task.id], moves);
    // The task shows its milestone; every view and the milestones' counts follow (D-064).
    await refreshTaskViews(queryClient, task, { keepDetail: false }).catch(() => undefined);
    setPending(false);
    if (outcome.kind === 'linked') {
      notifySuccess(t('task.linked', { name: target.name }));
      onDone();
      return;
    }
    const { error } = outcome;
    if (isApiError(error, 'ACCESS_DENIED') || isApiError(error, 'PROJECT_ARCHIVED')) {
      void refreshProject(queryClient, task.projectId);
    }
    if (outcome.kind === 'linkFailed' && isApiError(error, 'TASK_ALREADY_IN_MILESTONE')) {
      // Linked elsewhere meanwhile: the task (reloaded above) shows where it is now; nothing is moved silently.
      await queryClient.refetchQueries({ queryKey: taskKeys.detail(task.id), exact: true }).catch(() => undefined);
      setFailure({ error, line: t('task.changedElsewhere') });
      return;
    }
    const unlinkedFirst = outcome.kind === 'linkFailed' && outcome.unlinked.length > 0 && current;
    setFailure({
      error,
      line: unlinkedFirst ? t('task.unlinkedNotLinked', { from: current.name, to: target.name }) : null,
    });
  });

  if (milestones.isPending) {
    return (
      <Stack gap="xs" role="status">
        <VisuallyHidden>{tCommon('loading')}</VisuallyHidden>
        <Skeleton height={36} aria-hidden="true" />
      </Stack>
    );
  }
  if (milestones.isError) {
    return <ErrorAlert error={milestones.error} onRetry={() => void milestones.refetch()} />;
  }

  return (
    <form noValidate onSubmit={(event) => void submit(event)}>
      <Stack gap="md">
        {failure ? (
          <ErrorAlert error={failure.error} focusOnShow>
            {failure.line ? <Text size="sm">{failure.line}</Text> : null}
          </ErrorAlert>
        ) : null}
        {current ? (
          <Text size="sm">
            {currentArchived ? t('task.currentArchived', { name: current.name }) : t('task.current', { name: current.name })}
          </Text>
        ) : null}
        {options.length === 0 ? (
          <Text size="sm">{t('task.noMilestones')}</Text>
        ) : (
          <Controller
            control={form.control}
            name="milestoneId"
            render={({ field, fieldState }) => (
              <Select
                ref={field.ref}
                label={t('task.choose')}
                description={t('task.chooseHint')}
                data={options.map(({ value, label }) => ({ value, label }))}
                value={field.value || null}
                onChange={(value) => field.onChange(value ?? '')}
                onBlur={field.onBlur}
                searchable
                allowDeselect={false}
                data-autofocus
                error={translate(fieldState.error?.message)}
              />
            )}
          />
        )}
        {current && chosen ? (
          <Text size="sm" fw={700}>
            {t('task.moveQuestion', { from: current.name, to: chosen.name })}
          </Text>
        ) : null}
        <Group justify="flex-end" gap="sm">
          <Button variant="default" onClick={onCancel} disabled={pending}>
            {tCommon('actions.cancel')}
          </Button>
          {options.length > 0 ? (
            <Button type="submit" loading={pending}>
              {current && chosen ? t('task.moveSubmit') : t('task.submit')}
            </Button>
          ) : null}
        </Group>
      </Stack>
    </form>
  );
}
