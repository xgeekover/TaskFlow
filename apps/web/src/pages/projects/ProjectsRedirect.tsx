import { Navigate } from 'react-router';

import { ContentLoader } from '@/components/ContentLoader';
import { useCurrentWorkspace, workspaceProjectsPath } from '@/features/workspaces/current-workspace';

/**
 * `/projects` has no workspace in it; projects are listed per workspace (`/workspaces/:workspaceId/projects`, FR-011,
 * A-14). Waits for the workspace list so a remembered workspace I left is not used.
 */
export function ProjectsRedirect() {
  const { currentId, workspaces } = useCurrentWorkspace();

  if (workspaces.isPending) {
    return <ContentLoader />;
  }
  return <Navigate to={workspaceProjectsPath(currentId)} replace />;
}
