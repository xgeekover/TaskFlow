import { Group, Paper, Stack, Text, Title } from '@mantine/core';
import { useQuery } from '@tanstack/react-query';
import type { ReactNode } from 'react';
import { useTranslation } from 'react-i18next';
import { useParams } from 'react-router';

import { ApiError } from '@/api/errors';
import { ContentLoader } from '@/components/ContentLoader';
import { ErrorAlert } from '@/components/ErrorAlert';
import { InaccessiblePanel } from '@/components/InaccessiblePanel';
import { type Workspace, workspaceQuery } from '@/features/workspaces/api';
import { workspaceDisplayName } from '@/features/workspaces/permissions';
import { WorkspaceDetailsSection } from '@/features/workspaces/WorkspaceDetailsSection';
import { WorkspaceMembersSection } from '@/features/workspaces/WorkspaceMembersSection';
import { WorkspaceTypeBadge } from '@/features/workspaces/WorkspaceTypeBadge';
import { usePageTitle } from '@/lib/use-page-title';

/**
 * SCR-06 workspace management. A workspace I cannot read is 404 and shown exactly like one that does not exist
 * (D-010). Sections are keyed by the workspace id so switching workspaces never carries a half-edited form over.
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
  const name = workspaceDisplayName(workspace, t);
  usePageTitle(name);

  return (
    <Stack gap="xl" maw={960}>
      <Stack gap="xs">
        <Title order={1}>{name}</Title>
        <Group gap="sm" wrap="wrap">
          <WorkspaceTypeBadge type={workspace.type} />
          <Text size="sm">{t('myRole', { role: t(`role.${workspace.myRole}`) })}</Text>
          <Text size="sm">{t('memberCount', { count: workspace.memberCount })}</Text>
        </Group>
      </Stack>
      <DetailSection id="workspace-details" title={t('detail.infoTitle')}>
        <WorkspaceDetailsSection key={workspace.id} workspace={workspace} />
      </DetailSection>
      <DetailSection id="workspace-members" title={t('members.title')}>
        <WorkspaceMembersSection key={workspace.id} workspace={workspace} />
      </DetailSection>
    </Stack>
  );
}

function DetailSection({ id, title, children }: { id: string; title: string; children: ReactNode }) {
  const headingId = `${id}-heading`;
  return (
    <Paper component="section" aria-labelledby={headingId} withBorder p="lg">
      <Stack gap="md">
        <Title order={2} size="h3" id={headingId}>
          {title}
        </Title>
        {children}
      </Stack>
    </Paper>
  );
}
