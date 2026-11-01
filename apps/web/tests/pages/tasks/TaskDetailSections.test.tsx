import { screen, waitFor, within } from '@testing-library/react';
import { userEvent } from '@testing-library/user-event';
import { beforeEach, describe, expect, it } from 'vitest';

import type { components } from '@/api/generated/schema';
import { changeLanguage } from '@/i18n/i18n';

import { installFakeApi, json, problem } from '../../support/fake-api';
import { installNoCollaboration } from '../../support/fake-collaboration';
import { installDependencies } from '../../support/fake-dependencies';
import { installMilestones, MILESTONE_IDS, milestone } from '../../support/fake-milestones';
import { installTasks } from '../../support/fake-tasks';
import {
  meAsProjectMember,
  PERSONAL_WORKSPACE,
  project,
  PROJECT_ID,
  projectMember,
  STATUS_IDS,
  statusRef,
  taskListItem,
  teamWorkspace,
  transitionConfig,
  workflowStatuses,
} from '../../support/fixtures';
import { renderRoute } from '../../test-utils';

type ProjectRole = components['schemas']['ProjectRole'];
type TaskListItem = components['schemas']['TaskListItem'];
type Milestone = components['schemas']['Milestone'];

const M1 = MILESTONE_IDS.m1;
const M2 = MILESTONE_IDS.m2;

function taskId(n: number): string {
  return `0192f5d0-0000-7000-8000-${String(850 + n).padStart(12, '0')}`;
}

/** A, B, C in a chain of dates; D archived (a counterpart that stays listed); E free. */
function seedTasks(): TaskListItem[] {
  return [
    taskListItem({ id: taskId(1), title: 'A', startDate: '2026-11-02', dueDate: '2026-11-06', createdAt: '2026-10-20T00:00:01Z' }),
    taskListItem({
      id: taskId(2),
      title: 'B',
      startDate: '2026-11-04',
      dueDate: '2026-11-10',
      statusId: STATUS_IDS.doing,
      status: statusRef('doing'),
      createdAt: '2026-10-20T00:00:02Z',
    }),
    taskListItem({ id: taskId(3), title: 'C', startDate: '2026-11-12', dueDate: '2026-11-14', createdAt: '2026-10-20T00:00:03Z' }),
    taskListItem({
      id: taskId(4),
      title: 'D',
      archived: true,
      archivedAt: '2026-10-30T00:00:00Z',
      createdAt: '2026-10-20T00:00:04Z',
    }),
    taskListItem({ id: taskId(5), title: 'E', createdAt: '2026-10-20T00:00:05Z' }),
  ];
}

interface Setup {
  title?: string;
  role?: ProjectRole;
  tasks?: TaskListItem[];
  between?: [string, string][];
  milestones?: Milestone[];
  limit?: number;
}

async function openTask({ title = 'B', role = 'MANAGER', tasks, between = [], milestones = [], limit }: Setup = {}) {
  const api = installFakeApi({ workspaces: [PERSONAL_WORKSPACE, teamWorkspace()] });
  api.on('GET', '/projects/:projectId', json(project({ myRole: role })));
  api.on('GET', '/projects/:projectId/members', json({ items: [meAsProjectMember(), projectMember()] }));
  api.on('GET', '/projects/:projectId/workflow-statuses', json({ items: workflowStatuses() }));
  api.on('GET', '/projects/:projectId/custom-fields', json({ items: [] }));
  api.on('GET', '/projects/:projectId/workflow-transitions', json(transitionConfig()));
  const fakeTasks = installTasks(api, { tasks: tasks ?? seedTasks() });
  // Answers GET /tasks/:taskId from the same tasks, so a link shows on the task once it is read again.
  const fakeMilestones = installMilestones(api, { tasks: fakeTasks, milestones, role });
  const dependencies = installDependencies(api, { tasks: fakeTasks, between, role, limit });
  installNoCollaboration(api);
  const shown = fakeTasks.byTitle(title);
  const view = renderRoute(`/tasks/${shown.id}`);
  await screen.findByRole('heading', { level: 1, name: shown.title });
  return { api, tasks: fakeTasks, milestones: fakeMilestones, dependencies, ...view, user: userEvent.setup() };
}

function dependencySection() {
  return screen.getByRole('region', { name: '의존 관계' });
}

function milestoneSection() {
  return screen.getByRole('region', { name: '마일스톤' });
}

async function choosePredecessor(user: ReturnType<typeof userEvent.setup>, title: string) {
  const picker = await within(dependencySection()).findByRole('combobox', { name: '선행 업무' });
  await user.click(picker);
  await user.type(picker, title);
  await user.click(await screen.findByRole('option', { name: title }));
}

describe('task dependencies (SCR-14, FR-105, FR-106)', () => {
  beforeEach(async () => {
    await changeLanguage('ko');
  });

  it('lists predecessors and successors with status, "archived" and schedule conflicts in text', async () => {
    await openTask({ between: [['A', 'B'], ['B', 'C'], ['D', 'B']] });
    const section = dependencySection();

    expect(await within(section).findByRole('link', { name: 'A' })).toHaveAttribute('href', `/tasks/${taskId(1)}`);
    expect(section).toHaveTextContent('선행 업무 — 이 업무가 기다리는 업무');
    expect(section).toHaveTextContent('의존 관계 3개(선행·후행 합계, 최대 100개)');
    // B starts on 11-04, before A is due on 11-06: a conflict, said in words next to A.
    const itemA = within(section).getByRole('link', { name: 'A' }).closest('li') as HTMLElement;
    expect(itemA).toHaveTextContent('상태 분류: 시작 전');
    expect(itemA).toHaveTextContent('일정 충돌: 이 업무가 선행 업무의 마감일보다 먼저 시작합니다.');
    const itemD = within(section).getByRole('link', { name: 'D' }).closest('li') as HTMLElement;
    expect(itemD).toHaveTextContent('보관됨');
    const itemC = within(section).getByRole('link', { name: 'C' }).closest('li') as HTMLElement;
    expect(itemC).not.toHaveTextContent('일정 충돌');
    expect(section).toHaveTextContent('후행 업무 — 이 업무를 기다리는 업무');
  });

  it('adds a predecessor chosen from the project\'s tasks (the task itself and its predecessors are not offered)', async () => {
    const { api, dependencies, user } = await openTask({ title: 'C', between: [['B', 'C']] });
    await within(dependencySection()).findByRole('link', { name: 'B' });
    expect(api.callsTo('GET', '/projects/:projectId/tasks')).toHaveLength(0);

    const picker = within(dependencySection()).getByRole('combobox', { name: '선행 업무' });
    await user.click(picker);
    // Newest first; C itself and its predecessor B are not offered, nor the archived D.
    const listbox = await screen.findByRole('listbox');
    await waitFor(() =>
      expect(within(listbox).getAllByRole('option').map((option) => option.textContent)).toEqual(['E', 'A']),
    );
    await user.click(screen.getByRole('option', { name: 'A' }));
    await user.click(within(dependencySection()).getByRole('button', { name: '추가' }));

    expect(await screen.findByText("선행 업무를 추가했습니다: 'A'")).toBeInTheDocument();
    expect(api.callsTo('POST', '/tasks/:taskId/dependencies')[0]?.body).toEqual({ predecessorTaskId: taskId(1) });
    expect(dependencies.pairs()).toEqual(['B → C', 'A → C']);
    expect(await within(dependencySection()).findByRole('link', { name: 'A' })).toBeInTheDocument();
  });

  it('refuses a cycle with its message and keeps the existing dependencies (E2E-09: A→B, B→C, then C→A)', async () => {
    const { dependencies, user } = await openTask({ title: 'A', between: [['A', 'B'], ['B', 'C']] });
    await within(dependencySection()).findByRole('link', { name: 'B' });

    await choosePredecessor(user, 'C');
    await user.click(within(dependencySection()).getByRole('button', { name: '추가' }));

    const picker = within(dependencySection()).getByRole('combobox', { name: '선행 업무' });
    await waitFor(() => expect(picker).toHaveAccessibleDescription(expect.stringContaining('순환하는 의존 관계는 만들 수 없습니다.')));
    expect(dependencies.pairs()).toEqual(['A → B', 'B → C']);
  });

  it.each([
    [problem(409, 'DEPENDENCY_ALREADY_EXISTS'), '같은 의존 관계가 이미 있습니다.'],
    [problem(409, 'TASK_ARCHIVED'), '보관된 업무와는 의존 관계를 만들거나 지울 수 없습니다.'],
    [problem(422, 'TASK_NOT_IN_PROJECT'), '같은 프로젝트의 업무가 아닙니다.'],
  ])('says why the server refused a new dependency under the picker (%#)', async (response, message) => {
    const { api, user } = await openTask({ title: 'C' });
    api.on('POST', '/tasks/:taskId/dependencies', response);

    await choosePredecessor(user, 'A');
    await user.click(within(dependencySection()).getByRole('button', { name: '추가' }));

    const picker = within(dependencySection()).getByRole('combobox', { name: '선행 업무' });
    await waitFor(() => expect(picker).toHaveAccessibleDescription(expect.stringContaining(message)));
  });

  it('explains the limit of 100 dependencies (422 LIMIT_EXCEEDED, D-049)', async () => {
    const { user } = await openTask({ title: 'C', between: [['A', 'E']], limit: 1 });

    await choosePredecessor(user, 'A');
    await user.click(within(dependencySection()).getByRole('button', { name: '추가' }));

    const picker = within(dependencySection()).getByRole('combobox', { name: '선행 업무' });
    await waitFor(() =>
      expect(picker).toHaveAccessibleDescription(
        expect.stringContaining('이 업무나 고른 업무의 의존 관계가 이미 100개(선행·후행 합계, 보관된 업무 포함)입니다.'),
      ),
    );
  });

  it('removes a dependency through either end and moves the focus on (FR-105)', async () => {
    const { api, dependencies, user } = await openTask({ between: [['A', 'B'], ['B', 'C']] });
    const section = dependencySection();
    await within(section).findByRole('link', { name: 'A' });

    await user.click(within(section).getByRole('button', { name: "의존 관계 삭제: 'A'" }));

    expect(await screen.findByText("의존 관계를 삭제했습니다: 'A'")).toBeInTheDocument();
    expect(api.callsTo('DELETE', '/tasks/:taskId/dependencies/:dependencyId')[0]?.path).toMatch(
      new RegExp(`^/tasks/${taskId(2)}/dependencies/`),
    );
    expect(dependencies.pairs()).toEqual(['B → C']);
    await waitFor(() => expect(within(section).queryByRole('link', { name: 'A' })).not.toBeInTheDocument());
    await waitFor(() => expect(within(section).getByRole('button', { name: "의존 관계 삭제: 'C'" })).toHaveFocus());
  });

  it('is read-only for a viewer (no add, no remove — D-013a)', async () => {
    await openTask({ role: 'VIEWER', between: [['A', 'B']] });
    const section = dependencySection();
    await within(section).findByRole('link', { name: 'A' });

    expect(within(section).queryByRole('combobox', { name: '선행 업무' })).not.toBeInTheDocument();
    expect(within(section).queryByRole('button', { name: /삭제/ })).not.toBeInTheDocument();
    expect(section).toHaveTextContent('의존 관계를 바꾸려면 프로젝트의 관리자나 구성원이어야 하고');
  });
});

describe('task milestone (SCR-14, FR-124)', () => {
  beforeEach(async () => {
    await changeLanguage('ko');
  });

  function milestones(): Milestone[] {
    return [
      milestone({ id: M1, name: '베타 출시', dueDate: '2026-11-20' }),
      milestone({ id: M2, name: '정식 출시', dueDate: '2026-12-15' }),
    ];
  }

  it('links a task without a milestone (FR-124)', async () => {
    const { api, user } = await openTask({ milestones: milestones() });
    expect(milestoneSection()).toHaveTextContent('연결된 마일스톤이 없습니다.');

    await user.click(within(milestoneSection()).getByRole('button', { name: '마일스톤 연결' }));
    const dialog = await screen.findByRole('dialog', { name: '마일스톤 연결: B' });
    await user.click(await within(dialog).findByRole('combobox', { name: '마일스톤' }));
    await user.click(await screen.findByRole('option', { name: '베타 출시 (2026. 11. 20.)' }));
    await user.click(within(dialog).getByRole('button', { name: '연결' }));

    expect(await screen.findByText("'베타 출시' 마일스톤에 연결했습니다.")).toBeInTheDocument();
    expect(api.callsTo('POST', '/milestones/:milestoneId/tasks')[0]).toMatchObject({
      path: `/milestones/${M1}/tasks`,
      body: { taskIds: [taskId(2)] },
    });
    await waitFor(() => expect(milestoneSection()).toHaveTextContent("'베타 출시'에 연결돼 있습니다."));
    expect(within(milestoneSection()).getByRole('link', { name: '마일스톤 화면에서 보기' })).toHaveAttribute(
      'href',
      `/projects/${PROJECT_ID}/milestones?milestone=${M1}`,
    );
  });

  it('changes the milestone only after asking, by unlinking and then linking (D-047)', async () => {
    const tasks = seedTasks().map((task) => (task.title === 'B' ? { ...task, milestone: { id: M2, name: '정식 출시' } } : task));
    const { api, milestones: server, user } = await openTask({ tasks, milestones: milestones() });
    expect(milestoneSection()).toHaveTextContent("'정식 출시'에 연결돼 있습니다.");

    await user.click(within(milestoneSection()).getByRole('button', { name: '변경' }));
    const dialog = await screen.findByRole('dialog', { name: '마일스톤 연결: B' });
    // The current milestone is not a choice; the question names both.
    await user.click(await within(dialog).findByRole('combobox', { name: '마일스톤' }));
    expect(screen.queryByRole('option', { name: /정식 출시/ })).not.toBeInTheDocument();
    await user.click(await screen.findByRole('option', { name: '베타 출시 (2026. 11. 20.)' }));
    expect(dialog).toHaveTextContent("기존 마일스톤 '정식 출시'에서 해제하고 '베타 출시'에 연결할까요?");
    await user.click(within(dialog).getByRole('button', { name: '해제하고 연결' }));

    expect(await screen.findByText("'베타 출시' 마일스톤에 연결했습니다.")).toBeInTheDocument();
    expect(api.callsTo('DELETE', '/milestones/:milestoneId/tasks/:taskId')[0]?.path).toBe(
      `/milestones/${M2}/tasks/${taskId(2)}`,
    );
    expect(server.linkedTitles('베타 출시')).toEqual(['B']);
    expect(server.linkedTitles('정식 출시')).toEqual([]);
  });

  it('tells when the link was refused after the unlink, and that the task is now without a milestone', async () => {
    const tasks = seedTasks().map((task) => (task.title === 'B' ? { ...task, milestone: { id: M2, name: '정식 출시' } } : task));
    const { api, user } = await openTask({ tasks, milestones: milestones() });
    api.on('POST', '/milestones/:milestoneId/tasks', problem(409, 'MILESTONE_ARCHIVED'));

    await user.click(within(milestoneSection()).getByRole('button', { name: '변경' }));
    const dialog = await screen.findByRole('dialog', { name: '마일스톤 연결: B' });
    await user.click(await within(dialog).findByRole('combobox', { name: '마일스톤' }));
    await user.click(await screen.findByRole('option', { name: '베타 출시 (2026. 11. 20.)' }));
    await user.click(within(dialog).getByRole('button', { name: '해제하고 연결' }));

    expect(await within(dialog).findByText("'정식 출시'에서는 해제했지만 '베타 출시'에 연결하지 못했습니다.")).toBeInTheDocument();
    expect(dialog).toHaveTextContent('보관된 마일스톤은 수정하거나 업무를 연결할 수 없습니다.');
    await waitFor(() => expect(milestoneSection()).toHaveTextContent('연결된 마일스톤이 없습니다.'));
  });

  it('reads the task again when its milestone changed elsewhere meanwhile (409 TASK_ALREADY_IN_MILESTONE)', async () => {
    const { milestones: server, user } = await openTask({ milestones: milestones() });
    await user.click(within(milestoneSection()).getByRole('button', { name: '마일스톤 연결' }));
    const dialog = await screen.findByRole('dialog', { name: '마일스톤 연결: B' });
    await user.click(await within(dialog).findByRole('combobox', { name: '마일스톤' }));
    await user.click(await screen.findByRole('option', { name: '베타 출시 (2026. 11. 20.)' }));
    server.linkBehindTheScenes('B', '정식 출시');

    await user.click(within(dialog).getByRole('button', { name: '연결' }));

    expect(
      await within(dialog).findByText('그 사이 다른 곳에서 이 업무의 마일스톤이 바뀌었습니다. 최신 내용을 확인한 뒤 다시 시도하세요.'),
    ).toBeInTheDocument();
    // The task was read again: it shows where it is now, and nothing moved silently.
    await waitFor(() => expect(milestoneSection()).toHaveTextContent("'정식 출시'에 연결돼 있습니다."));
    expect(server.linkedTitles('베타 출시')).toEqual([]);
  });

  it('unlinks the task from its milestone', async () => {
    const tasks = seedTasks().map((task) => (task.title === 'B' ? { ...task, milestone: { id: M2, name: '정식 출시' } } : task));
    const { api, user } = await openTask({ tasks, milestones: milestones() });

    await user.click(within(milestoneSection()).getByRole('button', { name: '연결 해제' }));

    expect(await screen.findByText("'정식 출시' 마일스톤 연결을 해제했습니다.")).toBeInTheDocument();
    expect(api.callsTo('DELETE', '/milestones/:milestoneId/tasks/:taskId')[0]?.path).toBe(
      `/milestones/${M2}/tasks/${taskId(2)}`,
    );
    await waitFor(() => expect(milestoneSection()).toHaveTextContent('연결된 마일스톤이 없습니다.'));
  });

  it('names an archived current milestone in the dialog (its links stay — FR-123)', async () => {
    const tasks = seedTasks().map((task) => (task.title === 'B' ? { ...task, milestone: { id: M2, name: '정식 출시' } } : task));
    const { user } = await openTask({
      tasks,
      milestones: [milestone({ id: M1, name: '베타 출시' }), milestone({ id: M2, name: '정식 출시', archived: true })],
    });

    await user.click(within(milestoneSection()).getByRole('button', { name: '변경' }));
    const dialog = await screen.findByRole('dialog', { name: '마일스톤 연결: B' });

    expect(await within(dialog).findByText("'정식 출시'에 연결돼 있습니다(보관된 마일스톤).")).toBeInTheDocument();
  });

  it('shows a viewer the milestone without the controls', async () => {
    const tasks = seedTasks().map((task) => (task.title === 'B' ? { ...task, milestone: { id: M1, name: '베타 출시' } } : task));
    await openTask({ role: 'VIEWER', tasks, milestones: milestones() });

    expect(milestoneSection()).toHaveTextContent("'베타 출시'에 연결돼 있습니다.");
    expect(within(milestoneSection()).queryByRole('button')).not.toBeInTheDocument();
  });
});
