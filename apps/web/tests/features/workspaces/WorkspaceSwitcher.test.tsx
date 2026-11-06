import { screen, waitFor, within } from '@testing-library/react';
import { userEvent } from '@testing-library/user-event';
import { beforeEach, describe, expect, it } from 'vitest';

import { LAST_WORKSPACE_STORAGE_KEY, switchWorkspacePath } from '@/features/workspaces/current-workspace';
import { changeLanguage } from '@/i18n/i18n';

import { installFakeApi, json } from '../../support/fake-api';
import { installEmptyDashboard } from '../../support/fake-dashboard';
import {
  meAsMember,
  memberPage,
  PERSONAL_WORKSPACE,
  projectPage,
  TEAM_WORKSPACE_ID,
  teamWorkspace,
} from '../../support/fixtures';
import { renderRoute } from '../../test-utils';

const TEAM = teamWorkspace();

function setup() {
  const api = installFakeApi({ workspaces: [PERSONAL_WORKSPACE, TEAM] });
  // The dashboard (`/`) asks for its summary and lists too (Phase 7) — nothing to show here.
  installEmptyDashboard(api);
  api.on('GET', '/workspaces/:workspaceId', (_, { workspaceId }) =>
    json(workspaceId === TEAM.id ? TEAM : PERSONAL_WORKSPACE),
  );
  api.on('GET', '/workspaces/:workspaceId/members', json(memberPage([meAsMember()])));
  // The workspace screen lists teams; the projects screen lists projects (Phase 3).
  api.on('GET', '/workspaces/:workspaceId/teams', json({ items: [] }));
  api.on('GET', '/projects', json(projectPage([])));
  return api;
}

function navigation() {
  return screen.getByRole('navigation', { name: '주 메뉴' });
}

describe('workspace switcher (FR-011, AC-013)', () => {
  beforeEach(async () => {
    await changeLanguage('ko');
  });

  it('switches with the keyboard only; the workspace is in the URL path and remembered', async () => {
    setup();
    const user = userEvent.setup();
    const { router } = renderRoute(`/workspaces/${PERSONAL_WORKSPACE.id}`);
    const switcher = await within(await screen.findByRole('navigation', { name: '주 메뉴' })).findByRole('combobox', {
      name: '현재 워크스페이스',
    });
    expect(switcher).toHaveValue('개인 워크스페이스');

    switcher.focus();
    await user.keyboard('{ArrowDown}');
    const listbox = await screen.findByRole('listbox');
    // Groups are labelled in text ("개인" / "팀"), not told apart by colour.
    expect(listbox).toHaveTextContent('개인');
    expect(listbox).toHaveTextContent('팀');
    await user.keyboard('{ArrowDown}{Enter}');

    await waitFor(() => expect(router.state.location.pathname).toBe(`/workspaces/${TEAM.id}`));
    expect(await screen.findByRole('heading', { level: 1, name: TEAM.name })).toBeInTheDocument();
    expect(window.localStorage.getItem(LAST_WORKSPACE_STORAGE_KEY)).toBe(TEAM.id);
    await waitFor(() => expect(switcher).toHaveValue(TEAM.name));
  });

  it('points the Projects link at the remembered workspace when I still belong to it', async () => {
    setup();
    window.localStorage.setItem(LAST_WORKSPACE_STORAGE_KEY, TEAM.id);
    renderRoute('/');
    await screen.findByRole('heading', { level: 1, name: '대시보드' });

    await waitFor(() =>
      expect(within(navigation()).getByRole('link', { name: '프로젝트' })).toHaveAttribute(
        'href',
        `/workspaces/${TEAM.id}/projects`,
      ),
    );
  });

  it('falls back to the personal workspace when the remembered one is not mine anymore', async () => {
    setup();
    window.localStorage.setItem(LAST_WORKSPACE_STORAGE_KEY, '0192f5d0-0000-7000-8000-0000000000ff');
    renderRoute('/');
    await screen.findByRole('heading', { level: 1, name: '대시보드' });

    await waitFor(() =>
      expect(within(navigation()).getByRole('link', { name: '프로젝트' })).toHaveAttribute(
        'href',
        `/workspaces/${PERSONAL_WORKSPACE.id}/projects`,
      ),
    );
  });

  it('keeps the section when switching inside a workspace', () => {
    expect(switchWorkspacePath(`/workspaces/A/projects`, 'A', 'B')).toBe('/workspaces/B/projects');
    expect(switchWorkspacePath('/workspaces/A', 'A', 'B')).toBe('/workspaces/B');
    expect(switchWorkspacePath('/settings', null, 'B')).toBe('/workspaces/B');
    expect(switchWorkspacePath('/workspaces/AB', 'A', 'B')).toBe('/workspaces/B');
  });

  it('lists the workspaces even when the current page is another one', async () => {
    setup();
    renderRoute(`/workspaces/${TEAM_WORKSPACE_ID}/projects`);
    await screen.findByRole('heading', { level: 1, name: '프로젝트' });

    expect(await within(navigation()).findByRole('combobox', { name: '현재 워크스페이스' })).toHaveValue(TEAM.name);
    expect(within(navigation()).getByRole('link', { name: '프로젝트' })).toHaveAttribute('aria-current', 'page');
  });
});
