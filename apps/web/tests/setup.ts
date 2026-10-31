import '@testing-library/jest-dom/vitest';

import { cleanNotifications } from '@mantine/notifications';
import { cleanup, configure } from '@testing-library/react';
import { afterEach, beforeEach, vi } from 'vitest';

import { ASYNC_UTIL_TIMEOUT_MS, TEST_TIMEOUT_MS } from './support/timeouts';
import { unmockedRequests } from './support/unmocked';

/**
 * Time budgets for a busy machine (P3-FIX-W2, values and measurements in support/timeouts.ts). Under load — parallel
 * test files, a build, other apps — a page's first heading took over 2 s and the longest test 6.7 s, so Testing
 * Library's 1 s and Vitest's 5 s defaults failed tests that were only slow. A wait for something that never appears
 * still fails, after 3 s. The test limit is raised here because setup files run before each file's tests are
 * collected, and a test takes its timeout at collection.
 */
configure({ asyncUtilTimeout: ASYNC_UTIL_TIMEOUT_MS });
vi.setConfig({ testTimeout: TEST_TIMEOUT_MS });

// jsdom lacks a few browser APIs that Mantine components call (Mantine "Testing with Vitest" setup).
// jsdom does not implement the pseudo-element argument; drop it.
const originalGetComputedStyle = window.getComputedStyle.bind(window);
window.getComputedStyle = (element: Element) => originalGetComputedStyle(element);
window.HTMLElement.prototype.scrollIntoView = () => {};

Object.defineProperty(window, 'matchMedia', {
  writable: true,
  value: (query: string): MediaQueryList => ({
    matches: false,
    media: query,
    onchange: null,
    addListener: () => {},
    removeListener: () => {},
    addEventListener: () => {},
    removeEventListener: () => {},
    dispatchEvent: () => false,
  }),
});

class ResizeObserverStub {
  observe() {}
  unobserve() {}
  disconnect() {}
}
window.ResizeObserver = ResizeObserverStub;

// Mantine's autosizing Textarea listens for font loading on `document.fonts`, which jsdom does not implement.
if (!('fonts' in document)) {
  Object.defineProperty(document, 'fonts', {
    configurable: true,
    value: { addEventListener: () => {}, removeEventListener: () => {}, ready: Promise.resolve() },
  });
}

/**
 * Browsers resolve a relative request URL (`/api/v1/...`) against the page; Node's `Request` rejects it. The app's
 * client keeps its relative base path (D-012), so tests give `Request` the browser behaviour. Assigned once, before
 * any test module creates the client, because openapi-fetch captures `Request` when the client is created.
 */
class BrowserLikeRequest extends Request {
  constructor(input: RequestInfo | URL, init?: RequestInit) {
    super(typeof input === 'string' ? new URL(input, window.location.href) : input, init);
  }
}
globalThis.Request = BrowserLikeRequest;

/**
 * No test reaches a real network. A request a test did not mock is recorded and fails that test after it ends;
 * tests that talk to the API install `tests/support/fake-api.ts` instead.
 */
beforeEach(() => {
  unmockedRequests.length = 0;
  vi.stubGlobal(
    'fetch',
    vi.fn((input: Request) => {
      unmockedRequests.push(`${input.method} ${new URL(input.url).pathname}`);
      return Promise.reject(new TypeError('Failed to fetch (request not mocked by the test)'));
    }),
  );
});

// Vitest globals are off, so Testing Library cannot register its own cleanup.
afterEach(() => {
  cleanup();
  cleanNotifications();
  for (const cookie of document.cookie.split(';')) {
    const name = cookie.split('=')[0]?.trim();
    if (name) {
      document.cookie = `${name}=; expires=Thu, 01 Jan 1970 00:00:00 GMT; path=/`;
    }
  }
  try {
    window.localStorage.clear();
  } catch {
    // A test may have replaced Storage; restoreMocks puts it back.
  }
  if (unmockedRequests.length > 0) {
    throw new Error(`Unmocked API requests: ${unmockedRequests.join(', ')}`);
  }
});
