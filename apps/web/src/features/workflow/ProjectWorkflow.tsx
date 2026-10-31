import {
  Badge,
  Button,
  ColorSwatch,
  Group,
  Select,
  Skeleton,
  Stack,
  Table,
  Text,
  VisuallyHidden,
} from '@mantine/core';
import { type UseQueryResult, useQuery, useQueryClient } from '@tanstack/react-query';
import { useEffect, useMemo, useRef, useState } from 'react';
import { useTranslation } from 'react-i18next';

import { fieldErrorMessage } from '@/api/error-messages';
import { isApiError } from '@/api/errors';
import { ConfirmDialog } from '@/components/ConfirmDialog';
import { ConflictDialog } from '@/components/ConflictDialog';
import { ErrorAlert } from '@/components/ErrorAlert';
import { StarIcon } from '@/components/icons';
import { Section } from '@/components/Section';
import { useErrorText } from '@/components/use-error-text';
import { type Project, projectKeys, refreshProject, workflowStatusesQuery } from '@/features/projects/api';
import { canManageProject } from '@/features/projects/permissions';
import { statusName as nameIn, useStatusName } from '@/features/tasks/status';
import { StatusCategoryBadge } from '@/features/tasks/TaskBadges';
import { toAppLanguage } from '@/i18n/config';
import { useTranslateMessage } from '@/i18n/messages';
import { LIMITS } from '@/lib/limits';
import { notifyError, notifySuccess } from '@/lib/notify';

import {
  canBeDefault,
  refreshWorkflow,
  useArchiveWorkflowStatus,
  useUpdateWorkflowStatus,
  type WorkflowStatus,
} from './api';
import { type StatusChanges, StatusFormModal } from './StatusFormModal';
import { TransitionRules } from './TransitionRules';

/**
 * SCR-08 workflow tab (FR-145~150): the project's statuses and the transition rules. Everyone who can read the project
 * sees them; only a manager of a project that is not archived changes them (AC-150 — the server decides anyway).
 */
export function ProjectWorkflow({ project }: { project: Project }) {
  const statuses = useQuery(workflowStatusesQuery(project.id));

  return (
    <Stack gap="lg">
      <WorkflowStatuses project={project} statuses={statuses} />
      <TransitionRules project={project} statuses={statuses.data} />
    </Stack>
  );
}

/** A confirmation that stays mounted while it closes (focus return); `open` is what shows it. */
interface Pending<T> {
  value: T;
  open: boolean;
}

interface ArchiveTarget {
  status: WorkflowStatus;
  /** The status version the decision was based on (D-009); after a 409 the server's version. */
  version: number;
  replacementStatusId: string | null;
  /** The server said tasks remain (422 `STATUS_REPLACEMENT_REQUIRED`), whatever the loaded count said. */
  replacementRequired: boolean;
  /** Why the server refused the chosen replacement (a message key), shown at its select. */
  replacementError: string | null;
}

function WorkflowStatuses({ project, statuses }: { project: Project; statuses: UseQueryResult<WorkflowStatus[]> }) {
  const { t } = useTranslation('workflow');
  const { t: tCommon, i18n } = useTranslation();
  const queryClient = useQueryClient();
  const errorText = useErrorText();
  const translate = useTranslateMessage();
  const statusName = useStatusName();
  const update = useUpdateWorkflowStatus(project.id);
  const archive = useArchiveWorkflowStatus(project.id);
  const manage = canManageProject(project);
  const items = useMemo(() => statuses.data ?? [], [statuses.data]);
  const [editing, setEditing] = useState<{ status: WorkflowStatus | null; key: number; open: boolean } | null>(null);
  const [conflict, setConflict] = useState<{ statusId: string; changes: StatusChanges } | null>(null);
  const [archiving, setArchiving] = useState<Pending<ArchiveTarget> | null>(null);
  // Moving a row re-renders the table in the new order; the button that was used gets the focus back (NFR-083).
  const focusAfter = useRef<string | null>(null);
  const language = toAppLanguage(i18n.resolvedLanguage);
  const otherLanguage = language === 'ko' ? 'en' : 'ko';
  const limitReached = items.length >= LIMITS.activeStatusesMax;

  useEffect(() => {
    if (focusAfter.current && !update.isPending) {
      const element = document.getElementById(focusAfter.current);
      focusAfter.current = null;
      element?.focus();
    }
  }, [items, update.isPending]);

  /** A refused quick action (move, default): say why and show what is true now. */
  const refused = (error: unknown) => {
    focusAfter.current = null;
    if (isApiError(error, 'ACCESS_DENIED') || isApiError(error, 'PROJECT_ARCHIVED')) {
      void refreshProject(queryClient, project.id);
    }
    void refreshWorkflow(queryClient, project.id);
    notifyError(errorText(error).message);
  };

  const move = (status: WorkflowStatus, index: number, direction: 'up' | 'down') => {
    if (update.isPending) {
      return;
    }
    const position = direction === 'up' ? index - 1 : index + 1;
    // At the first or last place the button that was used is disabled; the other one keeps the focus.
    const atEdge = direction === 'up' ? position === 0 : position === items.length - 1;
    const opposite = direction === 'up' ? 'down' : 'up';
    focusAfter.current = `status-${status.id}-${atEdge ? opposite : direction}`;
    update.mutate(
      { statusId: status.id, body: { version: status.version, position } },
      {
        onSuccess: (saved) => notifySuccess(t('statuses.moved', { name: statusName(saved), position: position + 1 })),
        onError: refused,
      },
    );
  };

  const makeDefault = (status: WorkflowStatus) => {
    if (update.isPending) {
      return;
    }
    // The button goes away with the change; the row's edit button takes the focus.
    focusAfter.current = `status-${status.id}-edit`;
    update.mutate(
      { statusId: status.id, body: { version: status.version, isDefault: true } },
      {
        onSuccess: (saved) => notifySuccess(t('statuses.defaultChanged', { name: statusName(saved) })),
        onError: refused,
      },
    );
  };

  const openArchive = (status: WorkflowStatus) => {
    const fallback = items.find((item) => item.isDefault && item.id !== status.id) ?? items.find((item) => item.id !== status.id);
    setArchiving({
      value: {
        status,
        version: status.version,
        replacementStatusId: fallback?.id ?? null,
        replacementRequired: false,
        replacementError: null,
      },
      open: true,
    });
  };

  const confirmArchive = async (target: ArchiveTarget) => {
    const needsReplacement = target.status.taskCount > 0 || target.replacementRequired;
    try {
      await archive.mutateAsync({
        statusId: target.status.id,
        version: target.version,
        replacementStatusId: needsReplacement ? target.replacementStatusId : null,
      });
    } catch (error) {
      setArchiving((current) => {
        if (!current) {
          return null;
        }
        const next = { ...current.value };
        if (isApiError(error, 'VERSION_CONFLICT')) {
          // The dialog now says the status changed elsewhere; confirming again uses the server's version.
          next.version = error.currentVersion ?? next.version;
        }
        if (isApiError(error, 'STATUS_REPLACEMENT_REQUIRED')) {
          next.replacementRequired = true;
        }
        // 400 `replacementStatusId` (the status itself) or 422 `INVALID_STATUS` (not an active status any more).
        const atReplacement = isApiError(error, 'VALIDATION_FAILED')
          ? error.fieldErrors.find((fieldError) => fieldError.field === 'replacementStatusId')
          : undefined;
        if (atReplacement) {
          next.replacementError = fieldErrorMessage(atReplacement.code);
        } else if (isApiError(error, 'INVALID_STATUS')) {
          next.replacementError = 'workflow:archive.replacementInvalid';
        }
        return { ...current, value: next };
      });
      if (isApiError(error, 'ACCESS_DENIED') || isApiError(error, 'PROJECT_ARCHIVED')) {
        await refreshProject(queryClient, project.id).catch(() => undefined);
      }
      await refreshWorkflow(queryClient, project.id).catch(() => undefined);
      throw error;
    }
    setArchiving((current) => (current ? { ...current, open: false } : null));
    notifySuccess(t('archive.done', { name: statusName(target.status) }));
  };

  const reapply = (pending: { statusId: string; changes: StatusChanges }) => {
    const latest = items.find((item) => item.id === pending.statusId);
    if (!latest) {
      // Archived meanwhile: nothing left to apply the change to.
      setConflict(null);
      notifyError(t('statuses.gone'));
      return;
    }
    update.mutate(
      { statusId: latest.id, body: { version: latest.version, ...pending.changes } },
      {
        onSuccess: (saved) => {
          setConflict(null);
          notifySuccess(t('form.saved', { name: statusName(saved) }));
        },
        onError: (error) => {
          if (isApiError(error, 'VERSION_CONFLICT')) {
            void queryClient.refetchQueries({ queryKey: projectKeys.statuses(project.id), exact: true });
            return;
          }
          setConflict(null);
          refused(error);
        },
      },
    );
  };

  const archiveTarget = archiving?.value ?? null;
  const replacementOptions = archiveTarget
    ? items
        .filter((item) => item.id !== archiveTarget.status.id)
        .map((item) => ({ value: item.id, label: statusName(item) }))
    : [];

  return (
    <Section
      id="workflow-statuses"
      title={t('statuses.title')}
      description={t('statuses.description')}
      actions={
        manage ? (
          <Stack gap={4} align="flex-start">
            <Button
              disabled={limitReached || !statuses.isSuccess}
              onClick={() => setEditing({ status: null, key: Date.now(), open: true })}
            >
              {t('statuses.add')}
            </Button>
            {limitReached ? <Text size="sm">{t('statuses.limitReached', LIMITS)}</Text> : null}
          </Stack>
        ) : null
      }
    >
      {project.archived ? (
        <Text size="sm">{t('statuses.archivedHint')}</Text>
      ) : manage ? (
        <Text size="sm">{t('statuses.defaultHint')}</Text>
      ) : (
        <Text size="sm">{t('statuses.readOnlyHint')}</Text>
      )}

      {statuses.isPending ? (
        <Stack gap="xs" role="status">
          <VisuallyHidden>{tCommon('loading')}</VisuallyHidden>
          {[0, 1, 2].map((index) => (
            <Skeleton key={index} height={36} aria-hidden="true" />
          ))}
        </Stack>
      ) : statuses.isError ? (
        <ErrorAlert error={statuses.error} onRetry={() => void statuses.refetch()} />
      ) : (
        <>
          <Text size="sm">{t('statuses.total', { count: items.length })}</Text>
          <Table.ScrollContainer minWidth={manage ? 760 : 520}>
            <Table striped verticalSpacing="xs">
              <Table.Caption>{t('statuses.tableCaption')}</Table.Caption>
              <Table.Thead>
                <Table.Tr>
                  <Table.Th scope="col">{t('statuses.columnName')}</Table.Th>
                  <Table.Th scope="col">{t('statuses.columnCategory')}</Table.Th>
                  <Table.Th scope="col">{t('statuses.columnColor')}</Table.Th>
                  <Table.Th scope="col">{t('statuses.columnTasks')}</Table.Th>
                  {manage ? <Table.Th scope="col">{t('statuses.columnOrder')}</Table.Th> : null}
                  {manage ? <Table.Th scope="col">{t('statuses.columnActions')}</Table.Th> : null}
                </Table.Tr>
              </Table.Thead>
              <Table.Tbody>
                {items.map((status, index) => {
                  const name = statusName(status);
                  return (
                    <Table.Tr key={status.id}>
                      <Table.Th scope="row" fw={500}>
                        <Group gap="xs" wrap="wrap">
                          <span>{name}</span>
                          <Text span size="xs" lang={otherLanguage}>
                            ({nameIn(status, otherLanguage)})
                          </Text>
                          {status.isDefault ? (
                            <Badge variant="default" tt="none" leftSection={<StarIcon size={12} />}>
                              {t('statuses.defaultBadge')}
                            </Badge>
                          ) : null}
                        </Group>
                      </Table.Th>
                      <Table.Td>
                        <StatusCategoryBadge category={status.category} />
                      </Table.Td>
                      <Table.Td>
                        {status.color ? (
                          <Group gap={6} wrap="nowrap">
                            <ColorSwatch color={status.color} size={14} aria-hidden="true" />
                            <Text size="sm">{status.color}</Text>
                          </Group>
                        ) : (
                          <Text size="sm">{t('statuses.colorDefault')}</Text>
                        )}
                      </Table.Td>
                      <Table.Td>{t('statuses.taskCount', { count: status.taskCount })}</Table.Td>
                      {manage ? (
                        <Table.Td>
                          <Group gap={4} wrap="nowrap">
                            <Button
                              id={`status-${status.id}-up`}
                              size="compact-sm"
                              variant="default"
                              aria-label={t('statuses.moveUpFor', { name })}
                              disabled={index === 0}
                              onClick={() => move(status, index, 'up')}
                            >
                              {t('statuses.moveUp')}
                            </Button>
                            <Button
                              id={`status-${status.id}-down`}
                              size="compact-sm"
                              variant="default"
                              aria-label={t('statuses.moveDownFor', { name })}
                              disabled={index === items.length - 1}
                              onClick={() => move(status, index, 'down')}
                            >
                              {t('statuses.moveDown')}
                            </Button>
                          </Group>
                        </Table.Td>
                      ) : null}
                      {manage ? (
                        <Table.Td>
                          <Group gap={4} wrap="wrap">
                            <Button
                              id={`status-${status.id}-edit`}
                              size="compact-sm"
                              variant="default"
                              aria-label={t('statuses.editFor', { name })}
                              onClick={() => setEditing({ status, key: Date.now(), open: true })}
                            >
                              {t('statuses.edit')}
                            </Button>
                            {!status.isDefault && canBeDefault(status.category) ? (
                              <Button
                                size="compact-sm"
                                variant="default"
                                aria-label={t('statuses.makeDefaultFor', { name })}
                                onClick={() => makeDefault(status)}
                              >
                                {t('statuses.makeDefault')}
                              </Button>
                            ) : null}
                            {/* The default status cannot be archived (D-015): another one is made the default first. */}
                            {!status.isDefault ? (
                              <Button
                                size="compact-sm"
                                variant="default"
                                aria-label={t('statuses.archiveFor', { name })}
                                onClick={() => openArchive(status)}
                              >
                                {t('statuses.archive')}
                              </Button>
                            ) : null}
                          </Group>
                        </Table.Td>
                      ) : null}
                    </Table.Tr>
                  );
                })}
              </Table.Tbody>
            </Table>
          </Table.ScrollContainer>
        </>
      )}

      {manage ? (
        <StatusFormModal
          opened={editing?.open ?? false}
          onClose={() => setEditing((current) => (current ? { ...current, open: false } : null))}
          project={project}
          status={editing?.status ?? null}
          sessionKey={editing?.key ?? 0}
          onConflict={(statusId, changes) => {
            setEditing((current) => (current ? { ...current, open: false } : null));
            // Show the dialog only once the latest statuses are on screen (D-009).
            void queryClient
              .refetchQueries({ queryKey: projectKeys.statuses(project.id), exact: true })
              .catch(() => undefined)
              .then(() => setConflict({ statusId, changes }));
          }}
          onSaved={(saved, created) => {
            setEditing((current) => (current ? { ...current, open: false } : null));
            notifySuccess(
              created ? t('form.created', { name: statusName(saved) }) : t('form.saved', { name: statusName(saved) }),
            );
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
        targetKey={archiveTarget?.status.id ?? 'none'}
        title={t('archive.title')}
        confirmLabel={t('archive.submit')}
        danger
        onClose={() => setArchiving((current) => (current ? { ...current, open: false } : null))}
        onConfirm={() => (archiveTarget ? confirmArchive(archiveTarget) : Promise.resolve())}
        // The archived status's row (with the button that opened this) goes away; the section heading takes the focus.
        focusAfterSuccess={() => document.getElementById('workflow-statuses-heading')}
        errorOverrides={{
          INVALID_DEFAULT_STATUS: 'workflow:archive.defaultRefused',
          INVALID_STATUS: 'workflow:archive.replacementInvalid',
        }}
      >
        {archiveTarget ? (
          <Stack gap="sm">
            <Text fw={700}>{t('archive.confirm', { name: statusName(archiveTarget.status) })}</Text>
            {archiveTarget.status.taskCount > 0 || archiveTarget.replacementRequired ? (
              <Select
                label={t('archive.replacement')}
                description={
                  archiveTarget.status.taskCount > 0
                    ? t('archive.replacementHint', { count: archiveTarget.status.taskCount })
                    : t('archive.replacementRequiredHint')
                }
                data={replacementOptions}
                value={archiveTarget.replacementStatusId}
                onChange={(value) =>
                  setArchiving((current) =>
                    current
                      ? { ...current, value: { ...current.value, replacementStatusId: value, replacementError: null } }
                      : null,
                  )
                }
                allowDeselect={false}
                required
                error={translate(archiveTarget.replacementError ?? undefined)}
              />
            ) : (
              <Text size="sm">{t('archive.noTasks')}</Text>
            )}
            <Text size="sm">{t('archive.consequences')}</Text>
          </Stack>
        ) : null}
      </ConfirmDialog>
    </Section>
  );
}
