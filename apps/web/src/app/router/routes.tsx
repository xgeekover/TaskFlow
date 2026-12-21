import type { RouteObject } from 'react-router';

import { AppLayout } from '@/app/layouts/AppLayout';
import { AuthLayout } from '@/app/layouts/AuthLayout';
import { RootLayout } from '@/app/layouts/RootLayout';
import { FullPageLoader } from '@/components/FullPageLoader';
import { GuestOnlyRoute, RequireSystemAdmin } from '@/features/auth/guards';
import { NotFoundPage } from '@/pages/errors/NotFoundPage';
import { RouteErrorPage } from '@/pages/errors/RouteErrorPage';

/**
 * All screens of the product (requirements §10) are registered here.
 * Pages are code-split with `lazy`; layouts and error screens load eagerly so
 * they still render when a page chunk cannot be fetched.
 * Everything under `AppLayout` requires a session (`RequireAuth`); sign-in and registration are for signed-out
 * visitors only (`GuestOnlyRoute`); the password reset screens work either way. The root stays mounted across every page
 * change and moves the focus to the new page's title (`RootLayout` — NFR-083).
 */
export const routes: RouteObject[] = [
  {
    id: 'root',
    path: '/',
    Component: RootLayout,
    // The last resort, for an error of RootLayout itself; every other error shows inside it (the child below).
    errorElement: <RouteErrorPage />,
    hydrateFallbackElement: <FullPageLoader />,
    children: [
      {
        // The route error boundary: a pathless child, so an error screen shows inside RootLayout and the focus rules
        // of a page change (NFR-083) apply to it — its title takes the focus, the next page change is no first load.
        errorElement: <RouteErrorPage />,
        children: [
          {
            Component: AuthLayout,
            children: [
              {
                Component: GuestOnlyRoute,
                children: [
                  {
                    path: 'login',
                    lazy: async () => ({ Component: (await import('@/pages/auth/LoginPage')).LoginPage }),
                  },
                  {
                    path: 'register',
                    lazy: async () => ({ Component: (await import('@/pages/auth/RegisterPage')).RegisterPage }),
                  },
                ],
              },
              {
                path: 'password-reset',
                lazy: async () => ({
                  Component: (await import('@/pages/auth/PasswordResetRequestPage')).PasswordResetRequestPage,
                }),
              },
              {
                // The mail link is `${TASKFLOW_APP_BASE_URL}/password-reset/confirm#token=…` (D-044; built by the API's
                // PasswordResetMailComposer — keep both paths equal).
                path: 'password-reset/confirm',
                lazy: async () => ({
                  Component: (await import('@/pages/auth/PasswordResetConfirmPage')).PasswordResetConfirmPage,
                }),
              },
            ],
          },
          {
            Component: AppLayout,
            children: [
              {
                index: true,
                lazy: async () => ({ Component: (await import('@/pages/dashboard/DashboardPage')).DashboardPage }),
              },
              {
                path: 'my-tasks',
                lazy: async () => ({ Component: (await import('@/pages/my-tasks/MyTasksPage')).MyTasksPage }),
              },
              {
                path: 'workspaces',
                lazy: async () => ({
                  Component: (await import('@/pages/workspaces/WorkspaceListPage')).WorkspaceListPage,
                }),
              },
              {
                path: 'workspaces/:workspaceId',
                lazy: async () => ({
                  Component: (await import('@/pages/workspaces/WorkspaceDetailPage')).WorkspaceDetailPage,
                }),
              },
              {
                // Projects are listed per workspace; the workspace is part of the path (FR-011, A-14).
                path: 'workspaces/:workspaceId/projects',
                lazy: async () => ({ Component: (await import('@/pages/projects/ProjectListPage')).ProjectListPage }),
              },
              {
                // Every workspace has one wiki (FR-349); its section is `/workspaces/:workspaceId/wiki/*` (W8). The
                // layout holds the page tree, so it stays mounted from screen to screen (FR-366).
                path: 'workspaces/:workspaceId/wiki',
                lazy: async () => ({ Component: (await import('@/pages/wiki/WikiLayout')).WikiLayout }),
                children: [
                  {
                    index: true,
                    lazy: async () => ({ Component: (await import('@/pages/wiki/WikiHomePage')).WikiHomePage }),
                  },
                  {
                    path: 'pages/:pageId',
                    lazy: async () => ({ Component: (await import('@/pages/wiki/WikiPageScreen')).WikiPageScreen }),
                  },
                  {
                    path: 'trash',
                    lazy: async () => ({ Component: (await import('@/pages/wiki/WikiTrashPage')).WikiTrashPage }),
                  },
                ],
              },
              {
                path: 'projects',
                lazy: async () => ({ Component: (await import('@/pages/projects/ProjectsRedirect')).ProjectsRedirect }),
              },
              {
                path: 'projects/:projectId',
                children: [
                  {
                    index: true,
                    lazy: async () => ({
                      Component: (await import('@/pages/projects/ProjectOverviewPage')).ProjectOverviewPage,
                    }),
                  },
                  {
                    path: 'list',
                    lazy: async () => ({
                      Component: (await import('@/pages/projects/ProjectTaskListPage')).ProjectTaskListPage,
                    }),
                  },
                  {
                    path: 'board',
                    lazy: async () => ({
                      Component: (await import('@/pages/projects/ProjectBoardPage')).ProjectBoardPage,
                    }),
                  },
                  {
                    path: 'timeline',
                    lazy: async () => ({
                      Component: (await import('@/pages/projects/ProjectTimelinePage')).ProjectTimelinePage,
                    }),
                  },
                  {
                    path: 'milestones',
                    lazy: async () => ({
                      Component: (await import('@/pages/projects/ProjectMilestonesPage')).ProjectMilestonesPage,
                    }),
                  },
                  {
                    path: 'settings/fields',
                    lazy: async () => ({
                      Component: (await import('@/pages/projects/ProjectFieldSettingsPage')).ProjectFieldSettingsPage,
                    }),
                  },
                  {
                    // A task address inside its project (AC-344) is the task screen.
                    path: 'tasks/:taskId',
                    lazy: async () => ({
                      Component: (await import('@/pages/tasks/ProjectTaskRedirect')).ProjectTaskRedirect,
                    }),
                  },
                ],
              },
              {
                path: 'tasks/:taskId',
                lazy: async () => ({ Component: (await import('@/pages/tasks/TaskDetailPage')).TaskDetailPage }),
              },
              {
                path: 'notifications',
                lazy: async () => ({
                  Component: (await import('@/pages/notifications/NotificationsPage')).NotificationsPage,
                }),
              },
              {
                path: 'settings',
                lazy: async () => ({ Component: (await import('@/pages/settings/SettingsPage')).SettingsPage }),
              },
              {
                // The system administration area (D-147): system administrators only; anyone else sees the in-shell
                // "not found or no access" panel, as the API answers 404 for `/api/v1/admin/**`.
                Component: RequireSystemAdmin,
                children: [
                  {
                    path: 'admin',
                    lazy: async () => ({ Component: (await import('@/pages/admin/AdminPage')).AdminPage }),
                  },
                ],
              },
            ],
          },
          { path: '*', Component: NotFoundPage },
        ],
      },
    ],
  },
];
