import { useTranslation } from 'react-i18next';

import type { BreadcrumbItem } from '@/components/PageBreadcrumbs';
import { wikiPath } from '@/features/wiki/paths';
import type { Workspace } from '@/features/workspaces/api';
import { workspacePath } from '@/features/workspaces/current-workspace';
import { workspaceDisplayName } from '@/features/workspaces/permissions';

/** The first breadcrumbs of every wiki screen: the workspace, then the wiki (a link unless it is the current page). */
export function useWikiBreadcrumbs(workspace: Workspace, wikiIsCurrent: boolean): BreadcrumbItem[] {
  const { t } = useTranslation('wiki');
  const { t: tWorkspace } = useTranslation('workspace');
  return [
    { label: workspaceDisplayName(workspace, tWorkspace), to: workspacePath(workspace.id) },
    wikiIsCurrent ? { label: t('title') } : { label: t('title'), to: wikiPath(workspace.id) },
  ];
}
