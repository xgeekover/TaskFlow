import { Badge, Button, Group, Select, Skeleton, Stack, Table, Text, VisuallyHidden } from '@mantine/core';
import { useDisclosure } from '@mantine/hooks';
import { useQuery, useQueryClient } from '@tanstack/react-query';
import { useState } from 'react';
import { useTranslation } from 'react-i18next';
import { useNavigate } from 'react-router';

import { isApiError } from '@/api/errors';
import { ConfirmDialog } from '@/components/ConfirmDialog';
import { ConflictDialog } from '@/components/ConflictDialog';
import { ErrorAlert } from '@/components/ErrorAlert';
import { StarIcon } from '@/components/icons';
import { Section } from '@/components/Section';
import { useErrorText } from '@/components/use-error-text';
import { useFormatters } from '@/features/account/use-formatters';
import { useSignedInUser } from '@/features/auth/session';
import { workspaceProjectsPath } from '@/features/workspaces/current-workspace';
import { notifyError, notifySuccess } from '@/lib/notify';

import { AddMembersFromTeamModal } from './AddMembersFromTeamModal';
import { AddProjectMemberModal } from './AddProjectMemberModal';
import {
  PROJECT_ROLES,
  type Project,
  projectKeys,
  type ProjectMember,
  projectMembersQuery,
  type ProjectRole,
  type ProjectRoleChange,
  refreshProject,
  useRemoveProjectMember,
  useUpdateProjectMemberRole,
} from './api';
import { canManageProject, isPersonalProject } from './permissions';

/** A confirmation that stays mounted while it closes (focus return); `open` is what shows it. */
interface Pending<T> {
  value: T;
  open: boolean;
}

/**
 * SCR-08 members (FR-025~027, FR-032, AC-024~027, AC-034). Managers add workspace members (one by one or a whole
 * team), change roles and remove people; anyone may leave. The owner cannot be demoted or removed — ownership is
 * handed over first (D-019b). Making someone a viewer clears their assignments, and removing someone clears their
 * assignments and participations (D-019a, D-044), so both are confirmed first.
 */
export function ProjectMembersSection({ project }: { project: Project }) {
  const { t } = useTranslation('project');
  const { t: tCommon } = useTranslation();
  const queryClient = useQueryClient();
  const navigate = useNavigate();
  const me = useSignedInUser();
  const errorText = useErrorText();
  const members = useQuery(projectMembersQuery(project.id));
  const updateRole = useUpdateProjectMemberRole(project.id);
  const removeMember = useRemoveProjectMember(project.id);
  const [addOpened, { open: openAdd, close: closeAdd }] = useDisclosure(false);
  const [teamOpened, { open: openTeam, close: closeTeam }] = useDisclosure(false);
  const [pendingChange, setPendingChange] = useState<ProjectRoleChange | null>(null);
  const [conflict, setConflict] = useState<ProjectRoleChange | null>(null);
  // The member row version the decision was based on travels with the confirmation (D-009).
  const [viewerChange, setViewerChange] = useState<Pending<{ member: ProjectMember; version: number }> | null>(null);
  const [removal, setRemoval] = useState<Pending<ProjectMember> | null>(null);
  const manage = canManageProject(project);
  const personal = isPersonalProject(project);
  const items = members.data ?? [];
  const existingUserIds = new Set(items.map((member) => member.userId));
  const iAmExplicit = existingUserIds.has(me.id);

  const handleRoleError = (error: unknown, change: ProjectRoleChange) => {
    if (isApiError(error, 'VERSION_CONFLICT')) {
      // Load the latest roles first, then let the user decide (D-009).
      void queryClient
        .refetchQueries({ queryKey: projectKeys.members(project.id), exact: true })
        .catch(() => undefined)
        .then(() => setConflict({ ...change, version: error.currentVersion ?? change.version }));
      return;
    }
    setConflict(null);
    if (
      isApiError(error, 'ACCESS_DENIED') ||
      isApiError(error, 'RESOURCE_NOT_FOUND') ||
      isApiError(error, 'PROJECT_ARCHIVED')
    ) {
      void refreshProject(queryClient, project.id);
    }
    notifyError(errorText(error).message);
  };

  const changeRole = (change: ProjectRoleChange, member: Pick<ProjectMember, 'displayName'>) => {
    setPendingChange(change);
    updateRole.mutate(change, {
      onSuccess: (saved) => {
        setPendingChange(null);
        setConflict(null);
        notifySuccess(t('members.roleChanged', { name: member.displayName, role: t(`role.${saved.role}`) }));
      },
      onError: (error) => {
        setPendingChange(null);
        handleRoleError(error, change);
      },
    });
  };

  const requestRole = (member: ProjectMember, role: ProjectRole) => {
    if (role === 'VIEWER') {
      // A viewer cannot be an assignee: the server clears their assignments (D-044) — say so before doing it.
      setViewerChange({ value: { member, version: member.version }, open: true });
      return;
    }
    changeRole({ userId: member.userId, role, version: member.version }, member);
  };

  const confirmViewer = async ({ member, version }: { member: ProjectMember; version: number }) => {
    try {
      const saved = await updateRole.mutateAsync({ userId: member.userId, role: 'VIEWER', version });
      setViewerChange((current) => (current ? { ...current, open: false } : null));
      notifySuccess(t('members.roleChanged', { name: member.displayName, role: t(`role.${saved.role}`) }));
    } catch (error) {
      if (isApiError(error, 'VERSION_CONFLICT')) {
        // The dialog now says the role changed elsewhere; confirming again applies it on the server's version.
        const latest = error.currentVersion ?? version;
        setViewerChange((current) => (current ? { ...current, value: { ...current.value, version: latest } } : null));
      }
      if (isApiError(error, 'VERSION_CONFLICT') || isApiError(error, 'ACCESS_DENIED')) {
        await refreshProject(queryClient, project.id).catch(() => undefined);
      }
      throw error;
    }
  };

  const confirmRemoval = async (member: ProjectMember) => {
    const leaving = member.userId === me.id;
    try {
      await removeMember.mutateAsync(member.userId);
    } catch (error) {
      if (isApiError(error, 'ACCESS_DENIED') || isApiError(error, 'PROJECT_ARCHIVED')) {
        await refreshProject(queryClient, project.id).catch(() => undefined);
      }
      throw error;
    }
    setRemoval((current) => (current ? { ...current, open: false } : null));
    if (leaving) {
      notifySuccess(t('members.left'));
      // Without the membership the project may be unreadable now: once its page is gone, drop what was cached.
      void Promise.resolve(navigate(workspaceProjectsPath(project.workspaceId))).then(() =>
        queryClient.removeQueries({ queryKey: projectKeys.detail(project.id) }),
      );
      return;
    }
    notifySuccess(t('members.removed', { name: member.displayName }));
  };

  const removalMember = removal?.value ?? null;
  const removalIsMe = removalMember?.userId === me.id;

  return (
    <Section
      id="project-members"
      title={t('members.title')}
      actions={
        manage && !personal ? (
          <Group gap="sm">
            <Button onClick={openAdd}>{t('members.add')}</Button>
            <Button variant="default" onClick={openTeam}>
              {t('members.addFromTeam')}
            </Button>
          </Group>
        ) : null
      }
    >
      <Stack gap={4}>
        {personal ? <Text size="sm">{t('members.personalRestricted')}</Text> : null}
        {project.archived ? <Text size="sm">{t('members.archivedHint')}</Text> : null}
        {!project.archived && !personal && !manage ? <Text size="sm">{t('members.manageHint')}</Text> : null}
        {manage && !personal ? <Text size="sm">{t('members.ownerHint')}</Text> : null}
        {manage && !iAmExplicit && members.isSuccess ? <Text size="sm">{t('members.implicitHint')}</Text> : null}
      </Stack>

      {members.isPending ? (
        <Stack gap="xs" role="status">
          <VisuallyHidden>{tCommon('loading')}</VisuallyHidden>
          {[0, 1, 2].map((index) => (
            <Skeleton key={index} height={36} aria-hidden="true" />
          ))}
        </Stack>
      ) : members.isError ? (
        <ErrorAlert error={members.error} onRetry={() => void members.refetch()} />
      ) : (
        <>
          <Text size="sm">{t('members.total', { count: items.length })}</Text>
          <Table.ScrollContainer minWidth={640}>
            <Table striped verticalSpacing="xs">
              <Table.Caption>{t('members.tableCaption')}</Table.Caption>
              <Table.Thead>
                <Table.Tr>
                  <Table.Th scope="col">{t('members.columnName')}</Table.Th>
                  <Table.Th scope="col">{t('members.columnEmail')}</Table.Th>
                  <Table.Th scope="col">{t('members.columnRole')}</Table.Th>
                  <Table.Th scope="col">{t('members.columnJoinedAt')}</Table.Th>
                  <Table.Th scope="col">{t('members.columnActions')}</Table.Th>
                </Table.Tr>
              </Table.Thead>
              <Table.Tbody>
                {items.map((member) => {
                  const isOwner = member.userId === project.ownerId;
                  const isMe = member.userId === me.id;
                  return (
                    <MemberRow
                      key={member.userId}
                      member={member}
                      isMe={isMe}
                      isOwner={isOwner}
                      canChangeRole={manage && !isOwner}
                      displayedRole={pendingChange?.userId === member.userId ? pendingChange.role : member.role}
                      busy={updateRole.isPending}
                      onChangeRole={(role) => requestRole(member, role)}
                      canRemove={manage && !isOwner && !isMe}
                      canLeave={isMe && !isOwner && !project.archived}
                      onRemove={() => setRemoval({ value: member, open: true })}
                    />
                  );
                })}
              </Table.Tbody>
            </Table>
          </Table.ScrollContainer>
        </>
      )}

      <AddProjectMemberModal
        project={project}
        existingUserIds={existingUserIds}
        opened={addOpened}
        onClose={closeAdd}
        onAdded={(member) => {
          closeAdd();
          notifySuccess(t('addMember.success', { name: member.displayName }));
        }}
      />
      <AddMembersFromTeamModal
        project={project}
        opened={teamOpened}
        onClose={closeTeam}
        onAdded={(result) => {
          closeTeam();
          notifySuccess(t('addFromTeam.result', result));
        }}
      />
      <ConfirmDialog
        opened={viewerChange?.open ?? false}
        targetKey={viewerChange?.value.member.userId ?? 'none'}
        title={t('roleChange.viewerTitle')}
        confirmLabel={t('roleChange.viewerSubmit')}
        danger
        onClose={() => setViewerChange((current) => (current ? { ...current, open: false } : null))}
        onConfirm={() => (viewerChange ? confirmViewer(viewerChange.value) : Promise.resolve())}
      >
        {viewerChange ? (
          <Stack gap="xs">
            <Text fw={700}>{t('roleChange.viewerConfirm', { name: viewerChange.value.member.displayName })}</Text>
            <Text size="sm">{t('roleChange.viewerConsequences')}</Text>
          </Stack>
        ) : null}
      </ConfirmDialog>
      <ConfirmDialog
        opened={removal?.open ?? false}
        targetKey={removalMember?.userId ?? 'none'}
        title={removalIsMe ? t('leave.title') : t('removeMember.title')}
        confirmLabel={removalIsMe ? t('leave.submit') : t('removeMember.submit')}
        danger
        onClose={() => setRemoval((current) => (current ? { ...current, open: false } : null))}
        onConfirm={() => (removalMember ? confirmRemoval(removalMember) : Promise.resolve())}
        // The removed member's row (with the button that opened this) goes away; the section heading takes the focus.
        focusAfterSuccess={() => document.getElementById('project-members-heading')}
      >
        {removalMember ? (
          <Stack gap="xs">
            <Text fw={700}>
              {removalIsMe
                ? t('leave.confirm', { name: project.name })
                : t('removeMember.confirm', { name: removalMember.displayName })}
            </Text>
            <Text size="sm">{removalIsMe ? t('leave.consequences') : t('removeMember.consequences')}</Text>
          </Stack>
        ) : null}
      </ConfirmDialog>
      <ConflictDialog
        opened={conflict !== null}
        reapplying={updateRole.isPending}
        onReapply={() => {
          if (conflict) {
            const member = items.find((item) => item.userId === conflict.userId);
            changeRole(conflict, member ?? { displayName: '' });
          }
        }}
        onDiscard={() => setConflict(null)}
        onClose={() => setConflict(null)}
      />
    </Section>
  );
}

interface MemberRowProps {
  member: ProjectMember;
  isMe: boolean;
  isOwner: boolean;
  canChangeRole: boolean;
  displayedRole: ProjectRole;
  busy: boolean;
  onChangeRole: (role: ProjectRole) => void;
  canRemove: boolean;
  canLeave: boolean;
  onRemove: () => void;
}

function MemberRow({
  member,
  isMe,
  isOwner,
  canChangeRole,
  displayedRole,
  busy,
  onChangeRole,
  canRemove,
  canLeave,
  onRemove,
}: MemberRowProps) {
  const { t } = useTranslation('project');
  const { dateTime } = useFormatters();

  return (
    <Table.Tr>
      <Table.Th scope="row" fw={500}>
        <Group gap="xs" wrap="wrap">
          <span>
            {member.displayName}
            {isMe ? ` (${t('members.you')})` : null}
          </span>
          {isOwner ? (
            <Badge variant="default" tt="none" leftSection={<StarIcon size={12} />}>
              {t('members.ownerBadge')}
            </Badge>
          ) : null}
        </Group>
      </Table.Th>
      <Table.Td>{member.email}</Table.Td>
      <Table.Td>
        {canChangeRole ? (
          <Select
            aria-label={t('members.roleFor', { name: member.displayName })}
            data={PROJECT_ROLES.map((role) => ({ value: role, label: t(`role.${role}`) }))}
            value={displayedRole}
            allowDeselect={false}
            disabled={busy}
            size="xs"
            w={140}
            onChange={(value) => {
              const next = PROJECT_ROLES.find((role) => role === value);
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
      <Table.Td>
        {canRemove ? (
          <Button
            size="compact-sm"
            variant="default"
            aria-label={t('members.removeFor', { name: member.displayName })}
            onClick={onRemove}
          >
            {t('members.remove')}
          </Button>
        ) : canLeave ? (
          <Button size="compact-sm" variant="default" onClick={onRemove}>
            {t('members.leave')}
          </Button>
        ) : null}
      </Table.Td>
    </Table.Tr>
  );
}
