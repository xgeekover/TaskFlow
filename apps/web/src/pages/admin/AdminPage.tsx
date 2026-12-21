import { Skeleton, Stack, Table, Text, Title, VisuallyHidden } from '@mantine/core';
import { useQuery } from '@tanstack/react-query';
import { useTranslation } from 'react-i18next';
import { useSearchParams } from 'react-router';

import { ApiError } from '@/api/errors';
import { ErrorAlert } from '@/components/ErrorAlert';
import { InaccessiblePanel } from '@/components/InaccessiblePanel';
import { LabelledPagination } from '@/components/LabelledPagination';
import { type AdminProjectSummary, adminProjectsQuery } from '@/features/admin/api';
import { ArchivedBadge } from '@/features/projects/ProjectBadges';
import { workspaceDisplayName } from '@/features/workspaces/permissions';
import { PAGE_PARAM, readPage, withParam } from '@/lib/search-params';
import { usePageTitle } from '@/lib/use-page-title';

/**
 * System administration (D-147) — reached through `RequireSystemAdmin`. For now one read-only list: every project of
 * every workspace (personal ones included), with its workspace, the owner's display name and whether it is archived;
 * the page is in the URL. A content screen, so it uses the whole width (D-146). Later cards add editing here.
 */
export function AdminPage() {
  const { t } = useTranslation('admin');
  const { t: tCommon } = useTranslation();
  const [searchParams, setSearchParams] = useSearchParams();
  const page = readPage(searchParams);
  const projects = useQuery(adminProjectsQuery(page - 1));
  // Removed from the list since the session was loaded: the server answers 404 for the whole area.
  const lostAccess = projects.error instanceof ApiError && projects.error.status === 404;
  usePageTitle(lostAccess ? tCommon('inaccessible.title') : t('title'));

  if (lostAccess) {
    return <InaccessiblePanel />;
  }

  return (
    <Stack gap="lg">
      <Stack gap={4}>
        <Title order={1}>{t('title')}</Title>
        <Text>{t('description')}</Text>
      </Stack>

      <Stack component="section" gap="sm" aria-labelledby="admin-projects-heading">
        <Title order={2} id="admin-projects-heading">
          {t('projects.heading')}
        </Title>
        {projects.isPending ? (
          <Stack gap="sm" role="status">
            <VisuallyHidden>{tCommon('loading')}</VisuallyHidden>
            {[0, 1, 2].map((index) => (
              <Skeleton key={index} height={40} radius="sm" aria-hidden="true" />
            ))}
          </Stack>
        ) : projects.isError ? (
          <ErrorAlert error={projects.error} onRetry={() => void projects.refetch()} />
        ) : projects.data.items.length === 0 ? (
          <Text>{t('projects.empty')}</Text>
        ) : (
          <>
            <Text size="sm">{t('projects.total', { count: projects.data.totalElements })}</Text>
            <Table.ScrollContainer minWidth={720}>
              <Table striped verticalSpacing="xs">
                <Table.Caption>{t('projects.tableCaption')}</Table.Caption>
                <Table.Thead>
                  <Table.Tr>
                    <Table.Th scope="col">{t('projects.columnProject')}</Table.Th>
                    <Table.Th scope="col">{t('projects.columnWorkspace')}</Table.Th>
                    <Table.Th scope="col">{t('projects.columnWorkspaceType')}</Table.Th>
                    <Table.Th scope="col">{t('projects.columnOwner')}</Table.Th>
                    <Table.Th scope="col">{t('projects.columnState')}</Table.Th>
                  </Table.Tr>
                </Table.Thead>
                <Table.Tbody>
                  {projects.data.items.map((project) => (
                    <AdminProjectRow key={project.id} project={project} />
                  ))}
                </Table.Tbody>
              </Table>
            </Table.ScrollContainer>
            <LabelledPagination
              label={t('projects.pagination')}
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
      </Stack>
    </Stack>
  );
}

/**
 * One read-only row; the archived state is a word (and an icon), never a colour alone. A personal workspace is named
 * by its type as everywhere else, the owner's display name tells them apart (no e-mail addresses — D-147).
 */
function AdminProjectRow({ project }: { project: AdminProjectSummary }) {
  const { t } = useTranslation('admin');
  const { t: tWorkspace } = useTranslation('workspace');

  return (
    <Table.Tr>
      <Table.Th scope="row" fw={500}>
        {project.name}
      </Table.Th>
      <Table.Td>{workspaceDisplayName(project.workspace, tWorkspace)}</Table.Td>
      <Table.Td>{tWorkspace(`type.${project.workspace.type}`)}</Table.Td>
      <Table.Td>{project.owner.displayName}</Table.Td>
      <Table.Td>
        {project.archived ? <ArchivedBadge label={t('projects.archived')} /> : t('projects.active')}
      </Table.Td>
    </Table.Tr>
  );
}
