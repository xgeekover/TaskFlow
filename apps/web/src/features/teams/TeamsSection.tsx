import { Button, Group, Paper, Skeleton, Stack, Text, VisuallyHidden } from '@mantine/core';
import { useQuery, useQueryClient } from '@tanstack/react-query';
import { useState } from 'react';
import { useTranslation } from 'react-i18next';

import { isApiError } from '@/api/errors';
import { ConflictDialog } from '@/components/ConflictDialog';
import { ErrorAlert } from '@/components/ErrorAlert';
import { useErrorText } from '@/components/use-error-text';
import { refreshWorkspace, type Workspace } from '@/features/workspaces/api';
import { canManageMembers } from '@/features/workspaces/permissions';
import { type ChangedFields, changedFields, hasChanges } from '@/lib/edit-base';
import { blankToNull } from '@/lib/form-values';
import { notifyError, notifySuccess } from '@/lib/notify';

import {
  refreshTeams,
  type Team,
  teamKeys,
  teamListQuery,
  type UpdateTeamRequest,
  useCreateTeam,
  useUpdateTeam,
} from './api';
import type { TeamFormValues } from './schemas';
import { TeamFormModal } from './TeamFormModal';
import { TeamMembersModal } from './TeamMembersModal';

const EMPTY: TeamFormValues = { name: '', description: '' };

function teamValues(team: Team): TeamFormValues {
  return { name: team.name, description: team.description ?? '' };
}

/** A dialog that keeps its last subject while it closes, so it can close normally and return the focus. */
interface Opened<T> {
  value: T;
  open: boolean;
}

/**
 * SCR-06 teams (FR-009, P1): every member sees the teams and their members; owners and admins create teams, rename
 * them and manage their members. Teams are never deleted or archived (D-044) and grant no access (D-013).
 */
export function TeamsSection({ workspace }: { workspace: Workspace }) {
  const { t } = useTranslation('team');

  if (workspace.type === 'PERSONAL') {
    return <Text size="sm">{t('personalRestricted')}</Text>;
  }
  return <TeamList workspace={workspace} />;
}

function TeamList({ workspace }: { workspace: Workspace }) {
  const { t } = useTranslation('team');
  const { t: tCommon } = useTranslation();
  const teams = useQuery(teamListQuery(workspace.id));
  const manage = canManageMembers(workspace);
  const [creating, setCreating] = useState<Opened<number> | null>(null);
  const [editing, setEditing] = useState<Opened<Team> | null>(null);
  const [viewing, setViewing] = useState<Opened<Team> | null>(null);

  return (
    <Stack gap="md">
      <Text size="sm">{t('description')}</Text>
      {manage ? (
        <Group>
          <Button variant="default" onClick={() => setCreating({ value: Date.now(), open: true })}>
            {t('create')}
          </Button>
        </Group>
      ) : (
        <Text size="sm">{t('manageHint')}</Text>
      )}

      {teams.isPending ? (
        <Stack gap="xs" role="status">
          <VisuallyHidden>{tCommon('loading')}</VisuallyHidden>
          {[0, 1].map((index) => (
            <Skeleton key={index} height={56} aria-hidden="true" />
          ))}
        </Stack>
      ) : teams.isError ? (
        <ErrorAlert error={teams.error} onRetry={() => void teams.refetch()} />
      ) : teams.data.length === 0 ? (
        <Text size="sm">{t('empty')}</Text>
      ) : (
        <Stack component="ul" aria-label={t('listLabel')} gap="xs" m={0} p={0} style={{ listStyle: 'none' }}>
          {teams.data.map((team) => (
            <Paper key={team.id} component="li" withBorder p="sm">
              <Group justify="space-between" align="flex-start" gap="sm">
                <Stack gap={2}>
                  <Text fw={700}>{team.name}</Text>
                  <Text size="sm" style={{ whiteSpace: 'pre-wrap' }}>
                    {team.description ?? t('noDescription')}
                  </Text>
                  <Text size="sm">{t('memberCount', { count: team.memberCount })}</Text>
                </Stack>
                <Group gap="xs">
                  <Button
                    size="compact-sm"
                    variant="default"
                    aria-label={t('membersFor', { name: team.name })}
                    onClick={() => setViewing({ value: team, open: true })}
                  >
                    {t('members')}
                  </Button>
                  {manage ? (
                    <Button
                      size="compact-sm"
                      variant="default"
                      aria-label={t('editFor', { name: team.name })}
                      onClick={() => setEditing({ value: team, open: true })}
                    >
                      {t('edit')}
                    </Button>
                  ) : null}
                </Group>
              </Group>
            </Paper>
          ))}
        </Stack>
      )}

      <CreateTeam
        workspaceId={workspace.id}
        state={creating}
        onClose={() => setCreating((current) => (current ? { ...current, open: false } : null))}
      />
      <EditTeam
        workspaceId={workspace.id}
        state={editing}
        latest={teams.data}
        onClose={() => setEditing((current) => (current ? { ...current, open: false } : null))}
      />
      <TeamMembersModal
        workspaceId={workspace.id}
        // The list's copy, so the dialog title and counts follow renames and changes.
        team={viewing ? (teams.data?.find((team) => team.id === viewing.value.id) ?? viewing.value) : null}
        opened={viewing?.open ?? false}
        manage={manage}
        onClose={() => setViewing((current) => (current ? { ...current, open: false } : null))}
      />
    </Stack>
  );
}

function CreateTeam({
  workspaceId,
  state,
  onClose,
}: {
  workspaceId: string;
  state: Opened<number> | null;
  onClose: () => void;
}) {
  const { t } = useTranslation('team');
  const queryClient = useQueryClient();
  const create = useCreateTeam(workspaceId);
  const [error, setError] = useState<unknown>(null);

  return (
    <TeamFormModal
      opened={state?.open ?? false}
      formKey={`new-${state?.value ?? 0}`}
      title={t('form.createTitle')}
      submitLabel={t('form.submitCreate')}
      initial={EMPTY}
      pending={create.isPending}
      error={error}
      errorOverrides={{ LIMIT_EXCEEDED: 'team:form.limitExceeded' }}
      onClose={() => {
        setError(null);
        onClose();
      }}
      onSubmit={(values, placeAtField) => {
        setError(null);
        create.mutate(
          { name: values.name, description: blankToNull(values.description) },
          {
            onSuccess: (team) => {
              onClose();
              notifySuccess(t('form.created', { name: team.name }));
            },
            onError: (failure) => {
              if (isApiError(failure, 'ACCESS_DENIED')) {
                void refreshWorkspace(queryClient, workspaceId);
              }
              if (!placeAtField(failure)) {
                setError(failure);
              }
            },
          },
        );
      }}
    />
  );
}

/**
 * Renaming saves with the team `version` (D-041 C-01). On 409 the dialog closes, the latest teams are loaded and the
 * conflict dialog offers to apply the change again or discard it (FR-345).
 */
function EditTeam({
  workspaceId,
  state,
  latest,
  onClose,
}: {
  workspaceId: string;
  state: Opened<Team> | null;
  latest: Team[] | undefined;
  onClose: () => void;
}) {
  const { t } = useTranslation('team');
  const { t: tCommon } = useTranslation();
  const queryClient = useQueryClient();
  const errorText = useErrorText();
  const team = state?.value ?? null;
  const update = useUpdateTeam(workspaceId, team?.id ?? '');
  const [error, setError] = useState<unknown>(null);
  const [conflict, setConflict] = useState<ChangedFields<TeamFormValues> | null>(null);
  const current = team ? (latest?.find((item) => item.id === team.id) ?? team) : null;

  const save = (
    version: number,
    changes: ChangedFields<TeamFormValues>,
    placeAtField?: (failure: unknown) => boolean,
  ) => {
    if (!team) {
      return;
    }
    setError(null);
    const body: UpdateTeamRequest = {
      version,
      ...(changes.name === undefined ? {} : { name: changes.name }),
      ...(changes.description === undefined ? {} : { description: blankToNull(changes.description) }),
    };
    update.mutate(body, {
      onSuccess: () => {
        setConflict(null);
        onClose();
        notifySuccess(t('form.saved'));
      },
      onError: (failure) => {
        if (isApiError(failure, 'VERSION_CONFLICT')) {
          onClose();
          void queryClient
            .refetchQueries({ queryKey: teamKeys.list(workspaceId), exact: true })
            .catch(() => undefined)
            .then(() => setConflict(changes));
          return;
        }
        setConflict(null);
        if (isApiError(failure, 'ACCESS_DENIED') || isApiError(failure, 'RESOURCE_NOT_FOUND')) {
          void refreshWorkspace(queryClient, workspaceId);
          void refreshTeams(queryClient, workspaceId);
        }
        if (placeAtField?.(failure)) {
          return;
        }
        if (placeAtField) {
          setError(failure);
        } else {
          notifyError(errorText(failure).message);
        }
      },
    });
  };

  return (
    <>
      <TeamFormModal
        opened={state?.open ?? false}
        formKey={team?.id ?? 'none'}
        title={t('form.editTitle')}
        submitLabel={tCommon('actions.save')}
        initial={team ? teamValues(team) : EMPTY}
        pending={update.isPending}
        error={error}
        onClose={() => {
          setError(null);
          onClose();
        }}
        onSubmit={(values, placeAtField) => {
          if (!team) {
            return;
          }
          const changes = changedFields(values, teamValues(team));
          if (!hasChanges(changes)) {
            onClose();
            return;
          }
          save(team.version, changes, placeAtField);
        }}
      />
      <ConflictDialog
        opened={conflict !== null}
        reapplying={update.isPending}
        onReapply={() => {
          if (conflict && current) {
            save(current.version, conflict);
          }
        }}
        onDiscard={() => setConflict(null)}
        onClose={() => setConflict(null)}
      />
    </>
  );
}
