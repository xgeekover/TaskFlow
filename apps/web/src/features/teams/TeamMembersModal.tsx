import { Button, Group, List, Modal, Skeleton, Stack, Text } from '@mantine/core';
import { useQuery, useQueryClient } from '@tanstack/react-query';
import { useState } from 'react';
import { useTranslation } from 'react-i18next';

import { ERROR_CODE_MESSAGES } from '@/api/error-messages';
import { isApiError } from '@/api/errors';
import { ErrorAlert } from '@/components/ErrorAlert';
import { useErrorText } from '@/components/use-error-text';
import { refreshWorkspace } from '@/features/workspaces/api';
import { WorkspaceMemberPicker } from '@/features/workspaces/WorkspaceMemberPicker';
import { useTranslateMessage } from '@/i18n/messages';
import { notifyError, notifySuccess } from '@/lib/notify';

import { type Team, teamMembersQuery, useAddTeamMember, useRemoveTeamMember } from './api';

interface TeamMembersModalProps {
  workspaceId: string;
  /** The team shown; `null` before the first opening. The body is keyed by the team id. */
  team: Team | null;
  opened: boolean;
  /** Owners and admins add and remove team members (D-013); everyone else only reads the list. */
  manage: boolean;
  onClose: () => void;
}

/**
 * A team's members (FR-009). Members are added from the workspace's members (422 `NOT_WORKSPACE_MEMBER` otherwise)
 * and removed without touching their project memberships — a team grants no access (D-013).
 */
export function TeamMembersModal({ workspaceId, team, opened, manage, onClose }: TeamMembersModalProps) {
  const { t } = useTranslation('team');
  const { t: tCommon } = useTranslation();

  return (
    <Modal
      opened={opened}
      onClose={onClose}
      title={team ? t('memberDialog.title', { name: team.name }) : ''}
      closeButtonProps={{ 'aria-label': tCommon('actions.close') }}
    >
      {team ? <TeamMembersBody key={team.id} workspaceId={workspaceId} team={team} manage={manage} /> : null}
    </Modal>
  );
}

function TeamMembersBody({ workspaceId, team, manage }: { workspaceId: string; team: Team; manage: boolean }) {
  const { t } = useTranslation('team');
  const queryClient = useQueryClient();
  const translate = useTranslateMessage();
  const errorText = useErrorText();
  const members = useQuery(teamMembersQuery(workspaceId, team.id));
  const add = useAddTeamMember(workspaceId, team.id);
  const remove = useRemoveTeamMember(workspaceId, team.id);
  const [selected, setSelected] = useState<{ userId: string; displayName: string } | null>(null);
  // A new picker after each addition, starting empty.
  const [pickerKey, setPickerKey] = useState(0);
  const [pickerError, setPickerError] = useState<string | undefined>(undefined);
  const [addError, setAddError] = useState<unknown>(null);
  const items = members.data ?? [];

  const onPermissionLost = (error: unknown) => {
    if (isApiError(error, 'ACCESS_DENIED') || isApiError(error, 'RESOURCE_NOT_FOUND')) {
      void refreshWorkspace(queryClient, workspaceId);
    }
  };

  const addSelected = () => {
    setAddError(null);
    if (!selected) {
      setPickerError(translate('validation:memberRequired'));
      return;
    }
    add.mutate(selected.userId, {
      onSuccess: (member) => {
        setSelected(null);
        setPickerError(undefined);
        setPickerKey((key) => key + 1);
        notifySuccess(t('memberDialog.added', { name: member.displayName }));
      },
      onError: (error) => {
        onPermissionLost(error);
        if (isApiError(error, 'NOT_WORKSPACE_MEMBER') || isApiError(error, 'MEMBER_ALREADY_EXISTS')) {
          setPickerError(error.code ? translate(ERROR_CODE_MESSAGES[error.code]) : undefined);
          return;
        }
        setAddError(error);
      },
    });
  };

  return (
    <Stack gap="md">
      {members.isPending ? (
        <Skeleton height={64} aria-hidden="true" />
      ) : members.isError ? (
        <ErrorAlert error={members.error} onRetry={() => void members.refetch()} />
      ) : items.length === 0 ? (
        <Text size="sm">{t('memberDialog.empty')}</Text>
      ) : (
        <List aria-label={t('memberDialog.listLabel')} spacing="xs" listStyleType="none" m={0} p={0}>
          {items.map((member) => (
            <List.Item key={member.userId}>
              <Group justify="space-between" gap="sm" wrap="nowrap">
                <Text size="sm">
                  {member.displayName} ({member.email})
                </Text>
                {manage ? (
                  <Button
                    size="compact-sm"
                    variant="default"
                    aria-label={t('memberDialog.removeFor', { name: member.displayName })}
                    loading={remove.isPending && remove.variables === member.userId}
                    onClick={() =>
                      remove.mutate(member.userId, {
                        onSuccess: () => notifySuccess(t('memberDialog.removed', { name: member.displayName })),
                        onError: (error) => {
                          onPermissionLost(error);
                          notifyError(errorText(error).message);
                        },
                      })
                    }
                  >
                    {t('memberDialog.remove')}
                  </Button>
                ) : null}
              </Group>
            </List.Item>
          ))}
        </List>
      )}
      {manage ? (
        <Stack gap="sm">
          {addError ? <ErrorAlert error={addError} focusOnShow /> : null}
          <WorkspaceMemberPicker
            key={pickerKey}
            workspaceId={workspaceId}
            excludeUserIds={new Set(items.map((member) => member.userId))}
            value={selected?.userId ?? null}
            onChange={(member) => {
              setSelected(member);
              setPickerError(undefined);
            }}
            label={t('memberDialog.picker')}
            description={t('memberDialog.pickerHint')}
            placeholder={t('memberDialog.pickerPlaceholder')}
            nothingFound={t('memberDialog.nothingFound')}
            error={pickerError}
          />
          <Group>
            <Button onClick={addSelected} loading={add.isPending}>
              {t('memberDialog.add')}
            </Button>
          </Group>
        </Stack>
      ) : (
        <Text size="sm">{t('memberDialog.readOnly')}</Text>
      )}
    </Stack>
  );
}
