/**
 * Requests that no test double answered during the current test. `tests/setup.ts` empties it before each test and
 * fails the test afterwards if anything is left, so a forgotten mock cannot pass silently as a "network error".
 */
export const unmockedRequests: string[] = [];
