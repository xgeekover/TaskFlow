import { screen, waitFor, within } from '@testing-library/react';
import { userEvent } from '@testing-library/user-event';
import { beforeEach, describe, expect, it } from 'vitest';

import { dashboardKeys, myTaskListParams } from '@/features/dashboard/api';
import { projectKeys } from '@/features/projects/keys';
import { taskKeys, taskListParams } from '@/features/tasks/keys';
import { changeLanguage } from '@/i18n/i18n';

import { installFakeApi, json } from '../../support/fake-api';
import { USER } from '../../support/fixtures';
import { renderRoute } from '../../test-utils';

const PROJECT_ID = '0192f5d0-0000-7000-8000-0000000000d1';

/** Answers kept from an earlier visit of the dashboards and a task list (not on screen now). */
const KEPT = [
  dashboardKeys.overview(),
  dashboardKeys.myTasks(myTaskListParams({ dueSoon: true, size: 10 })),
  dashboardKeys.overdue({ assigneeIds: [], page: 0, size: 10 }),
  dashboardKeys.project(PROJECT_ID),
  dashboardKeys.projects(0),
  taskKeys.projectList(PROJECT_ID, taskListParams()),
  projectKeys.detail(PROJECT_ID),
];

async function openSettings() {
  const api = installFakeApi();
  api.on('PATCH', '/auth/me', (call) => json({ ...USER, ...(call.body as object), version: USER.version + 1 }));
  const view = renderRoute('/settings');
  await screen.findByRole('heading', { level: 1, name: '계정 및 언어 설정' });
  for (const key of KEPT) {
    view.queryClient.setQueryData(key, { kept: true });
  }
  return { api, ...view, user: userEvent.setup() };
}

describe('a new time zone moves "today" (D-007, D-081)', () => {
  beforeEach(async () => {
    await changeLanguage('ko');
  });

  it('asks the dashboards and every task view again — their today and overdue flags are judged in it', async () => {
    const { api, queryClient, user } = await openSettings();
    const profile = screen.getByRole('region', { name: '프로필' });

    const timeZone = within(profile).getByRole('combobox', { name: '시간대' });
    await user.clear(timeZone);
    await user.type(timeZone, 'New_York');
    await user.click(await screen.findByRole('option', { name: 'America/New_York' }));
    await user.click(within(profile).getByRole('button', { name: '저장' }));

    expect(await screen.findByText('계정 설정을 저장했습니다.')).toBeInTheDocument();
    expect(api.callsTo('PATCH', '/auth/me')[0]?.body).toEqual({ version: USER.version, timeZone: 'America/New_York' });
    await waitFor(() => {
      for (const key of KEPT) {
        expect(queryClient.getQueryState(key)?.isInvalidated, JSON.stringify(key)).toBe(true);
      }
    });
  });

  it('leaves them alone when only the display name changes', async () => {
    const { queryClient, user } = await openSettings();
    const profile = screen.getByRole('region', { name: '프로필' });

    await user.type(within(profile).getByRole('textbox', { name: '표시 이름' }), '!');
    await user.click(within(profile).getByRole('button', { name: '저장' }));

    expect(await screen.findByText('계정 설정을 저장했습니다.')).toBeInTheDocument();
    for (const key of KEPT) {
      expect(queryClient.getQueryState(key)?.isInvalidated, JSON.stringify(key)).toBe(false);
    }
  });
});
