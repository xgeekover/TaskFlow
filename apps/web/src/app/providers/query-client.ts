import { QueryClient } from '@tanstack/react-query';

import { ApiError } from '@/api/errors';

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
  return new QueryClient({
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
}
