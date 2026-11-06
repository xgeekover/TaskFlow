import { screen, waitFor, within } from '@testing-library/react';
import { userEvent } from '@testing-library/user-event';
import { beforeEach, describe, expect, it } from 'vitest';

import { changeLanguage } from '@/i18n/i18n';

import { installFakeApi, json } from '../../support/fake-api';
import { installProjectDashboard, projectDashboard } from '../../support/fake-dashboard';
import { installTimeline } from '../../support/fake-timeline';
import { PERSONAL_WORKSPACE, project, PROJECT_ID, taskPage, teamWorkspace, USER } from '../../support/fixtures';
import { renderRoute } from '../../test-utils';

const BASE = `/projects/${PROJECT_ID}`;

const VIEWS_KO = [
  ['업무 리스트', `${BASE}/list`],
  ['칸반 보드', `${BASE}/board`],
  ['타임라인', `${BASE}/timeline`],
  ['마일스톤', `${BASE}/milestones`],
  ['사용자 정의 필드', `${BASE}/settings/fields`],
] as const;

function viewNavigation(name = '프로젝트 보기'): HTMLElement {
  return screen.getByRole('navigation', { name });
}

function setup(user = USER) {
  const api = installFakeApi({ user, workspaces: [PERSONAL_WORKSPACE, teamWorkspace()] });
  api.on('GET', '/projects/:projectId', json(project()));
  api.on('GET', '/projects/:projectId/tasks', json(taskPage([])));
  // The views open with their own data: the timeline (and its filters' members) and the milestones.
  api.on('GET', '/projects/:projectId/members', json({ items: [] }));
  api.on('GET', '/projects/:projectId/milestones', json({ items: [] }));
  installTimeline(api);
  // The project screen's overview shows the project dashboard (Phase 7).
  installProjectDashboard(api, projectDashboard(project()));
  return api;
}

describe('project view navigation (SCR-08 hub)', () => {
  beforeEach(async () => {
    await changeLanguage('ko');
  });

  it('links every view of the project in order and marks the one on screen as the current page', async () => {
    setup();
    renderRoute(`${BASE}/timeline`);
    await screen.findByRole('heading', { level: 1, name: '타임라인(간트 차트)' });

    const links = within(viewNavigation()).getAllByRole('link');
    expect(links.map((link) => [link.textContent, link.getAttribute('href')])).toEqual(VIEWS_KO);
    const current = links.filter((link) => link.getAttribute('aria-current') === 'page');
    expect(current.map((link) => link.textContent)).toEqual(['타임라인']);
  });

  it('marks no view on the project screen, the hub of the views', async () => {
    setup();
    renderRoute(BASE);
    await screen.findByRole('heading', { level: 1, name: project().name });

    const links = within(viewNavigation()).getAllByRole('link');
    expect(links.map((link) => link.textContent)).toEqual(VIEWS_KO.map(([name]) => name));
    expect(links.some((link) => link.hasAttribute('aria-current'))).toBe(false);
  });

  it('moves to another view with the keyboard', async () => {
    setup();
    const user = userEvent.setup();
    const { router } = renderRoute(`${BASE}/timeline`);
    await screen.findByRole('heading', { level: 1, name: '타임라인(간트 차트)' });

    within(viewNavigation()).getByRole('link', { name: '마일스톤' }).focus();
    await user.keyboard('{Enter}');

    expect(await screen.findByRole('heading', { level: 1, name: '마일스톤' })).toBeInTheDocument();
    expect(router.state.location.pathname).toBe(`${BASE}/milestones`);
    await waitFor(() =>
      expect(within(viewNavigation()).getByRole('link', { name: '마일스톤' })).toHaveAttribute('aria-current', 'page'),
    );
  });

  it('names the views in English', async () => {
    await changeLanguage('en');
    setup({ ...USER, locale: 'en' });
    renderRoute(`${BASE}/milestones`);
    await screen.findByRole('heading', { level: 1, name: 'Milestones' });

    const links = within(viewNavigation('Project views')).getAllByRole('link');
    expect(links.map((link) => link.textContent)).toEqual([
      'Task list',
      'Kanban board',
      'Timeline',
      'Milestones',
      'Custom fields',
    ]);
  });
});
