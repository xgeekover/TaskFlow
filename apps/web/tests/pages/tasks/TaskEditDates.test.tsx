import { screen, within } from '@testing-library/react';
import { userEvent } from '@testing-library/user-event';
import { beforeEach, describe, expect, it } from 'vitest';

import { changeLanguage } from '@/i18n/i18n';

import { installFakeApi, json } from '../../support/fake-api';
import { installNoCollaboration } from '../../support/fake-collaboration';
import { installNoDependencies } from '../../support/fake-dependencies';
import {
  customField,
  FIELD_IDS,
  meAsProjectMember,
  PERSONAL_WORKSPACE,
  project,
  task,
  teamWorkspace,
  transitionConfig,
  workflowStatuses,
} from '../../support/fixtures';
import { renderRoute } from '../../test-utils';

const LAUNCH = customField({
  id: FIELD_IDS.date,
  fieldKey: 'launch_date',
  name: '출시일',
  fieldType: 'DATE',
  settings: { multiline: null, decimalPlaces: null },
});

/** SCR-14 with one DATE custom field: the task's own dates and the field's date. */
async function openTask() {
  const api = installFakeApi({ workspaces: [PERSONAL_WORKSPACE, teamWorkspace()] });
  const shown = task();
  api.on('GET', '/tasks/:taskId', json(shown));
  installNoDependencies(api);
  installNoCollaboration(api);
  api.on('GET', '/projects/:projectId', json(project()));
  api.on('GET', '/projects/:projectId/members', json({ items: [meAsProjectMember()] }));
  api.on('GET', '/projects/:projectId/workflow-statuses', json({ items: workflowStatuses() }));
  api.on('GET', '/projects/:projectId/custom-fields', json({ items: [LAUNCH] }));
  api.on('GET', '/projects/:projectId/workflow-transitions', json(transitionConfig()));
  renderRoute(`/tasks/${shown.id}`);
  await screen.findByRole('heading', { level: 1, name: shown.title });
  return { api, user: userEvent.setup() };
}

describe('date inputs keep to what the server stores (D-063)', () => {
  beforeEach(async () => {
    await changeLanguage('ko');
  });

  it('limits the task dates and a DATE field to 1000-01-01 ~ 9999-12-31 and says so before sending', async () => {
    const { api, user } = await openTask();
    const info = screen.getByRole('region', { name: '기본 정보' });
    const start = await within(info).findByLabelText('시작일');
    const due = within(info).getByLabelText('마감일');
    const launch = await screen.findByLabelText('출시일');

    for (const input of [start, due, launch]) {
      expect(input).toHaveAttribute('min', '1000-01-01');
      expect(input).toHaveAttribute('max', '9999-12-31');
    }

    await user.type(due, '0999-12-31');
    await user.click(within(info).getByRole('button', { name: '저장' }));

    expect(due).toHaveAccessibleDescription('1000-01-01 ~ 9999-12-31 사이의 날짜를 입력하세요.');
    expect(api.callsTo('PATCH', '/tasks/:taskId')).toHaveLength(0);
  });
});
