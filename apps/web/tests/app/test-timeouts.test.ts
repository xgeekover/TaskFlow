import { getConfig } from '@testing-library/react';
import { describe, expect, it } from 'vitest';

import {
  ASYNC_UTIL_TIMEOUT_MS,
  SLOWEST_MEASURED_TEST_MS,
  SLOWEST_MEASURED_WAIT_MS,
  TEST_TIMEOUT_MS,
} from '../support/timeouts';

/** The time budgets set in tests/setup.ts really reach the tests, and fit together (P3-FIX-W2). */
describe('unit test time budgets', () => {
  it('lets findBy*/waitFor retry for longer than the slowest wait measured under load', () => {
    expect(getConfig().asyncUtilTimeout).toBe(ASYNC_UTIL_TIMEOUT_MS);
    expect(ASYNC_UTIL_TIMEOUT_MS).toBeGreaterThan(SLOWEST_MEASURED_WAIT_MS);
  });

  it('gives each test room to report a wait that fails at the end of the slowest measured test', ({ task }) => {
    // A test takes its timeout when it is collected, after the setup file ran.
    expect(task.timeout).toBe(TEST_TIMEOUT_MS);
    expect(TEST_TIMEOUT_MS).toBeGreaterThan(SLOWEST_MEASURED_TEST_MS + ASYNC_UTIL_TIMEOUT_MS);
  });
});
