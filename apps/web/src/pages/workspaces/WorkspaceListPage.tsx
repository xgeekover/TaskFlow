import { Anchor, Badge, Button, Group, Paper, Skeleton, Stack, Text, Title, VisuallyHidden } from '@mantine/core';
import { useDisclosure } from '@mantine/hooks';
import { useQuery } from '@tanstack/react-query';
import { useState } from 'react';
import { useTranslation } from 'react-i18next';
import { Link } from 'react-router';

import { ErrorAlert } from '@/components/ErrorAlert';
import { type Workspace, workspaceListQuery } from '@/features/workspaces/api';
import { CreateWorkspaceModal } from '@/features/workspaces/CreateWorkspaceModal';
import { workspacePath } from '@/features/workspaces/current-workspace';
import { workspaceDisplayName } from '@/features/workspaces/permissions';
import { WorkspaceTypeBadge } from '@/features/workspaces/WorkspaceTypeBadge';
import { notifySuccess } from '@/lib/notify';
import { usePageTitle } from '@/lib/use-page-title';

/** SCR-06 — every workspace I belong to (PERSONAL first, by the server's order) and creating a TEAM workspace. */
export function WorkspaceListPage() {
  const { t } = useTranslation('workspace');
  const { t: tPages } = useTranslation('pages');
  const title = tPages('workspaces.title');
  usePageTitle(title);
  const workspaces = useQuery(workspaceListQuery());
  const [createOpened, { open: openCreate, close: closeCreate }] = useDisclosure(false);
  const [createdId, setCreatedId] = useState<string | null>(null);

  return (
    <Stack gap="lg">
      <Group justify="space-between" align="flex-start" gap="md">
        <Stack gap={4} maw={640}>
          <Title order={1}>{title}</Title>
          <Text>{t('list.description')}</Text>
        </Stack>
        <Button onClick={openCreate}>{t('list.create')}</Button>
      </Group>

      {workspaces.isPending ? (
        <WorkspaceListSkeleton />
      ) : workspaces.isError ? (
        <ErrorAlert error={workspaces.error} onRetry={() => void workspaces.refetch()} />
      ) : (
        <>
          <Stack component="ul" gap="sm" m={0} p={0} style={{ listStyle: 'none' }}>
            {workspaces.data.map((workspace) => (
              <WorkspaceListItem key={workspace.id} workspace={workspace} justCreated={workspace.id === createdId} />
            ))}
          </Stack>
          {workspaces.data.some((workspace) => workspace.type === 'TEAM') ? null : (
            <Paper withBorder p="lg">
              <Stack gap="xs" align="flex-start">
                <Title order={2} size="h4">
                  {t('list.teamEmptyTitle')}
                </Title>
                <Text>{t('list.teamEmptyDescription')}</Text>
                <Button variant="light" onClick={openCreate}>
                  {t('list.create')}
                </Button>
              </Stack>
            </Paper>
          )}
        </>
      )}

      <CreateWorkspaceModal
        opened={createOpened}
        onClose={closeCreate}
        onCreated={(workspace) => {
          setCreatedId(workspace.id);
          closeCreate();
          notifySuccess(t('create.success', { name: workspace.name }));
        }}
      />
    </Stack>
  );
}

function WorkspaceListItem({ workspace, justCreated }: { workspace: Workspace; justCreated: boolean }) {
  const { t } = useTranslation('workspace');

  return (
    <Paper component="li" withBorder p="md" bd={justCreated ? '2px solid var(--mantine-primary-color-filled)' : undefined}>
      <Stack gap={6}>
        <Group gap="xs" wrap="wrap">
          <Anchor component={Link} to={workspacePath(workspace.id)} fw={700} fz="lg">
            {workspaceDisplayName(workspace, t)}
          </Anchor>
          <WorkspaceTypeBadge type={workspace.type} />
          {justCreated ? (
            <Badge variant="filled" tt="none">
              {t('list.justCreated')}
            </Badge>
          ) : null}
        </Group>
        <Group gap="md" wrap="wrap">
          <Text size="sm">{t('myRole', { role: t(`role.${workspace.myRole}`) })}</Text>
          <Text size="sm">{t('memberCount', { count: workspace.memberCount })}</Text>
        </Group>
      </Stack>
    </Paper>
  );
}

function WorkspaceListSkeleton() {
  const { t } = useTranslation();
  return (
    <Stack gap="sm" role="status">
      <VisuallyHidden>{t('loading')}</VisuallyHidden>
      {[0, 1, 2].map((index) => (
        <Skeleton key={index} height={76} radius="md" aria-hidden="true" />
      ))}
    </Stack>
  );
}
