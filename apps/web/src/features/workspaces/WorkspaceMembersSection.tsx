import {
  Alert,
  Anchor,
  Box,
  Button,
  Group,
  Pagination,
  Select,
  Skeleton,
  Stack,
  Table,
  Text,
  TextInput,
  VisuallyHidden,
} from '@mantine/core';
import { useDebouncedCallback, useDisclosure } from '@mantine/hooks';
import { useQuery, useQueryClient } from '@tanstack/react-query';
import { useState } from 'react';
import { useTranslation } from 'react-i18next';
import { Link, useSearchParams } from 'react-router';

import { isApiError } from '@/api/errors';
import { ConflictDialog } from '@/components/ConflictDialog';
import { ErrorAlert } from '@/components/ErrorAlert';
import { InfoIcon } from '@/components/icons';
import { useErrorText } from '@/components/use-error-text';
import { useFormatters } from '@/features/account/use-formatters';
import { useSignedInUser } from '@/features/auth/session';
import { LIMITS } from '@/lib/limits';
import { notifyError, notifySuccess } from '@/lib/notify';

import { AddMemberModal } from './AddMemberModal';
import {
  type RoleChange,
  refreshWorkspace,
  useUpdateWorkspaceMemberRole,
  type Workspace,
  type WorkspaceMember,
  type WorkspaceRole,
  workspaceMembersQuery,
} from './api';
import { assignableRoles, canManageMembers } from './permissions';

const SEARCH_PARAM = 'q';
const PAGE_PARAM = 'page';

/** `?page=` is 1-based for people; the API's `page` is 0-based. */
function readPage(value: string | null): number {
  const page = Number(value);
  return Number.isInteger(page) && page >= 1 ? page : 1;
}

/**
 * SCR-06 members: search and page live in the URL (`?q=&page=`), so they survive reloads and links. Owners and admins
 * of a TEAM workspace add members and change roles; everyone else sees the list only — the server still checks every
 * request (403 handled), the hidden controls are a convenience.
 */
export function WorkspaceMembersSection({ workspace }: { workspace: Workspace }) {
  const { t } = useTranslation('workspace');
  const { t: tCommon } = useTranslation();
  const queryClient = useQueryClient();
  const me = useSignedInUser();
  const errorText = useErrorText();
  const [searchParams, setSearchParams] = useSearchParams();
  const q = (searchParams.get(SEARCH_PARAM) ?? '').trim();
  const page = readPage(searchParams.get(PAGE_PARAM));
  const [searchInput, setSearchInput] = useState(q);
  const [addOpened, { open: openAdd, close: closeAdd }] = useDisclosure(false);
  const [pendingChange, setPendingChange] = useState<RoleChange | null>(null);
  const [conflict, setConflict] = useState<RoleChange | null>(null);
  const members = useQuery(workspaceMembersQuery(workspace.id, { q, page: page - 1 }));
  const updateRole = useUpdateWorkspaceMemberRole(workspace.id);
  const manage = canManageMembers(workspace);

  const updateListParams = (next: { q?: string; page?: number }) => {
    setSearchParams(
      (current) => {
        const params = new URLSearchParams(current);
        if (next.q !== undefined) {
          if (next.q) {
            params.set(SEARCH_PARAM, next.q);
          } else {
            params.delete(SEARCH_PARAM);
          }
          params.delete(PAGE_PARAM);
        }
        if (next.page !== undefined) {
          if (next.page > 1) {
            params.set(PAGE_PARAM, String(next.page));
          } else {
            params.delete(PAGE_PARAM);
          }
        }
        return params;
      },
      { replace: true },
    );
  };
  const searchLater = useDebouncedCallback((value: string) => updateListParams({ q: value.trim() }), 300);

  const changeRole = (change: RoleChange) => {
    setPendingChange(change);
    updateRole.mutate(change, {
      onSuccess: (member) => {
        setPendingChange(null);
        setConflict(null);
        notifySuccess(t('members.roleChanged', { name: member.displayName, role: t(`role.${member.role}`) }));
      },
      onError: (error) => {
        setPendingChange(null);
        if (isApiError(error, 'VERSION_CONFLICT')) {
          // Load the latest roles first, then let the user decide (D-009); the server's version is in the problem.
          void refreshWorkspace(queryClient, workspace.id)
            .catch(() => undefined)
            .then(() => setConflict({ ...change, version: error.currentVersion ?? change.version }));
          return;
        }
        setConflict(null);
        if (isApiError(error, 'ACCESS_DENIED') || isApiError(error, 'RESOURCE_NOT_FOUND')) {
          void refreshWorkspace(queryClient, workspace.id);
        }
        notifyError(errorText(error).message);
      },
    });
  };

  return (
    <Stack gap="md">
      {workspace.type === 'PERSONAL' ? (
        <Alert color="gray" variant="light" icon={<InfoIcon />}>
          <Stack gap={6} align="flex-start">
            <Text size="sm">{t('members.personalRestricted')}</Text>
            {/* indigo.7 on the gray alert background is 4.48:1 — indigo.8 keeps the link above 4.5:1 (P2-T03 axe). */}
            <Anchor component={Link} to="/workspaces" size="sm" c="indigo.8">
              {t('members.goToWorkspaces')}
            </Anchor>
          </Stack>
        </Alert>
      ) : manage ? (
        <Group>
          <Button onClick={openAdd}>{t('members.add')}</Button>
        </Group>
      ) : (
        <Text size="sm" c="dimmed">
          {t('members.manageHint')}
        </Text>
      )}
      {manage && workspace.myRole === 'ADMIN' ? (
        <Text size="sm" c="dimmed">
          {t('members.ownerOnlyHint')}
        </Text>
      ) : null}

      <TextInput
        type="search"
        label={t('members.search')}
        placeholder={t('members.searchPlaceholder')}
        maxLength={LIMITS.searchQueryMax}
        value={searchInput}
        onChange={(event) => {
          setSearchInput(event.currentTarget.value);
          searchLater(event.currentTarget.value);
        }}
        maw={360}
      />

      {members.isPending ? (
        <Stack gap="xs" role="status">
          <VisuallyHidden>{tCommon('loading')}</VisuallyHidden>
          {[0, 1, 2].map((index) => (
            <Skeleton key={index} height={36} aria-hidden="true" />
          ))}
        </Stack>
      ) : members.isError ? (
        <ErrorAlert error={members.error} onRetry={() => void members.refetch()} />
      ) : members.data.items.length === 0 ? (
        <Stack gap="xs" align="flex-start">
          <Text>{t('members.noResults')}</Text>
          {q ? (
            <Button
              variant="default"
              size="compact-sm"
              onClick={() => {
                setSearchInput('');
                updateListParams({ q: '' });
              }}
            >
              {t('members.clearSearch')}
            </Button>
          ) : null}
        </Stack>
      ) : (
        <>
          <Text size="sm">{t('members.total', { count: members.data.totalElements })}</Text>
          <Table.ScrollContainer minWidth={560}>
            <Table striped verticalSpacing="xs">
              <Table.Caption>{t('members.tableCaption')}</Table.Caption>
              <Table.Thead>
                <Table.Tr>
                  <Table.Th scope="col">{t('members.columnName')}</Table.Th>
                  <Table.Th scope="col">{t('members.columnEmail')}</Table.Th>
                  <Table.Th scope="col">{t('members.columnRole')}</Table.Th>
                  <Table.Th scope="col">{t('members.columnJoinedAt')}</Table.Th>
                </Table.Tr>
              </Table.Thead>
              <Table.Tbody>
                {members.data.items.map((member) => (
                  <MemberRow
                    key={member.userId}
                    member={member}
                    isMe={member.userId === me.id}
                    choices={manage ? assignableRoles(workspace.myRole, member.role) : []}
                    displayedRole={pendingChange?.userId === member.userId ? pendingChange.role : member.role}
                    busy={updateRole.isPending}
                    onChangeRole={(role) => changeRole({ userId: member.userId, role, version: member.version })}
                  />
                ))}
              </Table.Tbody>
            </Table>
          </Table.ScrollContainer>
          {members.data.totalPages > 1 ? (
            <Box component="nav" aria-label={t('members.pagination')}>
              <Pagination
                total={members.data.totalPages}
                value={Math.min(page, members.data.totalPages)}
                onChange={(next) => updateListParams({ page: next })}
                getControlProps={(control) =>
                  control === 'previous'
                    ? { 'aria-label': tCommon('pagination.previous') }
                    : control === 'next'
                      ? { 'aria-label': tCommon('pagination.next') }
                      : {}
                }
                getItemProps={(item) => ({ 'aria-label': tCommon('pagination.page', { page: item }) })}
              />
            </Box>
          ) : null}
        </>
      )}

      <AddMemberModal
        workspaceId={workspace.id}
        opened={addOpened}
        onClose={closeAdd}
        onAdded={(member) => {
          closeAdd();
          notifySuccess(t('addMember.success', { name: member.displayName }));
        }}
      />
      <ConflictDialog
        opened={conflict !== null}
        reapplying={updateRole.isPending}
        onReapply={() => {
          if (conflict) {
            changeRole(conflict);
          }
        }}
        onDiscard={() => setConflict(null)}
        onClose={() => setConflict(null)}
      />
    </Stack>
  );
}

interface MemberRowProps {
  member: WorkspaceMember;
  isMe: boolean;
  /** Roles I may set on this member; empty → the role is plain text. */
  choices: WorkspaceRole[];
  displayedRole: WorkspaceRole;
  busy: boolean;
  onChangeRole: (role: WorkspaceRole) => void;
}

function MemberRow({ member, isMe, choices, displayedRole, busy, onChangeRole }: MemberRowProps) {
  const { t } = useTranslation('workspace');
  const { dateTime } = useFormatters();

  return (
    <Table.Tr>
      <Table.Th scope="row" fw={500}>
        {member.displayName}
        {isMe ? ` (${t('members.you')})` : null}
      </Table.Th>
      <Table.Td>{member.email}</Table.Td>
      <Table.Td>
        {choices.length > 0 ? (
          <Select
            aria-label={t('members.roleFor', { name: member.displayName })}
            data={choices.map((role) => ({ value: role, label: t(`role.${role}`) }))}
            value={displayedRole}
            allowDeselect={false}
            disabled={busy}
            size="xs"
            w={150}
            onChange={(role) => {
              const next = choices.find((choice) => choice === role);
              if (next && next !== member.role) {
                onChangeRole(next);
              }
            }}
          />
        ) : (
          <Text size="sm">{t(`role.${member.role}`)}</Text>
        )}
      </Table.Td>
      <Table.Td>{dateTime(member.joinedAt)}</Table.Td>
    </Table.Tr>
  );
}
