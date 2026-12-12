import { act, screen, within } from '@testing-library/react';
import { beforeEach, describe, expect, it, vi } from 'vitest';

import {
  LAST_WORKSPACE_STORAGE_KEY,
  readRememberedWorkspaceId,
  rememberWorkspaceId,
  subscribeRememberedWorkspaceId,
} from '@/features/workspaces/current-workspace';
import { changeLanguage } from '@/i18n/i18n';

import { installFakeApi, json } from '../../support/fake-api';
import { installEmptyDashboard } from '../../support/fake-dashboard';
import { meAsMember, memberPage, PERSONAL_WORKSPACE, projectPage, teamWorkspace } from '../../support/fixtures';
import { renderRoute } from '../../test-utils';

const TEAM = teamWorkspace();

function setup() {
  const api = installFakeApi({ workspaces: [PERSONAL_WORKSPACE, TEAM] });
  installEmptyDashboard(api);
  api.on('GET', '/workspaces/:workspaceId', (_, { workspaceId }) =>
    json(workspaceId === TEAM.id ? TEAM : PERSONAL_WORKSPACE),
  );
  api.on('GET', '/workspaces/:workspaceId/members', json(memberPage([meAsMember()])));
  api.on('GET', '/workspaces/:workspaceId/teams', json({ items: [] }));
  api.on('GET', '/projects', json(projectPage([])));
  return api;
}

function navigation() {
  return screen.getByRole('navigation', { name: '주 메뉴' });
}

function projectsLink() {
  return within(navigation()).getByRole('link', { name: '프로젝트' });
}

function blockStorage() {
  const blocked = () => {
    throw new DOMException('Storage is disabled', 'SecurityError');
  };
  vi.spyOn(Storage.prototype, 'getItem').mockImplementation(blocked);
  vi.spyOn(Storage.prototype, 'setItem').mockImplementation(blocked);
}

/** Opens the dashboard (no workspace in the URL) with nothing remembered, once the navigation shows my workspaces. */
async function openDashboard() {
  setup();
  renderRoute('/');
  await screen.findByRole('heading', { level: 1, name: '대시보드' });
  const switcher = await within(navigation()).findByRole('combobox', { name: '현재 워크스페이스' });
  await within(navigation()).findByRole('link', { name: '프로젝트' });
  return switcher;
}

describe('the current workspace follows a workspace remembered in this tab (FR-011, D-136)', () => {
  beforeEach(async () => {
    await changeLanguage('ko');
  });

  it('shows a team workspace remembered after the first render without a remount', async () => {
    const switcher = await openDashboard();
    expect(switcher).toHaveValue('개인 워크스페이스');
    expect(projectsLink()).toHaveAttribute('href', `/workspaces/${PERSONAL_WORKSPACE.id}/projects`);

    // What a project view does in an effect when it opens a team project (ProjectViewLayout).
    act(() => rememberWorkspaceId(TEAM.id));

    // The same mounted switcher, not a new one: the navigation re-rendered with the remembered workspace.
    expect(within(navigation()).getByRole('combobox', { name: '현재 워크스페이스' })).toBe(switcher);
    expect(switcher).toHaveValue(TEAM.name);
    expect(projectsLink()).toHaveAttribute('href', `/workspaces/${TEAM.id}/projects`);
    expect(window.localStorage.getItem(LAST_WORKSPACE_STORAGE_KEY)).toBe(TEAM.id);
  });

  it('keeps the URL and membership rules: a remembered workspace that is not mine changes nothing', async () => {
    const switcher = await openDashboard();

    act(() => rememberWorkspaceId('0192f5d0-0000-7000-8000-0000000000ff'));

    expect(switcher).toHaveValue('개인 워크스페이스');
    expect(projectsLink()).toHaveAttribute('href', `/workspaces/${PERSONAL_WORKSPACE.id}/projects`);
  });

  it('still shows my personal workspace when the browser blocks storage', async () => {
    blockStorage();
    const switcher = await openDashboard();

    expect(() => act(() => rememberWorkspaceId(TEAM.id))).not.toThrow();

    expect(switcher).toHaveValue('개인 워크스페이스');
    expect(projectsLink()).toHaveAttribute('href', `/workspaces/${PERSONAL_WORKSPACE.id}/projects`);
  });
});

describe('rememberWorkspaceId notifications (D-136)', () => {
  it('notifies only when it stores another id, and only while subscribed', () => {
    const listener = vi.fn();
    const unsubscribe = subscribeRememberedWorkspaceId(listener);

    rememberWorkspaceId(TEAM.id);
    rememberWorkspaceId(TEAM.id);
    rememberWorkspaceId(TEAM.id);
    expect(listener).toHaveBeenCalledTimes(1);
    expect(readRememberedWorkspaceId()).toBe(TEAM.id);

    rememberWorkspaceId(PERSONAL_WORKSPACE.id);
    expect(listener).toHaveBeenCalledTimes(2);

    unsubscribe();
    rememberWorkspaceId(TEAM.id);
    expect(listener).toHaveBeenCalledTimes(2);
    expect(readRememberedWorkspaceId()).toBe(TEAM.id);
  });

  it('notifies nobody and reads nothing when the browser blocks storage', () => {
    blockStorage();
    const listener = vi.fn();
    const unsubscribe = subscribeRememberedWorkspaceId(listener);

    expect(() => rememberWorkspaceId(TEAM.id)).not.toThrow();

    expect(listener).not.toHaveBeenCalled();
    expect(readRememberedWorkspaceId()).toBeNull();
    unsubscribe();
  });

  it('does not notify when storage reads but refuses the write', () => {
    vi.spyOn(Storage.prototype, 'setItem').mockImplementation(() => {
      throw new DOMException('Quota exceeded', 'QuotaExceededError');
    });
    const listener = vi.fn();
    const unsubscribe = subscribeRememberedWorkspaceId(listener);

    rememberWorkspaceId(TEAM.id);

    expect(listener).not.toHaveBeenCalled();
    expect(readRememberedWorkspaceId()).toBeNull();
    unsubscribe();
  });
});
