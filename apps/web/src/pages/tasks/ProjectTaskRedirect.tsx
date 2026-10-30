import { Navigate, useParams } from 'react-router';

import { taskPath } from '@/features/tasks/paths';

/**
 * `/projects/:projectId/tasks/:taskId` (the address AC-344 types in) opens the task screen. A task id is enough — the
 * server checks access to the task's own project, so the project segment grants nothing and is not trusted.
 */
export function ProjectTaskRedirect() {
  const { taskId = '' } = useParams();
  return <Navigate to={taskPath(taskId)} replace />;
}
