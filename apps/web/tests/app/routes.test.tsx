import { screen } from '@testing-library/react';
import { beforeEach, describe, expect, it, vi } from 'vitest';

import { changeLanguage } from '@/i18n/i18n';
import koErrors from '@/i18n/ko/errors.json';
import koPages from '@/i18n/ko/pages.json';

import { renderRoute, withRootRoute } from '../test-utils';

describe('routing', () => {
  beforeEach(async () => {
    await changeLanguage('ko');
  });

  it('shows the login placeholder at /login', async () => {
    renderRoute('/login');

    expect(await screen.findByRole('heading', { level: 1, name: '로그인' })).toBeInTheDocument();
    expect(screen.getByText('준비 중 (Phase 2)')).toBeInTheDocument();
    expect(screen.getByRole('combobox', { name: '언어' })).toBeInTheDocument();
  });

  it('shows the 404 screen for an unknown path', async () => {
    renderRoute('/no/such/page');

    expect(
      await screen.findByRole('heading', { level: 1, name: koErrors.notFound.title }),
    ).toBeInTheDocument();
    expect(screen.getByRole('link', { name: koErrors.notFound.goHome })).toHaveAttribute('href', '/');
  });

  // Requirements §10: every screen has a registered route (placeholder until its phase).
  it.each([
    ['/login', koPages.login.title, 2],
    ['/register', koPages.register.title, 2],
    ['/password-reset', koPages.passwordReset.title, 2],
    ['/password-reset/confirm', koPages.passwordResetConfirm.title, 2],
    ['/', koPages.dashboard.title, 7],
    ['/my-tasks', koPages.myTasks.title, 7],
    ['/workspaces', koPages.workspaces.title, 2],
    ['/workspaces/0192f5d0-0000-7000-8000-000000000001', koPages.workspaceDetail.title, 2],
    ['/projects', koPages.projects.title, 3],
    ['/projects/0192f5d0-0000-7000-8000-000000000002', koPages.projectOverview.title, 3],
    ['/projects/0192f5d0-0000-7000-8000-000000000002/list', koPages.projectTaskList.title, 5],
    ['/projects/0192f5d0-0000-7000-8000-000000000002/board', koPages.projectBoard.title, 5],
    ['/projects/0192f5d0-0000-7000-8000-000000000002/timeline', koPages.projectTimeline.title, 5],
    ['/projects/0192f5d0-0000-7000-8000-000000000002/milestones', koPages.projectMilestones.title, 5],
    ['/projects/0192f5d0-0000-7000-8000-000000000002/settings/fields', koPages.projectFieldSettings.title, 4],
    ['/tasks/0192f5d0-0000-7000-8000-000000000003', koPages.taskDetail.title, 3],
    ['/notifications', koPages.notifications.title, 6],
    ['/settings', koPages.settings.title, 2],
  ])('registers %s', async (path, title, phase) => {
    renderRoute(path);

    expect(await screen.findByRole('heading', { level: 1, name: title })).toBeInTheDocument();
    expect(screen.getByText(`준비 중 (Phase ${phase})`)).toBeInTheDocument();
    expect(document.title).toBe(`${title} · TaskFlow`);
  });

  it('marks the current section in the main navigation without relying on colour', async () => {
    renderRoute('/projects/0192f5d0-0000-7000-8000-000000000002/board');
    await screen.findByRole('heading', { level: 1, name: koPages.projectBoard.title });

    const navigation = screen.getByRole('navigation', { name: '주 메뉴' });
    const current = navigation.querySelector('[aria-current="page"]');
    expect(current).toHaveTextContent('프로젝트');
    expect(navigation.querySelectorAll('[aria-current="page"]')).toHaveLength(1);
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
