import { describe, expect, it } from 'vitest';

import { ApiError } from '@/api/errors';
import { createQueryClient, shouldRetryQuery } from '@/app/providers/query-client';

describe('query client defaults', () => {
  it.each([400, 401, 403, 404, 409, 422, 429])('does not retry a %i response', (status) => {
    expect(shouldRetryQuery(0, new ApiError({ status }))).toBe(false);
  });

  it('retries server errors and network failures a limited number of times', () => {
    expect(shouldRetryQuery(0, new ApiError({ status: 503 }))).toBe(true);
    expect(shouldRetryQuery(1, new TypeError('Failed to fetch'))).toBe(true);
    expect(shouldRetryQuery(2, new TypeError('Failed to fetch'))).toBe(false);
  });

  it('never retries mutations', () => {
    expect(createQueryClient().getDefaultOptions().mutations?.retry).toBe(false);
  });
});
