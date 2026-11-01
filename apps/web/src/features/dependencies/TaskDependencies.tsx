import { zodResolver } from '@hookform/resolvers/zod';
import { Anchor, Badge, Button, Group, List, Select, Skeleton, Stack, Text, Title, VisuallyHidden } from '@mantine/core';
import { useQuery, useQueryClient } from '@tanstack/react-query';
import { type ComponentType, useEffect, useRef, useState } from 'react';
import { Controller, useForm } from 'react-hook-form';
import { useTranslation } from 'react-i18next';
import { Link } from 'react-router';
import { z } from 'zod';

import { describeError } from '@/api/error-messages';
import { type ErrorCode, isApiError } from '@/api/errors';
import { applyServerErrors } from '@/api/form-errors';
import { ErrorAlert } from '@/components/ErrorAlert';
import { AlertIcon, CancelledIcon, DoneIcon, InProgressIcon, NotStartedIcon } from '@/components/icons';
import { useErrorText } from '@/components/use-error-text';
import { useProjectTaskSearch } from '@/features/milestones/task-search';
import { refreshProject } from '@/features/projects/api';
import { ArchivedBadge } from '@/features/projects/ProjectBadges';
import type { StatusCategory, Task, TaskRef } from '@/features/tasks/api';
import { taskPath } from '@/features/tasks/paths';
import { useTranslateMessage } from '@/i18n/messages';
import { LIMITS } from '@/lib/limits';
import { notifyError, notifySuccess } from '@/lib/notify';

import { dependenciesQuery, type TaskDependency, useAddDependency, useRemoveDependency } from './api';

const CATEGORY_ICONS: Record<StatusCategory, ComponentType<{ size?: number }>> = {
  NOT_STARTED: NotStartedIcon,
  IN_PROGRESS: InProgressIcon,
  DONE: DoneIcon,
  CANCELLED: CancelledIcon,
};

const addSchema = z.object({ predecessorTaskId: z.string().min(1, 'dependency:add.required') });
type AddValues = z.infer<typeof addSchema>;

/** The add form's picker, focused after a removal leaves no other control to go to. */
const PICKER_ID = 'task-dependencies-picker';
const SECTION_HEADING_ID = 'task-dependencies-heading';

function removeButtonId(dependency: Pick<TaskDependency, 'id'>): string {
  return `task-dependency-${dependency.id}-remove`;
}

/** Some refusals read better in this section's own words (FR-105); the others keep the error code's text. */
const ERROR_MESSAGES = {
  LIMIT_EXCEEDED: 'dependency:errors.limitExceeded',
  TASK_ARCHIVED: 'dependency:errors.archived',
} as const;

/** The refusals about the chosen predecessor, said under the picker (FR-105). */
const PICKER_CODES: ReadonlySet<ErrorCode> = new Set<ErrorCode>([
  'DEPENDENCY_CYCLE',
  'DEPENDENCY_ALREADY_EXISTS',
  'LIMIT_EXCEEDED',
  'TASK_ARCHIVED',
  'TASK_NOT_IN_PROJECT',
]);

interface TaskDependenciesProps {
  task: Task;
  /** MEMBER or above, task and project not archived (FR-105). Otherwise the lists are read-only. */
  editable: boolean;
}

/**
 * SCR-14 dependencies (FR-105, FR-106 — P1): the predecessors this task waits for and the successors waiting for it,
 * each with the other task's title, status category, "archived" and the schedule conflict as icon + text. Members add a
 * predecessor from the project's tasks and remove a dependency from either end. The server decides — a cycle
 * (`DEPENDENCY_CYCLE`), a duplicate, the limit of 100, an archived task — and its answer is shown under the picker.
 */
export function TaskDependencies({ task, editable }: TaskDependenciesProps) {
  const { t } = useTranslation('dependency');
  const { t: tCommon } = useTranslation();
  const queryClient = useQueryClient();
  const errorText = useErrorText();
  const dependencies = useQuery(dependenciesQuery(task.id));
  const remove = useRemoveDependency(task);
  // After a removal the item goes away: the focus moves to the next item's button, or the add picker / heading.
  const focusAfter = useRef<string | null>(null);
  const data = dependencies.data;

  useEffect(() => {
    if (focusAfter.current && !remove.isPending) {
      const target =
        document.getElementById(focusAfter.current) ??
        document.getElementById(PICKER_ID) ??
        document.getElementById(SECTION_HEADING_ID);
      focusAfter.current = null;
      target?.focus();
    }
  }, [data, remove.isPending]);

  if (dependencies.isPending) {
    return (
      <Stack gap="xs" role="status">
        <VisuallyHidden>{tCommon('loading')}</VisuallyHidden>
        {[0, 1].map((index) => (
          <Skeleton key={index} height={28} aria-hidden="true" />
        ))}
      </Stack>
    );
  }
  if (!data) {
    return <ErrorAlert error={dependencies.error} onRetry={() => void dependencies.refetch()} />;
  }

  const all = [...data.predecessors, ...data.successors];
  const total = all.length;

  const removeOne = (dependency: TaskDependency, other: TaskRef) => {
    const index = all.findIndex((item) => item.id === dependency.id);
    const next = all[index + 1] ?? all[index - 1];
    focusAfter.current = next ? removeButtonId(next) : PICKER_ID;
    remove.mutate(dependency.id, {
      onSuccess: () => notifySuccess(t('removed', { title: other.title })),
      onError: (error) => {
        if (isApiError(error, 'RESOURCE_NOT_FOUND')) {
          notifySuccess(t('removeGone', { title: other.title }));
          return;
        }
        if (isApiError(error, 'ACCESS_DENIED') || isApiError(error, 'PROJECT_ARCHIVED')) {
          void refreshProject(queryClient, task.projectId);
        }
        notifyError(errorText(error, ERROR_MESSAGES).message);
      },
    });
  };

  return (
    <Stack gap="md">
      <Text size="sm">{t('description')}</Text>
      <Text size="sm">{t('count', { count: total, ...LIMITS })}</Text>
      <Stack gap={6}>
        <Title order={3} size="h5">
          {t('predecessors')}
        </Title>
        {data.predecessors.length === 0 ? (
          <Text size="sm">{t('noPredecessors')}</Text>
        ) : (
          <List size="sm" spacing={6} listStyleType="none" p={0}>
            {data.predecessors.map((dependency) => (
              <DependencyItem
                key={dependency.id}
                dependency={dependency}
                side="predecessor"
                editable={editable}
                removing={remove.isPending && remove.variables === dependency.id}
                onRemove={removeOne}
              />
            ))}
          </List>
        )}
      </Stack>
      <Stack gap={6}>
        <Title order={3} size="h5">
          {t('successors')}
        </Title>
        {data.successors.length === 0 ? (
          <Text size="sm">{t('noSuccessors')}</Text>
        ) : (
          <List size="sm" spacing={6} listStyleType="none" p={0}>
            {data.successors.map((dependency) => (
              <DependencyItem
                key={dependency.id}
                dependency={dependency}
                side="successor"
                editable={editable}
                removing={remove.isPending && remove.variables === dependency.id}
                onRemove={removeOne}
              />
            ))}
          </List>
        )}
      </Stack>
      {editable ? (
        total >= LIMITS.dependenciesPerTaskMax ? (
          <Text size="sm">{t('add.limitReached', LIMITS)}</Text>
        ) : (
          <AddPredecessor
            task={task}
            excluded={new Set([task.id, ...data.predecessors.map((dependency) => dependency.predecessorTaskId)])}
          />
        )
      ) : (
        <Text size="sm">{t('readOnly')}</Text>
      )}
    </Stack>
  );
}

interface DependencyItemProps {
  dependency: TaskDependency;
  /** Which end the other task is: this task's predecessor or its successor. */
  side: 'predecessor' | 'successor';
  editable: boolean;
  removing: boolean;
  onRemove: (dependency: TaskDependency, other: TaskRef) => void;
}

/** The other task of a dependency: title (a link), status category and "archived" in text, the conflict as icon + text. */
function DependencyItem({ dependency, side, editable, removing, onRemove }: DependencyItemProps) {
  const { t } = useTranslation('dependency');
  const { t: tTask } = useTranslation('task');
  const other = side === 'predecessor' ? dependency.predecessor : dependency.successor;
  const Icon = CATEGORY_ICONS[other.statusCategory];
  const conflictDetail = side === 'predecessor' ? t('conflictPredecessor') : t('conflictSuccessor');
  return (
    <List.Item>
      <Group gap="xs" wrap="wrap" align="center">
        <Anchor component={Link} to={taskPath(other.id)} size="sm">
          {other.title}
        </Anchor>
        <Badge variant="default" tt="none" leftSection={<Icon size={12} />}>
          {t('category', { category: tTask(`category.${other.statusCategory}`) })}
        </Badge>
        {other.archived ? <ArchivedBadge label={tTask('archivedBadge')} /> : null}
        {dependency.scheduleConflict ? (
          <Badge
            variant="default"
            tt="none"
            leftSection={<AlertIcon size={12} color="var(--mantine-color-orange-9)" />}
            title={conflictDetail}
          >
            {t('conflict')}
            <VisuallyHidden>{`: ${conflictDetail}`}</VisuallyHidden>
          </Badge>
        ) : null}
        {editable ? (
          <Button
            id={removeButtonId(dependency)}
            size="compact-xs"
            variant="default"
            aria-label={t('removeFor', { title: other.title })}
            loading={removing}
            onClick={() => onRemove(dependency, other)}
          >
            {t('remove')}
          </Button>
        ) : null}
      </Group>
    </List.Item>
  );
}

interface AddPredecessorProps {
  task: Task;
  /** The task itself and its predecessors: not offered (a self loop is a cycle, a pair again is a duplicate). */
  excluded: ReadonlySet<string>;
}

/** "Add a predecessor": a task of the project, searched by title on the server (projects have no task limit). */
function AddPredecessor({ task, excluded }: AddPredecessorProps) {
  const { t } = useTranslation('dependency');
  const { t: tCommon } = useTranslation();
  const queryClient = useQueryClient();
  const translate = useTranslateMessage();
  const add = useAddDependency(task);
  const [search, setSearch] = useState('');
  const [formError, setFormError] = useState<unknown>(null);
  const [chosen, setChosen] = useState<{ id: string; title: string } | null>(null);
  // The project's tasks are searched only once the picker is opened — not on every view of a task.
  const [opened, setOpened] = useState(false);
  const found = useProjectTaskSearch(task.projectId, search, opened);
  const form = useForm<AddValues>({ resolver: zodResolver(addSchema), defaultValues: { predecessorTaskId: '' } });
  const candidates = found.tasks.filter((candidate) => !excluded.has(candidate.id));
  const data = candidates.map((candidate) => ({ value: candidate.id, label: candidate.title }));
  if (chosen && !data.some((option) => option.value === chosen.id)) {
    data.unshift({ value: chosen.id, label: chosen.title });
  }

  const submit = form.handleSubmit(({ predecessorTaskId }) => {
    setFormError(null);
    const title = chosen?.title ?? '';
    add.mutate(predecessorTaskId, {
      onSuccess: () => {
        notifySuccess(t('add.added', { title }));
        setChosen(null);
        setSearch('');
        form.reset({ predecessorTaskId: '' });
      },
      onError: (error) => {
        if (isApiError(error, 'ACCESS_DENIED') || isApiError(error, 'PROJECT_ARCHIVED')) {
          void refreshProject(queryClient, task.projectId);
        }
        if (isApiError(error) && error.code !== null && PICKER_CODES.has(error.code)) {
          form.setError(
            'predecessorTaskId',
            { type: 'server', message: describeError(error, ERROR_MESSAGES).message },
            { shouldFocus: true },
          );
          return;
        }
        if (!applyServerErrors(error, form.setError, ['predecessorTaskId'])) {
          setFormError(error);
        }
      },
    });
  });

  return (
    <form noValidate onSubmit={(event) => void submit(event)}>
      <Stack gap="sm">
        <Title order={3} size="h5">
          {t('add.title')}
        </Title>
        {formError ? <ErrorAlert error={formError} focusOnShow /> : null}
        <Group align="flex-end" gap="sm" wrap="wrap">
          <Controller
            control={form.control}
            name="predecessorTaskId"
            render={({ field, fieldState }) => (
              <Select
                ref={field.ref}
                id={PICKER_ID}
                label={t('add.picker')}
                description={t('add.pickerHint')}
                placeholder={t('add.placeholder')}
                data={data}
                value={field.value || null}
                onChange={(value) => {
                  const option = data.find((item) => item.value === value);
                  setChosen(option ? { id: option.value, title: option.label } : null);
                  field.onChange(value ?? '');
                }}
                onBlur={field.onBlur}
                searchable
                searchValue={search}
                onSearchChange={setSearch}
                onDropdownOpen={() => setOpened(true)}
                clearable
                clearButtonProps={{ 'aria-label': tCommon('actions.clear') }}
                nothingFoundMessage={found.loading ? tCommon('loading') : t('add.nothingFound')}
                error={translate(fieldState.error?.message)}
                style={{ flex: 1, minWidth: 260 }}
              />
            )}
          />
          <Button type="submit" loading={add.isPending}>
            {t('add.submit')}
          </Button>
        </Group>
      </Stack>
    </form>
  );
}
