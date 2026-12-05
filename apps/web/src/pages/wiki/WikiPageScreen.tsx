import { Button, Group, Paper, Stack, Text } from '@mantine/core';
import { useQuery } from '@tanstack/react-query';
import { useState } from 'react';
import { useTranslation } from 'react-i18next';
import { Navigate, useParams } from 'react-router';

import { ApiError } from '@/api/errors';
import { ContentLoader } from '@/components/ContentLoader';
import { ErrorAlert } from '@/components/ErrorAlert';
import { InaccessiblePanel } from '@/components/InaccessiblePanel';
import { useFormatters } from '@/features/account/use-formatters';
import { wikiPageQuery, wikiPagesQuery } from '@/features/wiki/api';
import { WikiContentView } from '@/features/wiki/editor/WikiContentView';
import { WikiEditor } from '@/features/wiki/editor/WikiEditor';
import { WikiPageFiles } from '@/features/wiki/files/WikiPageFiles';
import { wikiPagePath } from '@/features/wiki/paths';
import { ancestorIds } from '@/features/wiki/tree/build-tree';
import type { Workspace } from '@/features/workspaces/api';
import { usePageTitle } from '@/lib/use-page-title';

import { useWikiBreadcrumbs } from './wiki-breadcrumbs';
import { useWikiWorkspace } from './wiki-outlet';
import { WikiHeader } from './WikiLayout';

/**
 * One wiki page (FR-356): breadcrumbs through its ancestors, its title, who changed it last and the document — read
 * only, or in the editor (FR-357, FR-358 — every member edits, FR-364). A trashed page, one I cannot read and an
 * unknown id are all the same 404 panel (D-010), beside the tree of the workspace I can read — except while editing:
 * then the editor stays with the draft, and its save shows the 404 notice with "copy my draft". The page's files
 * (W12) are listed below the document — in the editor too, which also takes uploads.
 */
export function WikiPageScreen() {
  const { pageId = '' } = useParams();
  const workspace = useWikiWorkspace();
  return <WikiPageView key={pageId} workspace={workspace} pageId={pageId} />;
}

function WikiPageView({ workspace, pageId }: { workspace: Workspace; pageId: string }) {
  const { t } = useTranslation('wiki');
  const { t: tCommon } = useTranslation();
  const { dateTime } = useFormatters();
  const page = useQuery(wikiPageQuery(workspace.id, pageId));
  const pages = useQuery(wikiPagesQuery(workspace.id));
  const breadcrumbs = useWikiBreadcrumbs(workspace, false);
  const [editing, setEditing] = useState(false);
  const notFound = page.error instanceof ApiError && page.error.status === 404;
  usePageTitle(notFound ? tCommon('inaccessible.title') : (page.data?.title ?? t('title')));

  if (notFound && !(editing && page.data)) {
    return <InaccessiblePanel />;
  }
  if (page.isPending) {
    return <ContentLoader />;
  }
  if (!page.data) {
    return <ErrorAlert error={page.error} onRetry={() => void page.refetch()} />;
  }
  if (page.data.workspaceId !== workspace.id) {
    // An address with another workspace than the page's own: the page's address.
    return <Navigate replace to={wikiPagePath(page.data.workspaceId, page.data.id)} />;
  }

  const { doc } = page.data;
  const titles = new Map((pages.data ?? []).map((summary) => [summary.id, summary.title]));
  const ancestors = ancestorIds(pages.data ?? [], page.data.id).flatMap((id) => {
    const title = titles.get(id);
    return title === undefined ? [] : [{ label: title, to: wikiPagePath(workspace.id, id) }];
  });

  return (
    <WikiHeader breadcrumbs={[...breadcrumbs, ...ancestors, { label: page.data.title }]} title={page.data.title}>
      <Stack gap="sm">
        <Group justify="space-between" wrap="wrap">
          <Text size="sm" c="dimmed">
            {t('page.updated', { name: page.data.updatedBy.displayName, time: dateTime(page.data.updatedAt) })}
          </Text>
          {editing ? null : (
            <Button size="xs" variant="default" onClick={() => setEditing(true)}>
              {t('page.edit')}
            </Button>
          )}
        </Group>
        {editing ? (
          <WikiEditor page={page.data} role={workspace.myRole} onClose={() => setEditing(false)} />
        ) : (
          <>
            <Paper withBorder p="lg">
              <WikiContentView doc={page.data.doc} label={t('page.contentLabel', { title: page.data.title })} />
            </Paper>
            <WikiPageFiles
              workspaceId={workspace.id}
              pageId={page.data.id}
              role={workspace.myRole}
              currentDoc={() => doc}
            />
          </>
        )}
      </Stack>
    </WikiHeader>
  );
}
