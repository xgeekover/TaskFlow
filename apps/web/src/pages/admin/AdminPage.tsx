import { Button, Group, Skeleton, Stack, Table, Text, Title, VisuallyHidden } from '@mantine/core';
import { useQuery } from '@tanstack/react-query';
import { useState } from 'react';
import { useTranslation } from 'react-i18next';
import { useSearchParams } from 'react-router';

import { ApiError } from '@/api/errors';
import { ErrorAlert } from '@/components/ErrorAlert';
import { InaccessiblePanel } from '@/components/InaccessiblePanel';
import { LabelledPagination } from '@/components/LabelledPagination';
import { useFormatters } from '@/features/account/use-formatters';
import { AdminProjectLimitDialog } from '@/features/admin/AdminProjectLimitDialog';
import { type AdminProjectSummary, adminProjectsQuery } from '@/features/admin/api';
import { ArchivedBadge } from '@/features/projects/ProjectBadges';
import { workspaceDisplayName } from '@/features/workspaces/permissions';
import { PAGE_PARAM, readPage, withParam } from '@/lib/search-params';
import { usePageTitle } from '@/lib/use-page-title';

/**
 * System administration (D-147) — reached through `RequireSystemAdmin`. One list: every project of every workspace
 * (personal ones included), with its workspace, the owner's display name, whether it is archived and its attachment
 * file limit — the administrator's override and the value that applies now; each row opens a dialog that sets the
 * override (D-149, archived projects included). The page is in the URL; a page past the last one says so and offers
 * the first page (D-147 B-B1). A content screen, so it uses the whole width (D-146).
 */
export function AdminPage() {
  const { t } = useTranslation('admin');
  const { t: tCommon } = useTranslation();
  const [searchParams, setSearchParams] = useSearchParams();
  const page = readPage(searchParams);
  const projects = useQuery(adminProjectsQuery(page - 1));
  // The row being edited: kept while the dialog closes, and looked up in the list so a re-read row is used.
  const [editing, setEditing] = useState<{ value: AdminProjectSummary; open: boolean } | null>(null);
  const editedProject = editing
    ? (projects.data?.items.find((project) => project.id === editing.value.id) ?? editing.value)
    : null;
  const goToPage = (next: number) =>
    setSearchParams((current) => withParam(current, PAGE_PARAM, next > 1 ? String(next) : null), { replace: true });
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
        ) : projects.data.totalElements === 0 ? (
          <Text>{t('projects.empty')}</Text>
        ) : projects.data.items.length === 0 ? (
          // `?page` past the last page (an old link, or projects removed since): say so, keep the pagination.
          <>
            <Group gap="sm">
              <Text>{t('projects.pageEmpty')}</Text>
              <Button size="compact-sm" variant="default" onClick={() => goToPage(1)}>
                {t('projects.firstPage')}
              </Button>
            </Group>
            <LabelledPagination
              label={t('projects.pagination')}
              page={page}
              totalPages={projects.data.totalPages}
              onChange={goToPage}
            />
          </>
        ) : (
          <>
            <Text size="sm">{t('projects.total', { count: projects.data.totalElements })}</Text>
            <Table.ScrollContainer minWidth={960}>
              <Table striped verticalSpacing="xs">
                <Table.Caption>{t('projects.tableCaption')}</Table.Caption>
                <Table.Thead>
                  <Table.Tr>
                    <Table.Th scope="col">{t('projects.columnProject')}</Table.Th>
                    <Table.Th scope="col">{t('projects.columnWorkspace')}</Table.Th>
                    <Table.Th scope="col">{t('projects.columnWorkspaceType')}</Table.Th>
                    <Table.Th scope="col">{t('projects.columnOwner')}</Table.Th>
                    <Table.Th scope="col">{t('projects.columnState')}</Table.Th>
                    <Table.Th scope="col">{t('projects.columnFileLimit')}</Table.Th>
                    <Table.Th scope="col">{t('projects.columnEffective')}</Table.Th>
                    <Table.Th scope="col">{t('projects.columnActions')}</Table.Th>
                  </Table.Tr>
                </Table.Thead>
                <Table.Tbody>
                  {projects.data.items.map((project) => (
                    <AdminProjectRow
                      key={project.id}
                      project={project}
                      onChangeLimit={() => setEditing({ value: project, open: true })}
                    />
                  ))}
                </Table.Tbody>
              </Table>
            </Table.ScrollContainer>
            <LabelledPagination
              label={t('projects.pagination')}
              page={page}
              totalPages={projects.data.totalPages}
              onChange={goToPage}
            />
          </>
        )}
      </Stack>
      <AdminProjectLimitDialog
        opened={editing?.open ?? false}
        project={editedProject}
        onClose={() => setEditing((current) => (current ? { ...current, open: false } : current))}
      />
    </Stack>
  );
}

/**
 * One row; the archived state is a word (and an icon), never a colour alone. A personal workspace is named by its type
 * as everywhere else, the owner's display name tells them apart (no e-mail addresses — D-147). The change button's
 * name holds its visible word and the project name, no number (the limits are in the cells — DEF-20261221-01).
 */
function AdminProjectRow({ project, onChangeLimit }: { project: AdminProjectSummary; onChangeLimit: () => void }) {
  const { t } = useTranslation('admin');
  const { t: tWorkspace } = useTranslation('workspace');
  const { fileSize } = useFormatters();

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
      <Table.Td>
        {project.attachmentMaxFileSizeBytes === null
          ? t('projects.followsWorkspace')
          : fileSize(project.attachmentMaxFileSizeBytes)}
      </Table.Td>
      <Table.Td>{fileSize(project.effectiveAttachmentMaxFileSizeBytes)}</Table.Td>
      <Table.Td>
        <Button
          size="compact-sm"
          variant="default"
          aria-label={t('projects.changeLimitFor', { name: project.name })}
          onClick={onChangeLimit}
        >
          {t('projects.changeLimit')}
        </Button>
      </Table.Td>
    </Table.Tr>
  );
}
