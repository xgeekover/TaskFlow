import { Stack, Text, Title } from '@mantine/core';
import { useQuery } from '@tanstack/react-query';
import { useTranslation } from 'react-i18next';

import { wikiPagesQuery } from '@/features/wiki/api';
import { workspaceDisplayName } from '@/features/workspaces/permissions';
import { usePageTitle } from '@/lib/use-page-title';

import { useWikiBreadcrumbs } from './wiki-breadcrumbs';
import { useWikiWorkspace } from './wiki-outlet';
import { WikiHeader } from './WikiLayout';

/** The wiki of a workspace (FR-349 — every workspace has one): a hint where to start, beside the page tree. */
export function WikiHomePage() {
  const { t } = useTranslation('wiki');
  const { t: tWorkspace } = useTranslation('workspace');
  const workspace = useWikiWorkspace();
  const pages = useQuery(wikiPagesQuery(workspace.id));
  const breadcrumbs = useWikiBreadcrumbs(workspace, true);
  usePageTitle(t('title'));
  const empty = pages.data?.length === 0;

  return (
    <WikiHeader breadcrumbs={breadcrumbs} title={t('title')}>
      <Stack gap="sm" maw={640}>
        <Text>{t('description', { workspace: workspaceDisplayName(workspace, tWorkspace) })}</Text>
        {empty ? (
          <>
            <Title order={2} size="h4">
              {t('home.emptyTitle')}
            </Title>
            <Text>{t('home.emptyText')}</Text>
          </>
        ) : pages.data ? (
          <Text>{t('home.pick')}</Text>
        ) : null}
      </Stack>
    </WikiHeader>
  );
}
