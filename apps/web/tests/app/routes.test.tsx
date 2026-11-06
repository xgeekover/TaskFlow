import { screen, waitFor } from '@testing-library/react';
import { beforeEach, describe, expect, it, vi } from 'vitest';

import { changeLanguage } from '@/i18n/i18n';
import koErrors from '@/i18n/ko/errors.json';
import koPages from '@/i18n/ko/pages.json';

import { type FakeApi, installFakeApi, json } from '../support/fake-api';
import { installNoCollaboration } from '../support/fake-collaboration';
import { installEmptyDashboard, installProjectDashboard, projectDashboard } from '../support/fake-dashboard';
import { installNoDependencies } from '../support/fake-dependencies';
import { installNotifications } from '../support/fake-notifications';
import { installTasks } from '../support/fake-tasks';
import { installTimeline } from '../support/fake-timeline';
import {
  meAsMember,
  meAsProjectMember,
  memberPage,
  PERSONAL_WORKSPACE,
  personalProject,
  project,
  projectPage,
  task,
  taskPage,
  teamWorkspace,
  transitionConfig,
  USER,
  workflowStatuses,
} from '../support/fixtures';
import { renderRoute, withRootRoute } from '../test-utils';

const PROJECT = '/projects/0192f5d0-0000-7000-8000-000000000002';
const TEAM = teamWorkspace();

/** What the project's list and board ask for: the project, its statuses, members and fields, tasks and board. */
function installProjectViews(api: FakeApi): FakeApi {
  api.on('GET', '/projects/:projectId', json(project()));
  api.on('GET', '/projects/:projectId/workflow-statuses', json({ items: workflowStatuses() }));
  api.on('GET', '/projects/:projectId/members', json({ items: [meAsProjectMember()] }));
  api.on('GET', '/projects/:projectId/custom-fields', json({ items: [] }));
  installTasks(api);
  installTimeline(api);
  api.on('GET', '/projects/:projectId/milestones', json({ items: [] }));
  return api;
}

describe('routing', () => {
  beforeEach(async () => {
    await changeLanguage('ko');
  });

  it('shows the sign-in screen at /login when signed out', async () => {
    installFakeApi({ user: null });
    renderRoute('/login');

    expect(await screen.findByRole('heading', { level: 1, name: '로그인' })).toBeInTheDocument();
    expect(screen.getByRole('textbox', { name: '이메일' })).toBeInTheDocument();
    expect(screen.getByRole('combobox', { name: '언어' })).toBeInTheDocument();
    expect(document.title).toBe('로그인 · TaskFlow');
  });

  it('shows the 404 screen for an unknown path', async () => {
    renderRoute('/no/such/page');

    expect(
      await screen.findByRole('heading', { level: 1, name: koErrors.notFound.title }),
    ).toBeInTheDocument();
    expect(screen.getByRole('link', { name: koErrors.notFound.goHome })).toHaveAttribute('href', '/');
  });

  // Requirements §10: every screen has a registered route. Signed-out screens first.
  it.each([
    ['/login', koPages.login.title],
    ['/register', koPages.register.title],
    ['/password-reset', koPages.passwordReset.title],
    ['/password-reset/confirm', koPages.passwordResetConfirm.title],
  ])('registers %s for signed-out visitors', async (path, title) => {
    installFakeApi({ user: null });
    renderRoute(path);

    expect(await screen.findByRole('heading', { level: 1, name: title })).toBeInTheDocument();
    expect(document.title).toBe(`${title} · TaskFlow`);
  });

  // Built in Phase 7: the integrated dashboard (SCR-04) and my tasks (SCR-05) — no placeholder is left.
  it.each([
    ['/', koPages.dashboard.title],
    ['/my-tasks', koPages.myTasks.title],
  ])('registers %s for signed-in users', async (path, title) => {
    installEmptyDashboard(installFakeApi({ workspaces: [PERSONAL_WORKSPACE, TEAM] }));
    renderRoute(path);

    expect(await screen.findByRole('heading', { level: 1, name: title })).toBeInTheDocument();
    expect(screen.queryByText(/준비 중/)).not.toBeInTheDocument();
    expect(document.title).toBe(`${title} · TaskFlow`);
  });

  it.each([
    ['/workspaces', koPages.workspaces.title],
    ['/settings', koPages.settings.title],
  ])('registers %s (built in Phase 2)', async (path, title) => {
    installFakeApi();
    renderRoute(path);

    expect(await screen.findByRole('heading', { level: 1, name: title })).toBeInTheDocument();
    expect(screen.queryByText(/준비 중/)).not.toBeInTheDocument();
  });

  it('registers /workspaces/:workspaceId', async () => {
    const api = installFakeApi({ workspaces: [PERSONAL_WORKSPACE, TEAM] });
    api.on('GET', '/workspaces/:workspaceId', json(TEAM));
    api.on('GET', '/workspaces/:workspaceId/members', json(memberPage([meAsMember()])));
    api.on('GET', '/workspaces/:workspaceId/teams', json({ items: [] }));
    renderRoute(`/workspaces/${TEAM.id}`);

    expect(await screen.findByRole('heading', { level: 1, name: TEAM.name })).toBeInTheDocument();
  });

  // Built in Phase 3: the project list, the project screen and the task screen.
  it('registers /workspaces/:workspaceId/projects', async () => {
    const api = installFakeApi({ workspaces: [PERSONAL_WORKSPACE, TEAM] });
    api.on('GET', '/workspaces/:workspaceId', json(TEAM));
    api.on('GET', '/projects', json(projectPage([])));
    renderRoute(`/workspaces/${TEAM.id}/projects`);

    expect(await screen.findByRole('heading', { level: 1, name: koPages.projects.title })).toBeInTheDocument();
    expect(screen.queryByText(/준비 중/)).not.toBeInTheDocument();
    expect(document.title).toBe(`${koPages.projects.title} · TaskFlow`);
  });

  it('registers /projects/:projectId', async () => {
    const api = installFakeApi({ workspaces: [PERSONAL_WORKSPACE, TEAM] });
    api.on('GET', '/projects/:projectId', json(project()));
    api.on('GET', '/projects/:projectId/tasks', json(taskPage([])));
    installProjectDashboard(api, projectDashboard(project()));
    renderRoute(PROJECT);

    expect(await screen.findByRole('heading', { level: 1, name: project().name })).toBeInTheDocument();
    expect(screen.queryByText(/준비 중/)).not.toBeInTheDocument();
    expect(document.title).toBe(`${project().name} · TaskFlow`);
  });

  // Built in Phase 4: the custom field settings of a project (SCR-13).
  it('registers /projects/:projectId/settings/fields', async () => {
    const api = installFakeApi({ workspaces: [PERSONAL_WORKSPACE, TEAM] });
    api.on('GET', '/projects/:projectId', json(project()));
    api.on('GET', '/projects/:projectId/custom-fields', json({ items: [] }));
    renderRoute(`${PROJECT}/settings/fields`);

    expect(
      await screen.findByRole('heading', { level: 1, name: koPages.projectFieldSettings.title }),
    ).toBeInTheDocument();
    expect(screen.queryByText(/준비 중/)).not.toBeInTheDocument();
    expect(document.title).toBe(`${koPages.projectFieldSettings.title} · TaskFlow`);
  });

  // Built in Phase 5: the task list (SCR-09), the board (SCR-10), the timeline (SCR-11) and the milestones (SCR-12).
  it.each([
    [`${PROJECT}/list`, koPages.projectTaskList.title],
    [`${PROJECT}/board`, koPages.projectBoard.title],
    [`${PROJECT}/timeline`, koPages.projectTimeline.title],
    [`${PROJECT}/milestones`, koPages.projectMilestones.title],
  ])('registers %s', async (path, title) => {
    installProjectViews(installFakeApi({ workspaces: [PERSONAL_WORKSPACE, TEAM] }));
    renderRoute(path);

    expect(await screen.findByRole('heading', { level: 1, name: title })).toBeInTheDocument();
    expect(screen.queryByText(/준비 중/)).not.toBeInTheDocument();
    expect(document.title).toBe(`${title} · TaskFlow`);
  });

  it('registers /tasks/:taskId', async () => {
    const api = installFakeApi({ workspaces: [PERSONAL_WORKSPACE, TEAM] });
    api.on('GET', '/tasks/:taskId', json(task()));
    installNoDependencies(api);
    installNoCollaboration(api);
    api.on('GET', '/projects/:projectId', json(project()));
    api.on('GET', '/projects/:projectId/members', json({ items: [meAsProjectMember()] }));
    api.on('GET', '/projects/:projectId/workflow-statuses', json({ items: workflowStatuses() }));
    api.on('GET', '/projects/:projectId/custom-fields', json({ items: [] }));
    api.on('GET', '/projects/:projectId/workflow-transitions', json(transitionConfig()));
    renderRoute('/tasks/0192f5d0-0000-7000-8000-000000000003');

    expect(await screen.findByRole('heading', { level: 1, name: task().title })).toBeInTheDocument();
    expect(document.title).toBe(`${task().title} · TaskFlow`);
  });

  // Built in Phase 6: the notifications (SCR-16).
  it('registers /notifications', async () => {
    const api = installFakeApi({ workspaces: [PERSONAL_WORKSPACE, TEAM] });
    installNotifications(api);
    renderRoute('/notifications');

    expect(await screen.findByRole('heading', { level: 1, name: koPages.notifications.title })).toBeInTheDocument();
    expect(await screen.findByText('새 알림이 없습니다')).toBeInTheDocument();
    expect(screen.queryByText(/준비 중/)).not.toBeInTheDocument();
    expect(document.title).toBe(`${koPages.notifications.title} · TaskFlow`);
  });

  it('sends /projects to the project list of the current workspace (FR-011)', async () => {
    const api = installFakeApi();
    api.on('GET', '/workspaces/:workspaceId', json(PERSONAL_WORKSPACE));
    api.on('GET', '/projects', json(projectPage([personalProject()])));
    const { router } = renderRoute('/projects');

    expect(await screen.findByRole('heading', { level: 1, name: koPages.projects.title })).toBeInTheDocument();
    expect(router.state.location.pathname).toBe(`/workspaces/${USER.personalWorkspaceId}/projects`);
  });

  it('marks the current section in the main navigation without relying on colour', async () => {
    installProjectViews(installFakeApi());
    renderRoute(`${PROJECT}/board`);
    await screen.findByRole('heading', { level: 1, name: koPages.projectBoard.title });

    const navigation = screen.getByRole('navigation', { name: '주 메뉴' });
    await waitFor(() => expect(navigation.querySelectorAll('[aria-current="page"]')).toHaveLength(1));
    expect(navigation.querySelector('[aria-current="page"]')).toHaveTextContent('프로젝트');
  });

  it('shows a human-readable error screen instead of the router default', async () => {
    const consoleError = vi.spyOn(console, 'error').mockImplementation(() => {});
    const routes = withRootRoute([
      {
        path: 'boom',
        Component: () => {
          throw new Error('render failure for test');
        },
      },
    ]);

    renderRoute('/boom', routes);

    expect(
      await screen.findByRole('heading', { level: 1, name: koErrors.unexpected.title }),
    ).toBeInTheDocument();
    expect(screen.getByRole('button', { name: koErrors.unexpected.reload })).toBeInTheDocument();
    expect(screen.queryByText(/Unexpected Application Error/i)).not.toBeInTheDocument();
    expect(screen.queryByText('render failure for test')).not.toBeInTheDocument();
    expect(consoleError).toHaveBeenCalled();
  });

  it('explains a failed page download (stale deployment) on the error screen', async () => {
    vi.spyOn(console, 'error').mockImplementation(() => {});
    const routes = withRootRoute([
      {
        path: 'stale',
        lazy: () =>
          Promise.reject(new TypeError('Failed to fetch dynamically imported module: /assets/Stale-1a2b3c.js')),
      },
    ]);

    renderRoute('/stale', routes);

    expect(
      await screen.findByRole('heading', { level: 1, name: koErrors.chunkLoad.title }),
    ).toBeInTheDocument();
  });
});
