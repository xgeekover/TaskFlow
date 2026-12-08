import { Button, Checkbox, Group, MultiSelect, Select, SimpleGrid, Stack, Text, TextInput } from '@mantine/core';
import { useQuery, useQueryClient } from '@tanstack/react-query';
import { type FormEvent, useState } from 'react';
import { useTranslation } from 'react-i18next';

import type { ProjectMember, WorkflowStatus } from '@/features/projects/api';
import { LIMITS } from '@/lib/limits';

import { PRIORITIES, topLevelTasksQuery } from './api';
import { assigneeOptions } from './member-options';
import { useStatusName } from './status';
import {
  assigneeChoice,
  clearFilters,
  hasFilters,
  UNASSIGNED_OPTION,
  withAssigneeChoice,
  withFilter,
} from './view-search';
import type { TaskListParams, TaskViewFilters } from './keys';

interface TaskFilterBarProps {
  /** The project whose top-level tasks the top-level node picker offers (D-132, WBS-12). */
  projectId: string;
  /** The current URL state; every change produces the next one (filters live in the URL — FR-084). */
  search: URLSearchParams;
  onChange: (next: URLSearchParams) => void;
  /** After "reset filters", which then disappears: where the focus should go (NFR-083). */
  onReset?: () => void;
  /** The filters as read from `search`. */
  filters: TaskViewFilters & Partial<Pick<TaskListParams, 'statusIds' | 'dueAfter' | 'dueBefore'>>;
  members: readonly ProjectMember[] | undefined;
  /** The list's status filter (SCR-09); the board shows statuses as its columns instead. */
  statuses?: readonly WorkflowStatus[] | undefined;
  /** The list's due date range (SCR-09). */
  withDueRange?: boolean;
  /** The list's archived view: archived tasks are not in the tree, so there is no top-level node to pick (D-131). */
  archived?: boolean;
}

/** Most important first: a filter is mostly for what needs attention. */
const PRIORITY_CHOICES = [...PRIORITIES].reverse();

/** Values the URL asks for that the choices do not list (an ID from elsewhere) stay visible as they are. */
function withUnknown(options: { value: string; label: string }[], values: readonly string[]) {
  const missing = values.filter((value) => !options.some((option) => option.value === value));
  return [...options, ...missing.map((value) => ({ value, label: value }))];
}

/**
 * The filters of the task list, the board and the timeline (SCR-09, SCR-10, SCR-11 — FR-066, FR-082), with the same
 * meaning in all three: status (list), assignee — "unassigned" is one of its choices, the same dimension (A-20) —,
 * priority, due date range (list), a title search and the hierarchy (D-132, WBS-12): a top-level task with its subtree
 * and leaf tasks only. Different filters combine with AND, the values of one with OR. Each change goes to the URL at
 * once and shows the first page; the search is sent with Enter or its button.
 */
export function TaskFilterBar({
  projectId,
  search,
  onChange,
  onReset,
  filters,
  members,
  statuses,
  withDueRange = false,
  archived = false,
}: TaskFilterBarProps) {
  const { t } = useTranslation('task');
  const { t: tCommon } = useTranslation();
  const statusName = useStatusName();
  const active = hasFilters(search);
  const assignees = [
    { value: UNASSIGNED_OPTION, label: t('filters.unassigned') },
    ...assigneeOptions(members ?? [], null),
  ];
  const assigneeValue = assigneeChoice(filters);

  return (
    <Stack gap="sm">
      <Group justify="space-between" align="center" gap="sm">
        <Text size="sm">{t('filters.hint')}</Text>
        {active ? (
          <Button
            variant="default"
            size="compact-sm"
            onClick={() => {
              onChange(clearFilters(search));
              onReset?.();
            }}
          >
            {t('filters.reset')}
          </Button>
        ) : null}
      </Group>
      <SimpleGrid cols={{ base: 1, sm: 2, lg: 3 }} spacing="sm">
        {statuses !== undefined ? (
          <MultiSelect
            label={t('filters.status')}
            placeholder={filters.statusIds?.length ? undefined : t('filters.any')}
            data={withUnknown(
              statuses.map((status) => ({ value: status.id, label: statusName(status) })),
              filters.statusIds ?? [],
            )}
            value={[...(filters.statusIds ?? [])]}
            onChange={(values) => onChange(withFilter(search, 'statusId', values))}
            maxValues={LIMITS.statusFilterMax}
            searchable
            clearable
            clearButtonProps={{ 'aria-label': tCommon('actions.clear') }}
            nothingFoundMessage={t('filters.nothingFound')}
          />
        ) : null}
        <MultiSelect
          label={t('filters.assignee')}
          placeholder={assigneeValue.length > 0 ? undefined : t('filters.any')}
          data={withUnknown(assignees, assigneeValue)}
          value={assigneeValue}
          onChange={(values) => onChange(withAssigneeChoice(search, values))}
          // "Unassigned" is a flag of its own, not one of the 50 people (contract `TaskAssigneeIdQuery`).
          maxValues={LIMITS.assigneeFilterMax + 1}
          searchable
          clearable
          clearButtonProps={{ 'aria-label': tCommon('actions.clear') }}
          nothingFoundMessage={t('filters.nothingFound')}
          disabled={members === undefined}
        />
        <MultiSelect
          label={t('filters.priority')}
          placeholder={filters.priorities.length > 0 ? undefined : t('filters.any')}
          data={PRIORITY_CHOICES.map((priority) => ({ value: priority, label: t(`priority.${priority}`) }))}
          value={[...filters.priorities]}
          onChange={(values) => onChange(withFilter(search, 'priority', values))}
          clearable
          clearButtonProps={{ 'aria-label': tCommon('actions.clear') }}
        />
        {withDueRange ? (
          <>
            <DateFilter
              label={t('filters.dueAfter')}
              value={filters.dueAfter ?? null}
              onChange={(value) => onChange(withFilter(search, 'dueAfter', value ? [value] : []))}
            />
            <DateFilter
              label={t('filters.dueBefore')}
              value={filters.dueBefore ?? null}
              onChange={(value) => onChange(withFilter(search, 'dueBefore', value ? [value] : []))}
            />
          </>
        ) : null}
        <SearchFilter
          // A new value from the URL (a reset, the back button) starts the input over.
          key={filters.q ?? ''}
          value={filters.q}
          onSubmit={(value) => onChange(withFilter(search, 'q', value ? [value] : []))}
        />
        <RootTaskFilter
          projectId={projectId}
          value={filters.rootTaskId}
          archived={archived}
          onChange={(value) => onChange(withFilter(search, 'rootTaskId', value ? [value] : []))}
        />
        <Checkbox
          label={t('filters.leafOnly')}
          description={t('filters.leafOnlyHint')}
          checked={filters.leafOnly}
          onChange={(event) => onChange(withFilter(search, 'leafOnly', event.currentTarget.checked ? ['true'] : []))}
          style={{ alignSelf: 'center' }}
        />
      </SimpleGrid>
      {withDueRange ? <Text size="xs">{t('filters.dueHint')}</Text> : null}
    </Stack>
  );
}

/** A tree node as a choice: its WBS code and title. */
function nodeLabel(node: { wbsCode?: string | null; title: string }): string {
  return node.wbsCode ? `${node.wbsCode} ${node.title}` : node.title;
}

/**
 * The top-level node picker (D-132): one of the project's top-level tasks, by WBS code and title, narrows the view to
 * it and its subtree (`rootTaskId`). The choices are the tree query's top-level tasks, observed only while the dropdown
 * is open — or, when the address already names a task, until the tree is in the cache once, to show its title — so a
 * view that never filters by it does not load the tree, and a view filtered by it does not reload the whole tree (up
 * to 2,000 nodes) after every change of a task (`refreshTaskViews` refetches active queries only — WBS-12 R1); the
 * cached tree still names the chosen task. A nested task the address names is named from the same tree (R5); one the
 * tree does not hold (an ID from elsewhere, or past its 2,000 nodes) stays visible as it is, and a tree past 2,000
 * nodes says that its last top-level tasks may be missing (R6). In the archived view there is nothing to pick
 * (archived tasks are not in the tree — D-131): the tree is not asked for, and a value the address still carries is
 * the only choice, to be removed (R2).
 */
function RootTaskFilter({
  projectId,
  value,
  archived,
  onChange,
}: {
  projectId: string;
  value: string | null;
  archived: boolean;
  onChange: (value: string | null) => void;
}) {
  const { t } = useTranslation('task');
  const { t: tCommon } = useTranslation();
  const queryClient = useQueryClient();
  const [open, setOpen] = useState(false);
  const query = topLevelTasksQuery(projectId);
  // A disabled observer still reads the cache: the chosen task keeps its name while the tree is not refetched.
  const labelCached = queryClient.getQueryData(query.queryKey) !== undefined;
  const choices = useQuery({ ...query, enabled: !archived && (open || (value !== null && !labelCached)) });
  const known = value === null ? undefined : choices.data?.nodes.find((node) => node.id === value);
  const current = value === null ? [] : [{ value, label: known ? nodeLabel(known) : value }];
  const options = (choices.data?.roots ?? []).map((node) => ({ value: node.id, label: nodeLabel(node) }));
  const settled = choices.data !== undefined || choices.isError;
  const data = archived
    ? current
    : settled
      ? [...options, ...current.filter((item) => !options.some((option) => option.value === item.value))]
      : options;
  const description = archived
    ? t('filters.rootArchived')
    : choices.data?.truncated
      ? t('filters.rootTruncated')
      : t('filters.rootHint');
  return (
    <Select
      label={t('filters.root')}
      description={description}
      placeholder={value ? undefined : t('filters.any')}
      data={data}
      value={value}
      onChange={onChange}
      onDropdownOpen={() => setOpen(true)}
      onDropdownClose={() => setOpen(false)}
      searchable
      clearable
      clearButtonProps={{ 'aria-label': tCommon('actions.clear') }}
      nothingFoundMessage={
        choices.isError ? t('filters.rootLoadFailed') : settled ? t('filters.nothingFound') : tCommon('loading')
      }
      disabled={archived && value === null}
    />
  );
}

function DateFilter({
  label,
  value,
  onChange,
}: {
  label: string;
  value: string | null;
  onChange: (value: string | null) => void;
}) {
  return (
    <TextInput
      type="date"
      label={label}
      min={LIMITS.dateMin}
      max={LIMITS.dateMax}
      value={value ?? ''}
      // Browsers hand over a whole date or nothing; nothing clears the filter.
      onChange={(event) => onChange(event.currentTarget.value || null)}
    />
  );
}

function SearchFilter({ value, onSubmit }: { value: string | null; onSubmit: (value: string | null) => void }) {
  const { t } = useTranslation('task');
  const [draft, setDraft] = useState(value ?? '');

  const submit = (event: FormEvent<HTMLFormElement>) => {
    event.preventDefault();
    const trimmed = draft.trim();
    onSubmit(trimmed === '' ? null : trimmed);
  };

  return (
    <form role="search" aria-label={t('filters.search')} noValidate onSubmit={submit}>
      <TextInput
        type="search"
        label={t('filters.search')}
        description={t('filters.searchHint', LIMITS)}
        value={draft}
        maxLength={LIMITS.searchQueryMax}
        onChange={(event) => setDraft(event.currentTarget.value)}
        inputContainer={(input) => (
          <Group gap="xs" wrap="nowrap" align="flex-start">
            <div style={{ flex: 1 }}>{input}</div>
            <Button type="submit" variant="default">
              {t('filters.searchSubmit')}
            </Button>
          </Group>
        )}
      />
    </form>
  );
}
