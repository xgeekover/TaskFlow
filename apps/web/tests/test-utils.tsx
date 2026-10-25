import { render } from '@testing-library/react';
import { createMemoryRouter, type RouteObject } from 'react-router';
import { RouterProvider } from 'react-router/dom';

import { AppProviders } from '@/app/providers/AppProviders';
import { createQueryClient } from '@/app/providers/query-client';
import { routes as appRoutes } from '@/app/router/routes';

/** Renders the real providers and route tree (or a variant of it) at `path`. */
export function renderRoute(path: string, routes: RouteObject[] = appRoutes) {
  const router = createMemoryRouter(routes, { initialEntries: [path] });
  const view = render(
    <AppProviders queryClient={createQueryClient()} env="test">
      <RouterProvider router={router} />
    </AppProviders>,
  );
  return { router, ...view };
}

/** The real root route (error element, hydrate fallback) with test-specific children. */
export function withRootRoute(children: RouteObject[]): RouteObject[] {
  const [root] = appRoutes;
  if (!root || root.index) {
    throw new Error('The app route tree must start with a non-index root route.');
  }
  return [{ ...root, children }];
}
