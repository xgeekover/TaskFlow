import { Group, Stack, Text, Title } from '@mantine/core';
import { useQuery } from '@tanstack/react-query';
import { useTranslation } from 'react-i18next';
import { useParams } from 'react-router';

import { ApiError } from '@/api/errors';
import { ContentLoader } from '@/components/ContentLoader';
import { ErrorAlert } from '@/components/ErrorAlert';
import { InaccessiblePanel } from '@/components/InaccessiblePanel';
import { Section } from '@/components/Section';
import { TeamsSection } from '@/features/teams/TeamsSection';
import { type Workspace, workspaceQuery } from '@/features/workspaces/api';
import { canEditAttachmentLimits, workspaceDisplayName } from '@/features/workspaces/permissions';
import { WorkspaceAttachmentLimitsSection } from '@/features/workspaces/WorkspaceAttachmentLimitsSection';
import { WorkspaceDetailsSection } from '@/features/workspaces/WorkspaceDetailsSection';
import { WorkspaceMembersSection } from '@/features/workspaces/WorkspaceMembersSection';
import { WorkspaceTypeBadge } from '@/features/workspaces/WorkspaceTypeBadge';
import { usePageTitle } from '@/lib/use-page-title';

/**
 * SCR-06 workspace management: details, attachment limits (owners and admins only — D-149), members (add, roles,
 * remove, leave) and teams. A workspace I cannot read is
 * 404 and shown exactly like one that does not exist (D-010). Sections are keyed by the workspace id so switching
 * workspaces never carries a half-edited form or an open confirmation over.
 */
export function WorkspaceDetailPage() {
  const { workspaceId = '' } = useParams();
  const workspace = useQuery(workspaceQuery(workspaceId));

  if (workspace.error instanceof ApiError && workspace.error.status === 404) {
    return <InaccessiblePanel />;
  }
  if (workspace.isPending) {
    return <ContentLoader />;
  }
  if (!workspace.data) {
    return <ErrorAlert error={workspace.error} onRetry={() => void workspace.refetch()} />;
  }
  return <WorkspaceDetail workspace={workspace.data} />;
}

function WorkspaceDetail({ workspace }: { workspace: Workspace }) {
  const { t } = useTranslation('workspace');
  const { t: tTeam } = useTranslation('team');
  const name = workspaceDisplayName(workspace, t);
  usePageTitle(name);

  return (
    <Stack gap="xl">
      <Stack gap="xs">
        <Title order={1}>{name}</Title>
        <Group gap="sm" wrap="wrap">
          <WorkspaceTypeBadge type={workspace.type} />
          <Text size="sm">{t('myRole', { role: t(`role.${workspace.myRole}`) })}</Text>
          <Text size="sm">{t('memberCount', { count: workspace.memberCount })}</Text>
        </Group>
      </Stack>
      <Section id="workspace-details" title={t('detail.infoTitle')}>
        <WorkspaceDetailsSection key={workspace.id} workspace={workspace} />
      </Section>
      {canEditAttachmentLimits(workspace) ? (
        <Section id="workspace-attachment-limits" title={t('limits.title')}>
          <WorkspaceAttachmentLimitsSection key={workspace.id} workspace={workspace} />
        </Section>
      ) : null}
      <Section id="workspace-members" title={t('members.title')}>
        <WorkspaceMembersSection key={workspace.id} workspace={workspace} />
      </Section>
      <Section id="workspace-teams" title={tTeam('title')}>
        <TeamsSection key={workspace.id} workspace={workspace} />
      </Section>
    </Stack>
  );
}
