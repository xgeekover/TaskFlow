import { useOutletContext } from 'react-router';

import type { Workspace } from '@/features/workspaces/api';

/** What the wiki layout (`WikiLayout`) hands to its screens: the workspace it has already checked I can read. */
export interface WikiOutletContext {
  workspace: Workspace;
}

/** The workspace of the wiki screen, from the wiki layout route around it. */
export function useWikiWorkspace(): Workspace {
  return useOutletContext<WikiOutletContext>().workspace;
}
