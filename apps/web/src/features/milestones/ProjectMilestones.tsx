import { Button, Group, SegmentedControl, Skeleton, Stack, Table, Text, Title, VisuallyHidden } from '@mantine/core';
import { useQuery, useQueryClient } from '@tanstack/react-query';
import { useEffect, useMemo, useRef, useState } from 'react';
import { useTranslation } from 'react-i18next';
import { useSearchParams } from 'react-router';

import { isApiError } from '@/api/errors';
import { ConfirmDialog } from '@/components/ConfirmDialog';
import { ConflictDialog } from '@/components/ConflictDialog';
import { ErrorAlert } from '@/components/ErrorAlert';
import { Section } from '@/components/Section';
import { useErrorText } from '@/components/use-error-text';
import { useFormatters } from '@/features/account/use-formatters';
import { type Project, refreshProject } from '@/features/projects/api';
import { canManageProject, canWriteTasks } from '@/features/projects/permissions';
import { ArchivedBadge, ProjectProgress } from '@/features/projects/ProjectBadges';
import { LIMITS } from '@/lib/limits';
import { notifyError, notifySuccess } from '@/lib/notify';
import { ARCHIVED_PARAM, PAGE_PARAM, readArchived, readPage, withParam } from '@/lib/search-params';

import { type Milestone, milestonesQuery, refreshMilestones, useSetMilestoneArchived, useUpdateMilestone } from './api';
import { MilestoneStatusBadge } from './MilestoneBadges';
import { type MilestoneChanges, MilestoneFormModal } from './MilestoneFormModal';
import { MILESTONE_TASKS_ID, MilestoneTasks } from './MilestoneTasks';

/** The milestone whose linked tasks are shown, in the URL so it can be linked to (`?milestone=<id>`). */
export const MILESTONE_PARAM = 'milestone';

const SECTION_ID = 'milestones';
const HEADING_ID = `${SECTION_ID}-heading`;

/** An edit dialog session: every opening starts from a fresh form. */
interface Editing {
  target: Milestone | null;
  key: number;
  open: boolean;
}

/** A confirmation that stays mounted while it closes (focus return); `open` is what shows it. */
interface Pending<T> {
  value: T;
  open: boolean;
}

function actionId(milestone: Pick<Milestone, 'id'>, action: 'edit' | 'status' | 'archive' | 'restore' | 'tasks') {
  return `milestone-${milestone.id}-${action}`;
}

/**
 * SCR-12 milestones of a project (FR-121~125): by due date with status, progress (`null` → "—", whole percent) and the
 * number of linked tasks; active or archived ones (`?archived=true`). Managers create, edit, complete/reopen, archive
 * and restore (D-047); members and managers link and unlink tasks; viewers only look. Everything is saved with the
 * milestone's `version` — a newer one is a conflict, never overwritten (D-009).
 */
export function ProjectMilestones({ project }: { project: Project }) {
  const { t } = useTranslation('milestone');
  const { t: tCommon } = useTranslation();
  const queryClient = useQueryClient();
  const errorText = useErrorText();
  const { date } = useFormatters();
  const [searchParams, setSearchParams] = useSearchParams();
  const archived = readArchived(searchParams);
  const selectedId = searchParams.get(MILESTONE_PARAM);
  const page = readPage(searchParams);
  const milestones = useQuery(milestonesQuery(project.id, { archived }));
  const update = useUpdateMilestone(project.id);
  const setArchived = useSetMilestoneArchived(project.id);
  const manage = canManageProject(project);
  const canLink = canWriteTasks(project);
  const items = useMemo(() => milestones.data ?? [], [milestones.data]);
  const limitReached = !archived && items.length >= LIMITS.activeMilestonesMax;
  const selected = items.find((milestone) => milestone.id === selectedId) ?? null;
  const [editing, setEditing] = useState<Editing | null>(null);
  const [conflict, setConflict] = useState<{ milestoneId: string; changes: MilestoneChanges } | null>(null);
  const [archiving, setArchiving] = useState<Pending<Milestone> | null>(null);
  // After an action re-renders the table, the control that was used (or what replaced it) gets the focus back.
  const focusAfter = useRef<string | null>(null);
  const busy = update.isPending || setArchived.isPending;

  useEffect(() => {
    if (focusAfter.current && !busy) {
      const element = document.getElementById(focusAfter.current) ?? document.getElementById(HEADING_ID);
      focusAfter.current = null;
      element?.focus();
    }
  }, [items, busy]);

  const changeSearch = (change: (current: URLSearchParams) => URLSearchParams) =>
    setSearchParams((current) => change(current), { replace: true });

  const showArchived = (next: boolean) =>
    changeSearch((current) =>
      withParam(withParam(withParam(current, PAGE_PARAM, null), MILESTONE_PARAM, null), ARCHIVED_PARAM, next ? 'true' : null),
    );

  const showTasks = (milestone: Milestone | null) =>
    changeSearch((current) => withParam(withParam(current, PAGE_PARAM, null), MILESTONE_PARAM, milestone?.id ?? null));

  const refused = (error: unknown) => {
    focusAfter.current = null;
    if (isApiError(error, 'ACCESS_DENIED') || isApiError(error, 'PROJECT_ARCHIVED')) {
      void refreshProject(queryClient, project.id);
    }
    void refreshMilestones(queryClient, project.id);
    notifyError(errorText(error, { LIMIT_EXCEEDED: 'milestone:list.limitExceeded' }).message);
  };

  const toggleStatus = (milestone: Milestone) => {
    if (busy) {
      return;
    }
    const status = milestone.status === 'OPEN' ? 'COMPLETED' : 'OPEN';
    focusAfter.current = actionId(milestone, 'status');
    update.mutate(
      { milestoneId: milestone.id, body: { version: milestone.version, status } },
      {
        onSuccess: (saved) =>
          notifySuccess(t(status === 'COMPLETED' ? 'list.completed' : 'list.reopened', { name: saved.name })),
        onError: refused,
      },
    );
  };

  const restore = (milestone: Milestone) => {
    if (busy) {
      return;
    }
    // The restored milestone leaves the archived list: the focus goes to the section heading.
    focusAfter.current = HEADING_ID;
    setArchived.mutate(
      { milestoneId: milestone.id, archive: false, version: milestone.version },
      { onSuccess: (saved) => notifySuccess(t('list.restored', { name: saved.name })), onError: refused },
    );
  };

  const confirmArchive = async (milestone: Milestone) => {
    try {
      await setArchived.mutateAsync({ milestoneId: milestone.id, archive: true, version: milestone.version });
    } catch (error) {
      if (isApiError(error, 'VERSION_CONFLICT')) {
        // The dialog stays with the error; confirming again uses the version now on screen.
        setArchiving((current) =>
          current ? { ...current, value: { ...current.value, version: error.currentVersion ?? milestone.version } } : null,
        );
      }
      if (isApiError(error, 'ACCESS_DENIED') || isApiError(error, 'PROJECT_ARCHIVED')) {
        await refreshProject(queryClient, project.id).catch(() => undefined);
      }
      throw error;
    }
    setArchiving((current) => (current ? { ...current, open: false } : null));
    if (selectedId === milestone.id) {
      showTasks(null);
    }
    notifySuccess(t('list.archived', { name: milestone.name }));
  };

  const reapply = (pending: { milestoneId: string; changes: MilestoneChanges }) => {
    const latest = items.find((milestone) => milestone.id === pending.milestoneId);
    if (!latest) {
      setConflict(null);
      return;
    }
    update.mutate(
      { milestoneId: latest.id, body: { version: latest.version, ...pending.changes } },
      {
        onSuccess: (saved) => {
          setConflict(null);
          notifySuccess(t('form.saved', { name: saved.name }));
        },
        onError: (error) => {
          if (isApiError(error, 'VERSION_CONFLICT')) {
            void queryClient.refetchQueries({ queryKey: milestonesQuery(project.id, { archived }).queryKey });
            return;
          }
          setConflict(null);
          refused(error);
        },
      },
    );
  };

  return (
    <Stack gap="lg">
      <Section
        id={SECTION_ID}
        title={t('list.title')}
        description={t('list.description')}
        actions={
          manage && !archived ? (
            <Stack gap={4} align="flex-start">
              <Button
                disabled={limitReached || !milestones.isSuccess}
                onClick={() => setEditing({ target: null, key: Date.now(), open: true })}
              >
                {t('list.create')}
              </Button>
              {limitReached ? <Text size="sm">{t('list.limitReached', LIMITS)}</Text> : null}
            </Stack>
          ) : null
        }
      >
        {project.archived ? (
          <Text size="sm">{t('list.archivedProjectHint')}</Text>
        ) : project.myRole === 'VIEWER' ? (
          <Text size="sm">{t('list.viewerHint')}</Text>
        ) : manage ? null : (
          <Text size="sm">{t('list.readOnlyHint')}</Text>
        )}
        <SegmentedControl
          aria-label={t('list.viewLabel')}
          value={archived ? 'archived' : 'active'}
          onChange={(value) => showArchived(value === 'archived')}
          data={[
            { value: 'active', label: t('list.viewActive') },
            { value: 'archived', label: t('list.viewArchived') },
          ]}
          style={{ alignSelf: 'flex-start' }}
          // Mantine keeps each label on one line (`white-space: nowrap`), so the control was as wide as both labels:
          // with a wider font (Linux: DejaVu Sans) the two English labels made it wider than the section at 360 px and
          // the whole page scrolled sideways (DEF-20261122-01). A label wraps instead; where both fit, nothing changes.
          styles={{ label: { whiteSpace: 'normal' } }}
        />
        {milestones.isPending ? (
          <Stack gap="xs" role="status">
            <VisuallyHidden>{tCommon('loading')}</VisuallyHidden>
            {[0, 1, 2].map((index) => (
              <Skeleton key={index} height={36} aria-hidden="true" />
            ))}
          </Stack>
        ) : milestones.isError ? (
          <ErrorAlert error={milestones.error} onRetry={() => void milestones.refetch()} />
        ) : items.length === 0 ? (
          archived ? (
            <Text>{t('list.emptyArchived')}</Text>
          ) : (
            <Stack gap={4}>
              <Title order={3} size="h5">
                {t('list.emptyTitle')}
              </Title>
              {manage ? <Text size="sm">{t('list.emptyDescription')}</Text> : null}
            </Stack>
          )
        ) : (
          <Table.ScrollContainer minWidth={manage ? 900 : 640}>
            <Table striped verticalSpacing="xs">
              <Table.Caption>{t('list.tableCaption')}</Table.Caption>
              <Table.Thead>
                <Table.Tr>
                  <Table.Th scope="col">{t('list.columnName')}</Table.Th>
                  <Table.Th scope="col">{t('list.columnDue')}</Table.Th>
                  <Table.Th scope="col">{t('list.columnStatus')}</Table.Th>
                  <Table.Th scope="col">{t('list.columnProgress')}</Table.Th>
                  <Table.Th scope="col">{t('list.columnTasks')}</Table.Th>
                  {manage ? <Table.Th scope="col">{t('list.columnActions')}</Table.Th> : null}
                </Table.Tr>
              </Table.Thead>
              <Table.Tbody>
                {items.map((milestone) => (
                  <Table.Tr key={milestone.id}>
                    <Table.Th scope="row" fw={500}>
                      <Stack gap={2}>
                        <Text size="sm" fw={600}>
                          {milestone.name}
                        </Text>
                        {milestone.description ? (
                          <Text size="xs" lineClamp={2}>
                            {milestone.description}
                          </Text>
                        ) : null}
                      </Stack>
                    </Table.Th>
                    <Table.Td>{date(milestone.dueDate)}</Table.Td>
                    <Table.Td>
                      <Group gap={4} wrap="wrap">
                        <MilestoneStatusBadge status={milestone.status} />
                        {milestone.archived ? <ArchivedBadge label={t('archivedBadge')} /> : null}
                      </Group>
                    </Table.Td>
                    <Table.Td>
                      <ProjectProgress progress={milestone.taskCounts.progress} />
                    </Table.Td>
                    <Table.Td>
                      <Group gap="xs" wrap="nowrap">
                        <Text size="sm">{t('list.taskCount', { count: milestone.taskCounts.total })}</Text>
                        <Button
                          id={actionId(milestone, 'tasks')}
                          size="compact-sm"
                          variant="default"
                          aria-label={t('list.showTasksFor', { name: milestone.name })}
                          aria-expanded={selected?.id === milestone.id}
                          aria-controls={selected?.id === milestone.id ? MILESTONE_TASKS_ID : undefined}
                          onClick={() => showTasks(selected?.id === milestone.id ? null : milestone)}
                        >
                          {t('list.showTasks')}
                        </Button>
                      </Group>
                    </Table.Td>
                    {manage ? (
                      <Table.Td>
                        <Group gap={4} wrap="wrap">
                          {milestone.archived ? (
                            <Button
                              id={actionId(milestone, 'restore')}
                              size="compact-sm"
                              variant="default"
                              aria-label={t('list.restoreFor', { name: milestone.name })}
                              onClick={() => restore(milestone)}
                            >
                              {t('list.restore')}
                            </Button>
                          ) : (
                            <>
                              <Button
                                id={actionId(milestone, 'edit')}
                                size="compact-sm"
                                variant="default"
                                aria-label={t('list.editFor', { name: milestone.name })}
                                onClick={() => setEditing({ target: milestone, key: Date.now(), open: true })}
                              >
                                {t('list.edit')}
                              </Button>
                              <Button
                                id={actionId(milestone, 'status')}
                                size="compact-sm"
                                variant="default"
                                aria-label={t(milestone.status === 'OPEN' ? 'list.completeFor' : 'list.reopenFor', {
                                  name: milestone.name,
                                })}
                                onClick={() => toggleStatus(milestone)}
                              >
                                {t(milestone.status === 'OPEN' ? 'list.complete' : 'list.reopen')}
                              </Button>
                              <Button
                                id={actionId(milestone, 'archive')}
                                size="compact-sm"
                                variant="default"
                                aria-label={t('list.archiveFor', { name: milestone.name })}
                                onClick={() => setArchiving({ value: milestone, open: true })}
                              >
                                {t('list.archive')}
                              </Button>
                            </>
                          )}
                        </Group>
                      </Table.Td>
                    ) : null}
                  </Table.Tr>
                ))}
              </Table.Tbody>
            </Table>
          </Table.ScrollContainer>
        )}
      </Section>

      {selected ? (
        <MilestoneTasks
          key={selected.id}
          project={project}
          milestone={selected}
          page={page}
          onPage={(next) => changeSearch((current) => withParam(current, PAGE_PARAM, next > 1 ? String(next) : null))}
          onClose={() => {
            showTasks(null);
            // The button that opened the panel is still in the table.
            document.getElementById(actionId(selected, 'tasks'))?.focus();
          }}
          canLink={canLink}
        />
      ) : null}

      {manage ? (
        <MilestoneFormModal
          opened={editing?.open ?? false}
          onClose={() => setEditing((current) => (current ? { ...current, open: false } : null))}
          project={project}
          milestone={editing?.target ?? null}
          sessionKey={editing?.key ?? 0}
          onConflict={(milestoneId, changes) => {
            setEditing((current) => (current ? { ...current, open: false } : null));
            void queryClient
              .refetchQueries({ queryKey: milestonesQuery(project.id, { archived }).queryKey })
              .catch(() => undefined)
              .then(() => setConflict({ milestoneId, changes }));
          }}
          onSaved={(saved, created) => {
            setEditing((current) => (current ? { ...current, open: false } : null));
            notifySuccess(created ? t('form.created', { name: saved.name }) : t('form.saved', { name: saved.name }));
          }}
        />
      ) : null}
      <ConflictDialog
        opened={conflict !== null}
        reapplying={update.isPending}
        onReapply={() => {
          if (conflict) {
            reapply(conflict);
          }
        }}
        onDiscard={() => setConflict(null)}
        onClose={() => setConflict(null)}
      />
      <ConfirmDialog
        opened={archiving?.open ?? false}
        targetKey={archiving?.value.id ?? 'none'}
        title={t('list.archiveTitle')}
        confirmLabel={t('list.archiveSubmit')}
        danger
        onClose={() => setArchiving((current) => (current ? { ...current, open: false } : null))}
        onConfirm={() => (archiving ? confirmArchive(archiving.value) : Promise.resolve())}
        // The archived milestone leaves this list: the section heading takes the focus.
        focusAfterSuccess={() => document.getElementById(HEADING_ID)}
        errorOverrides={{ LIMIT_EXCEEDED: 'milestone:list.limitExceeded' }}
      >
        {archiving ? (
          <Stack gap="xs">
            <Text fw={700}>{t('list.archiveConfirm', { name: archiving.value.name })}</Text>
            <Text size="sm">{t('list.archiveConsequences')}</Text>
          </Stack>
        ) : null}
      </ConfirmDialog>
    </Stack>
  );
}
