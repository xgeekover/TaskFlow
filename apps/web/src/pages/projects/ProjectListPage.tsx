import {
  Anchor,
  Button,
  Group,
  Paper,
  SegmentedControl,
  Skeleton,
  Stack,
  Text,
  Title,
  VisuallyHidden,
} from '@mantine/core';
import { useDisclosure } from '@mantine/hooks';
import { useQuery } from '@tanstack/react-query';
import { useTranslation } from 'react-i18next';
import { Link, useNavigate, useParams, useSearchParams } from 'react-router';

import { ApiError } from '@/api/errors';
import { ContentLoader } from '@/components/ContentLoader';
import { ErrorAlert } from '@/components/ErrorAlert';
import { InaccessiblePanel } from '@/components/InaccessiblePanel';
import { LabelledPagination } from '@/components/LabelledPagination';
import { type Project, projectListQuery } from '@/features/projects/api';
import { CreateProjectModal } from '@/features/projects/CreateProjectModal';
import { projectPath } from '@/features/projects/paths';
import { PersonalTodoQuickAdd } from '@/features/projects/PersonalTodoQuickAdd';
import { ArchivedBadge, ProjectPeriod, ProjectProgress, ProjectStatusBadge } from '@/features/projects/ProjectBadges';
import { type Workspace, workspaceQuery } from '@/features/workspaces/api';
import { workspaceDisplayName } from '@/features/workspaces/permissions';
import { notifySuccess } from '@/lib/notify';
import { ARCHIVED_PARAM, PAGE_PARAM, readArchived, readPage, withParam } from '@/lib/search-params';
import { usePageTitle } from '@/lib/use-page-title';

/**
 * SCR-07 — the projects of one workspace that I can access (the server filters, D-013): status, period, progress and
 * my role per project; archived projects are a separate view (`?archived=true`), the page is in the URL too. Any
 * member may create a project. In the personal workspace the "my to-dos" quick add comes first (FR-042).
 */
export function ProjectListPage() {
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
  return <ProjectList key={workspaceId} workspace={workspace.data} />;
}

function ProjectList({ workspace }: { workspace: Workspace }) {
  const { t } = useTranslation('project');
  const { t: tPages } = useTranslation('pages');
  const { t: tWorkspace } = useTranslation('workspace');
  const { t: tCommon } = useTranslation();
  const navigate = useNavigate();
  const [searchParams, setSearchParams] = useSearchParams();
  const archived = readArchived(searchParams);
  const page = readPage(searchParams);
  const projects = useQuery(projectListQuery({ workspaceId: workspace.id, archived, page: page - 1 }));
  const [createOpened, { open: openCreate, close: closeCreate }] = useDisclosure(false);
  // Access lost after the workspace loaded (removed meanwhile): the same "not found or no access" screen.
  const lostAccess = projects.error instanceof ApiError && projects.error.status === 404;
  usePageTitle(lostAccess ? tCommon('inaccessible.title') : tPages('projects.title'));

  if (lostAccess) {
    return <InaccessiblePanel />;
  }

  return (
    <Stack gap="lg" maw={1100}>
      <Group justify="space-between" align="flex-start" gap="md">
        <Stack gap={4} maw={640}>
          <Title order={1}>{tPages('projects.title')}</Title>
          <Text>{t('list.description', { workspace: workspaceDisplayName(workspace, tWorkspace) })}</Text>
        </Stack>
        <Button onClick={openCreate}>{t('create.open')}</Button>
      </Group>

      {workspace.type === 'PERSONAL' ? <PersonalTodoQuickAdd workspaceId={workspace.id} /> : null}

      <SegmentedControl
        aria-label={t('list.viewLabel')}
        value={archived ? 'archived' : 'active'}
        onChange={(value) =>
          setSearchParams(
            (current) =>
              withParam(withParam(current, PAGE_PARAM, null), ARCHIVED_PARAM, value === 'archived' ? 'true' : null),
            { replace: true },
          )
        }
        data={[
          { value: 'active', label: t('list.viewActive') },
          { value: 'archived', label: t('list.viewArchived') },
        ]}
        style={{ alignSelf: 'flex-start' }}
      />

      {projects.isPending ? (
        <Stack gap="sm" role="status">
          <VisuallyHidden>{tCommon('loading')}</VisuallyHidden>
          {[0, 1, 2].map((index) => (
            <Skeleton key={index} height={96} radius="md" aria-hidden="true" />
          ))}
        </Stack>
      ) : projects.isError ? (
        <ErrorAlert error={projects.error} onRetry={() => void projects.refetch()} />
      ) : projects.data.items.length === 0 ? (
        archived ? (
          <Text>{t('list.emptyArchived')}</Text>
        ) : (
          <Paper withBorder p="lg">
            <Stack gap="xs" align="flex-start">
              <Title order={2} size="h4">
                {t('list.emptyTitle')}
              </Title>
              <Text>{t('list.emptyDescription')}</Text>
              <Button variant="light" onClick={openCreate}>
                {t('create.open')}
              </Button>
            </Stack>
          </Paper>
        )
      ) : (
        <>
          <Text size="sm">{t('list.total', { count: projects.data.totalElements })}</Text>
          <Stack component="ul" gap="sm" m={0} p={0} style={{ listStyle: 'none' }}>
            {projects.data.items.map((project) => (
              <ProjectListItem key={project.id} project={project} />
            ))}
          </Stack>
          <LabelledPagination
            label={t('list.pagination')}
            page={page}
            totalPages={projects.data.totalPages}
            onChange={(next) =>
              setSearchParams((current) => withParam(current, PAGE_PARAM, next > 1 ? String(next) : null), {
                replace: true,
              })
            }
          />
        </>
      )}

      <CreateProjectModal
        workspace={workspace}
        opened={createOpened}
        onClose={closeCreate}
        onCreated={(project) => {
          closeCreate();
          notifySuccess(t('create.success', { name: project.name }));
          // AC-021: the new project opens.
          void navigate(projectPath(project.id));
        }}
      />
    </Stack>
  );
}

function ProjectListItem({ project }: { project: Project }) {
  const { t } = useTranslation('project');

  return (
    <Paper component="li" withBorder p="md">
      <Stack gap={8}>
        <Group gap="xs" wrap="wrap">
          <Anchor component={Link} to={projectPath(project.id)} fw={700} fz="lg">
            {project.name}
          </Anchor>
          <ProjectStatusBadge status={project.status} />
          {project.archived ? <ArchivedBadge label={t('archivedBadge')} /> : null}
        </Group>
        <Group gap="md" wrap="wrap">
          <Text size="sm">
            <ProjectPeriod project={project} />
          </Text>
          <Text size="sm">{t('myRole', { role: t(`role.${project.myRole}`) })}</Text>
          <Text size="sm">{t('memberCount', { count: project.memberCount })}</Text>
          {project.team ? <Text size="sm">{t('teamLabel', { name: project.team.name })}</Text> : null}
        </Group>
        <Group gap="md" wrap="wrap">
          <ProjectProgress progress={project.taskCounts.progress} />
          <Text size="sm">
            {t('counts.summary', { total: project.taskCounts.total, done: project.taskCounts.done })}
          </Text>
        </Group>
      </Stack>
    </Paper>
  );
}
