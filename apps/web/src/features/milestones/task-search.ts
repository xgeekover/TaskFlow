import { useDebouncedValue } from '@mantine/hooks';
import { useQuery } from '@tanstack/react-query';

import { projectTasksQuery, taskListParams } from '@/features/tasks/api';
import { LIMITS } from '@/lib/limits';
import { codePointLength } from '@/lib/text';

/** Tasks offered per search: enough to choose from; a longer list is narrowed by typing more of the title. */
export const TASK_SEARCH_SIZE = 50;

/**
 * The project's tasks that are not archived, searched by title on the server as the user types (`listTasks?q=`,
 * newest first) — a project has no limit on its tasks, so they are never all loaded. Used by the pickers of the
 * milestone links and the dependencies. The result is a task list (under `taskKeys.all`), refreshed with the rest.
 */
export function useProjectTaskSearch(projectId: string, search: string, enabled = true) {
  const [debounced] = useDebouncedValue(search, 250);
  const trimmed = debounced.trim();
  // The contract allows 1–100 characters; a longer search is cut (it would match nothing more anyway).
  const q = trimmed === '' ? null : [...trimmed].slice(0, LIMITS.searchQueryMax).join('');
  const query = useQuery({
    ...projectTasksQuery(projectId, taskListParams({ q, size: TASK_SEARCH_SIZE })),
    enabled,
  });
  return {
    tasks: query.data?.items ?? [],
    /** More tasks match than are offered: the user should type more of the title. */
    more: (query.data?.totalElements ?? 0) > TASK_SEARCH_SIZE,
    loading: query.isFetching,
    error: query.error,
    searching: codePointLength(search.trim()) > 0,
  };
}
