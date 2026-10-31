import { type QueryClient } from '@tanstack/react-query';
import { render } from '@testing-library/react';
import { createMemoryRouter, type RouteObject } from 'react-router';
import { RouterProvider } from 'react-router/dom';
import { beforeAll } from 'vitest';

import { AppProviders } from '@/app/providers/AppProviders';
import { createQueryClient } from '@/app/providers/query-client';
import { routes as appRoutes } from '@/app/router/routes';

import { PAGE_PRELOAD_TIMEOUT_MS } from './support/timeouts';

/** The loaders of every lazily loaded route in the tree: a `lazy` function, or the functions of a `lazy` object. */
function lazyLoaders(routes: readonly RouteObject[]): (() => Promise<unknown>)[] {
  return routes.flatMap(({ lazy, children = [] }) => [
    ...(typeof lazy === 'function'
      ? [lazy]
      : Object.values(lazy ?? {}).filter((load): load is () => Promise<unknown> => typeof load === 'function')),
    ...lazyLoaders(children),
  ]);
}

/**
 * Pages are code-split (`lazy` routes). Left alone, the first render of a page in a test file also fetches and
 * evaluates that page's modules — inside the file's first `findBy*`, which under load took 5–8× as long as the same
 * wait in the file's later tests and was the wait that timed out (P3-FIX-W2). Loading every page once, before the
 * file's tests, keeps that one-off cost out of the timed waits. The router still resolves each `lazy` route itself
 * (now from the module cache), and a page that cannot be imported fails here, before any test.
 */
beforeAll(async () => {
  await Promise.all(lazyLoaders(appRoutes).map((load) => load()));
}, PAGE_PRELOAD_TIMEOUT_MS);

/** A location to start at: a path (may include `?query` and `#hash`) or an object with router `state`. */
export type TestLocation = string | { pathname: string; search?: string; hash?: string; state?: unknown };

/**
 * The app's QueryClient (including the global 401 handling) without query retries, so a failing request settles at
 * once instead of being retried on timers that outlive the test.
 */
export function createTestQueryClient(): QueryClient {
  const queryClient = createQueryClient();
  const defaults = queryClient.getDefaultOptions();
  queryClient.setDefaultOptions({ ...defaults, queries: { ...defaults.queries, retry: false } });
  return queryClient;
}

/** Renders the real providers and route tree (or a variant of it) at `location`. */
export function renderRoute(location: TestLocation, routes: RouteObject[] = appRoutes) {
  const queryClient = createTestQueryClient();
  const router = createMemoryRouter(routes, { initialEntries: [location] });
  const view = render(
    <AppProviders queryClient={queryClient} env="test">
      <RouterProvider router={router} />
    </AppProviders>,
  );
  return { router, queryClient, ...view };
}

/** The real root route (error element, hydrate fallback) with test-specific children. */
export function withRootRoute(children: RouteObject[]): RouteObject[] {
  const [root] = appRoutes;
  if (!root || root.index) {
    throw new Error('The app route tree must start with a non-index root route.');
  }
  return [{ ...root, children }];
}

/** Collapses the narrow no-break spaces some ICU versions put into formatted dates and times. */
export function normalizeSpaces(text: string | null | undefined): string {
  return (text ?? '').replace(/\s/g, ' ');
}
