import { MutationCache, QueryCache, QueryClient } from '@tanstack/react-query';

import { ApiError } from '@/api/errors';
import { handleRequestError } from '@/features/auth/session';

const MAX_QUERY_RETRIES = 2;

/**
 * 4xx answers (validation, permission, not found, conflict, rate limit) will not
 * change by asking again, so only network failures and 5xx are retried.
 */
export function shouldRetryQuery(failureCount: number, error: unknown): boolean {
  if (error instanceof ApiError && error.status >= 400 && error.status < 500) {
    return false;
  }
  return failureCount < MAX_QUERY_RETRIES;
}

export function createQueryClient(): QueryClient {
  const queryClient: QueryClient = new QueryClient({
    // Every request, query or mutation, reports a lost session in one place (401 → sign-in screen with returnTo).
    queryCache: new QueryCache({
      onError: (error, query) => handleRequestError(queryClient, error, query.queryKey),
    }),
    mutationCache: new MutationCache({
      onError: (error) => handleRequestError(queryClient, error),
    }),
    defaultOptions: {
      queries: {
        staleTime: 30_000,
        retry: shouldRetryQuery,
      },
      mutations: {
        // Writes are never repeated automatically (a retried POST could create a duplicate).
        retry: false,
      },
    },
  });
  return queryClient;
}
