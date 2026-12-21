import { screen, waitFor, within } from '@testing-library/react';
import { userEvent } from '@testing-library/user-event';
import { beforeEach, describe, expect, it } from 'vitest';

import type { components } from '@/api/generated/schema';
import { changeLanguage } from '@/i18n/i18n';

import { type FakeApi, installFakeApi, json, problem } from '../../support/fake-api';
import { installTasks } from '../../support/fake-tasks';
import {
  customField,
  FIELD_IDS,
  meAsProjectMember,
  OTHER_MEMBER_ID,
  PERSONAL_WORKSPACE,
  project,
  PROJECT_ID,
  projectMember,
  STATUS_IDS,
  statusRef,
  taskListItem,
  teamWorkspace,
  transitionConfig,
  USER,
  VIEWER_MEMBER,
  workflowStatuses,
} from '../../support/fixtures';
import { normalizeSpaces, renderRoute, type TestLocation } from '../../test-utils';

type Project = components['schemas']['Project'];
type TaskListItem = components['schemas']['TaskListItem'];
type CustomFieldDefinition = components['schemas']['CustomFieldDefinition'];
type CurrentUser = components['schemas']['CurrentUser'];

const LIST = `/projects/${PROJECT_ID}/list`;
/** The paged table (`mode=flat` — the tree is the default, D-132): what the tests of this suite are about. */
const FLAT = `${LIST}?mode=flat`;
const LOGIN_ID = '0192f5d0-0000-7000-8000-000000000701';
const PAYMENT_ID = '0192f5d0-0000-7000-8000-000000000702';
const CARD_ID = '0192f5d0-0000-7000-8000-000000000703';
const OLD_ID = '0192f5d0-0000-7000-8000-000000000704';
const MEMBERS = [meAsProjectMember(), projectMember(), VIEWER_MEMBER];

const POINTS = customField({
  id: FIELD_IDS.number,
  fieldKey: 'points',
  name: '스토리 포인트',
  fieldType: 'NUMBER',
  settings: { multiline: null, decimalPlaces: null },
});
const LEGACY = customField({ id: FIELD_IDS.archived, fieldKey: 'legacy_code', name: '옛 코드', archived: true, position: 1 });

function listTasks(): TaskListItem[] {
  return [
    taskListItem({
      id: LOGIN_ID,
      title: '로그인 화면 설계',
      priority: 'HIGH',
      startDate: '2026-10-01',
      dueDate: '2026-10-20',
      overdue: true,
      createdAt: '2026-10-25T03:00:00Z',
    }),
    taskListItem({
      id: PAYMENT_ID,
      title: '결제 연동',
      statusId: STATUS_IDS.doing,
      status: statusRef('doing'),
      assigneeId: OTHER_MEMBER_ID,
      assignee: { id: OTHER_MEMBER_ID, displayName: '김철수' },
      priority: 'URGENT',
      dueDate: '2026-11-03',
      dueSoon: true,
      createdAt: '2026-10-26T03:00:00Z',
      customFieldValues: [{ fieldId: FIELD_IDS.number, fieldKey: 'points', fieldType: 'NUMBER', value: 1234.5 }],
    }),
    taskListItem({
      id: CARD_ID,
      title: '카드 등록',
      parentTaskId: PAYMENT_ID,
      parentTask: { id: PAYMENT_ID, title: '결제 연동', statusCategory: 'IN_PROGRESS', archived: false },
      assigneeId: USER.id,
      assignee: { id: USER.id, displayName: USER.displayName },
      priority: 'LOW',
      createdAt: '2026-10-27T03:00:00Z',
    }),
    taskListItem({
      id: OLD_ID,
      title: '옛 업무',
      archived: true,
      archivedAt: '2026-10-29T00:00:00Z',
      createdAt: '2026-10-20T03:00:00Z',
    }),
  ];
}

/** 25 unassigned tasks, `업무 01` the oldest — more than one page of 20. */
function manyTasks(): TaskListItem[] {
  return Array.from({ length: 25 }, (_, index) => {
    const number = String(index + 1).padStart(2, '0');
    return taskListItem({
      id: `0192f5d0-0000-7000-8000-0000000008${number}`,
      title: `업무 ${number}`,
      createdAt: `2026-10-${number}T00:00:00Z`,
    });
  });
}

interface Setup {
  shown?: Project;
  tasks?: TaskListItem[];
  fields?: CustomFieldDefinition[];
  path?: TestLocation;
  account?: CurrentUser;
  /** Extra handlers, registered last (so they win) before the page opens. */
  prepare?: (api: FakeApi) => void;
}

async function openList({
  shown = project(),
  tasks = listTasks(),
  fields = [],
  path = FLAT,
  account = USER,
  prepare,
}: Setup = {}) {
  const api = installFakeApi({ user: account, workspaces: [PERSONAL_WORKSPACE, teamWorkspace()] });
  api.on('GET', '/projects/:projectId', json(shown));
  api.on('GET', '/projects/:projectId/members', json({ items: MEMBERS }));
  api.on('GET', '/projects/:projectId/workflow-statuses', json({ items: workflowStatuses() }));
  api.on('GET', '/projects/:projectId/custom-fields', json({ items: fields }));
  api.on('GET', '/projects/:projectId/workflow-transitions', json(transitionConfig()));
  const fake = installTasks(api, { tasks });
  prepare?.(api);
  const view = renderRoute(path);
  await screen.findByRole('heading', { level: 1, name: account.locale === 'en' ? 'Task list' : '업무 리스트' });
  return { api, fake, ...view, user: userEvent.setup() };
}

/** The titles of the rows on screen, top to bottom. */
async function rowTitles(): Promise<string[]> {
  const table = await screen.findByRole('table', { name: '업무 목록' });
  return within(table)
    .getAllByRole('rowheader')
    .map((cell) => within(cell).getByRole('link').textContent ?? '');
}

function rowOf(title: string): HTMLElement {
  const cell = within(screen.getByRole('table', { name: '업무 목록' })).getByRole('rowheader', {
    name: new RegExp(`^${title}`),
  });
  const row = cell.closest('tr');
  if (!row) {
    throw new Error(`No row ${title}`);
  }
  return row;
}

function lastListQuery(api: Awaited<ReturnType<typeof openList>>['api']): URLSearchParams {
  const call = api.callsTo('GET', '/projects/:projectId/tasks').at(-1);
  if (!call) {
    throw new Error('The list was not asked for');
  }
  return call.query;
}

/** Picks options of a select; a multi-select stays open between picks, and is closed afterwards. */
async function choose(user: ReturnType<typeof userEvent.setup>, label: string, ...options: string[]) {
  for (const option of options) {
    let choice = screen.queryByRole('option', { name: option });
    if (!choice) {
      await user.click(screen.getByRole('combobox', { name: label }));
      choice = await screen.findByRole('option', { name: option });
    }
    await user.click(choice);
  }
  if (screen.queryByRole('listbox')) {
    await user.keyboard('{Escape}');
  }
}

describe('task list, flat mode (SCR-09, FR-081~085)', () => {
  beforeEach(async () => {
    await changeLanguage('ko');
  });

  it('lists tasks newest first with status, assignee, priority, dates and overdue/due soon labels (FR-081, FR-262)', async () => {
    await openList();

    expect(await rowTitles()).toEqual(['카드 등록', '결제 연동', '로그인 화면 설계']);
    const login = rowOf('로그인 화면 설계');
    expect(within(login).getByRole('link', { name: '로그인 화면 설계' })).toHaveAttribute('href', `/tasks/${LOGIN_ID}`);
    expect(login).toHaveTextContent('할 일');
    expect(login).toHaveTextContent('미배정');
    expect(login).toHaveTextContent('높음');
    expect(normalizeSpaces(login.textContent)).toContain('2026. 10. 1.');
    expect(normalizeSpaces(login.textContent)).toContain('2026. 10. 20.');
    expect(login).toHaveTextContent('지연');
    const payment = rowOf('결제 연동');
    expect(payment).toHaveTextContent('김철수');
    expect(payment).toHaveTextContent('마감 임박');
    // A subtask is listed with its parent's title (FR-081).
    expect(rowOf('카드 등록')).toHaveTextContent('상위 업무: 결제 연동');
    expect(screen.getByText('총 3개')).toBeInTheDocument();
    expect(screen.queryByText('옛 업무')).not.toBeInTheDocument();
  });

  // FR-082, AC-084, AC-091: AND across filters, OR within one, "unassigned" OR'ed with the assignees.
  it('puts every filter in the URL under the contract names and asks for exactly that', async () => {
    const { api, router, user } = await openList();
    await rowTitles();

    await choose(user, '상태', '할 일', '진행 중');
    await choose(user, '우선순위', '긴급', '높음');
    await choose(user, '담당자', '미배정', '김철수 (kim@example.com)');

    await waitFor(() => expect(lastListQuery(api).getAll('assigneeId')).toEqual([OTHER_MEMBER_ID]));
    const query = lastListQuery(api);
    expect(query.getAll('statusId')).toEqual([STATUS_IDS.todo, STATUS_IDS.doing]);
    expect(query.getAll('priority')).toEqual(['HIGH', 'URGENT']);
    expect(query.get('unassigned')).toBe('true');
    expect(query.get('page')).toBe('0');
    const url = new URLSearchParams(router.state.location.search);
    expect(url.getAll('statusId')).toEqual([STATUS_IDS.todo, STATUS_IDS.doing]);
    expect(url.getAll('priority')).toEqual(['URGENT', 'HIGH']);
    expect(url.getAll('assigneeId')).toEqual([OTHER_MEMBER_ID]);
    expect(url.get('unassigned')).toBe('true');
    // (todo or doing) and (HIGH or URGENT) and (김철수 or nobody): the low-priority subtask is out.
    await waitFor(async () => expect(await rowTitles()).toEqual(['결제 연동', '로그인 화면 설계']));
  });

  it('reads the same state back from a reloaded or shared address and fills the controls (FR-084, AC-087)', async () => {
    const path = `${LIST}?mode=flat&statusId=${STATUS_IDS.todo}&priority=NONE&sort=createdAt,asc&page=2`;
    const { api } = await openList({ tasks: manyTasks(), path });

    expect(await rowTitles()).toEqual(['업무 21', '업무 22', '업무 23', '업무 24', '업무 25']);
    const query = lastListQuery(api);
    expect(query.getAll('statusId')).toEqual([STATUS_IDS.todo]);
    expect(query.getAll('priority')).toEqual(['NONE']);
    expect(query.getAll('sort')).toEqual(['createdAt,asc']);
    expect(query.get('page')).toBe('1');
    const filters = screen.getByRole('region', { name: '필터' });
    expect(filters).toHaveTextContent('할 일');
    expect(filters).toHaveTextContent('없음');
    expect(screen.getByRole('combobox', { name: '정렬 기준 1' })).toHaveValue('만든 시각');
    expect(screen.getByRole('combobox', { name: '정렬 방향 1' })).toHaveValue('오름차순');
    expect(screen.getByRole('button', { name: '2 페이지' })).toHaveAttribute('data-active', 'true');
  });

  it('pages through the list in the URL; a changed filter starts from page 1 (FR-081, D-053)', async () => {
    const { api, router, user } = await openList({ tasks: manyTasks() });
    expect(await rowTitles()).toHaveLength(20);

    await user.click(screen.getByRole('button', { name: '2 페이지' }));

    await waitFor(() => expect(router.state.location.search).toBe('?mode=flat&page=2'));
    expect(lastListQuery(api).get('page')).toBe('1');
    await waitFor(async () => expect(await rowTitles()).toEqual(['업무 05', '업무 04', '업무 03', '업무 02', '업무 01']));

    await choose(user, '우선순위', '없음');
    await waitFor(() => expect(router.state.location.search).toBe('?mode=flat&priority=NONE'));
    expect(lastListQuery(api).get('page')).toBe('0');
  });

  it('orders by up to three keys from the allow list, the first deciding first (FR-083)', async () => {
    const { api, router, user } = await openList();
    await rowTitles();

    await choose(user, '정렬 기준 1', '마감일');
    await choose(user, '정렬 방향 1', '오름차순');
    await user.click(screen.getByRole('button', { name: '정렬 기준 추가' }));

    await waitFor(() =>
      expect(new URLSearchParams(router.state.location.search).getAll('sort')).toEqual(['dueDate,asc', 'createdAt,asc']),
    );
    expect(lastListQuery(api).getAll('sort')).toEqual(['dueDate,asc', 'createdAt,asc']);
    // Without a due date last, whatever the direction.
    await waitFor(async () => expect(await rowTitles()).toEqual(['로그인 화면 설계', '결제 연동', '카드 등록']));
    expect(screen.getByRole('columnheader', { name: '마감일' })).toHaveAttribute('aria-sort', 'ascending');
    // A field is offered once; at three keys there is nothing more to add.
    await user.click(screen.getByRole('button', { name: '정렬 기준 추가' }));
    expect(screen.queryByRole('button', { name: '정렬 기준 추가' })).not.toBeInTheDocument();
    await user.click(screen.getByRole('button', { name: '정렬 기준 3 삭제' }));
    await user.click(screen.getByRole('button', { name: '정렬 기준 2 삭제' }));
    await choose(user, '정렬 기준 1', '만든 시각');
    await choose(user, '정렬 방향 1', '내림차순');
    // Back at the server default: no `sort` in the address at all.
    await waitFor(() => expect(router.state.location.search).toBe('?mode=flat'));
  });

  it('names a wrong condition of a hand-edited address and restores just that, without asking the server (SCR-09)', async () => {
    const { api, router, user } = await openList({ path: `${LIST}?mode=flat&sort=description,asc&priority=HIGH` });

    expect(await screen.findByText('주소의 조건을 쓸 수 없습니다')).toBeInTheDocument();
    expect(screen.getByText('주소에 올바르지 않은 값이 있습니다: 정렬. 기본값으로 되돌리면 업무를 볼 수 있습니다.')).toBeInTheDocument();
    expect(api.callsTo('GET', '/projects/:projectId/tasks')).toHaveLength(0);

    await user.click(screen.getByRole('button', { name: '기본값으로 복구' }));

    expect(router.state.location.search).toBe('?mode=flat&priority=HIGH');
    expect(await rowTitles()).toEqual(['로그인 화면 설계']);
    expect(screen.getByRole('heading', { level: 2, name: '업무' })).toHaveFocus();
  });

  it('shows a 400 the screen could not foresee the same way, naming the parameter the server named', async () => {
    const { router, user } = await openList({
      path: `${LIST}?mode=flat&q=${encodeURIComponent('보고서')}`,
      // A rule the screen does not check itself.
      prepare: (api) =>
        api.on('GET', '/projects/:projectId/tasks', (call) =>
          call.query.has('q')
            ? problem(400, 'VALIDATION_FAILED', { fieldErrors: [{ field: 'q', code: 'INVALID_VALUE', message: 'no' }] })
            : json({ items: [], page: 0, size: 20, totalElements: 0, totalPages: 0 }),
        ),
    });

    expect(await screen.findByText(/주소에 올바르지 않은 값이 있습니다: 검색어\./)).toBeInTheDocument();
    await user.click(screen.getByRole('button', { name: '기본값으로 복구' }));

    expect(router.state.location.search).toBe('?mode=flat');
    expect(await screen.findByText('아직 업무가 없습니다')).toBeInTheDocument();
  });

  it('tells "no tasks yet" from "nothing matches", with the new task entry for writers only (AC-089)', async () => {
    await openList({ tasks: [] });

    expect(await screen.findByText('아직 업무가 없습니다')).toBeInTheDocument();
    expect(screen.getByText('새 업무를 만들어 일을 시작하세요.')).toBeInTheDocument();
    expect(screen.getByRole('button', { name: '새 업무' })).toBeInTheDocument();
  });

  it('gives a VIEWER no new task entry (AC-089)', async () => {
    await openList({ tasks: [], shown: project({ myRole: 'VIEWER' }) });

    expect(await screen.findByText('아직 업무가 없습니다')).toBeInTheDocument();
    expect(screen.queryByText('새 업무를 만들어 일을 시작하세요.')).not.toBeInTheDocument();
    expect(screen.queryByRole('button', { name: '새 업무' })).not.toBeInTheDocument();
  });

  it('says nothing matches the filters and resets them, the archived view and order staying (AC-089)', async () => {
    const { router, user } = await openList({ path: `${LIST}?mode=flat&priority=LOW&unassigned=true&sort=title,asc` });

    expect(await screen.findByText('조건에 맞는 업무가 없습니다')).toBeInTheDocument();
    expect(screen.getByText('필터를 바꾸거나 초기화하세요.')).toBeInTheDocument();
    await user.click(screen.getByRole('button', { name: '필터 초기화' }));

    expect(router.state.location.search).toBe('?mode=flat&sort=title%2Casc');
    expect(await rowTitles()).toEqual(['결제 연동', '로그인 화면 설계', '카드 등록']);
    expect(screen.getByRole('heading', { level: 2, name: '업무' })).toHaveFocus();
    expect(screen.queryByRole('button', { name: '필터 초기화' })).not.toBeInTheDocument();
  });

  it('searches titles on Enter, ignoring case (FR-082)', async () => {
    const { api, router, user } = await openList();
    await rowTitles();

    await user.type(screen.getByRole('searchbox', { name: '제목 검색' }), '결제{Enter}');

    await waitFor(() => expect(router.state.location.search).toBe(`?mode=flat&q=${encodeURIComponent('결제')}`));
    expect(lastListQuery(api).get('q')).toBe('결제');
    await waitFor(async () => expect(await rowTitles()).toEqual(['결제 연동']));
  });

  it('filters by a due date range with both ends included, in the URL (FR-082, AC-085)', async () => {
    const { api, router, user } = await openList();
    await rowTitles();

    await user.type(screen.getByLabelText('마감일(부터)'), '2026-10-20');
    await user.type(screen.getByLabelText('마감일(까지)'), '2026-10-31');

    await waitFor(() => expect(router.state.location.search).toBe('?mode=flat&dueAfter=2026-10-20&dueBefore=2026-10-31'));
    expect(lastListQuery(api).get('dueAfter')).toBe('2026-10-20');
    expect(lastListQuery(api).get('dueBefore')).toBe('2026-10-31');
    await waitFor(async () => expect(await rowTitles()).toEqual(['로그인 화면 설계']));
    expect(screen.getByLabelText('마감일(부터)')).toHaveAttribute('min', '1000-01-01');
    expect(screen.getByLabelText('마감일(까지)')).toHaveAttribute('max', '9999-12-31');
  });

  it('shows the archived tasks as their own view in the URL (D-018, AC-088)', async () => {
    const { api, router, user } = await openList();
    await rowTitles();

    await user.click(screen.getByRole('radio', { name: '보관된 업무' }));

    await waitFor(() => expect(router.state.location.search).toBe('?mode=flat&archived=true'));
    expect(lastListQuery(api).get('archived')).toBe('true');
    await waitFor(async () => expect(await rowTitles()).toEqual(['옛 업무']));
    expect(rowOf('옛 업무')).toHaveTextContent('보관됨');
  });

  it('filters by a top-level task and leaf tasks from the address, and drops the top-level task in the archived view (D-131, WBS-12)', async () => {
    const { api, router, user } = await openList({ path: `${LIST}?mode=flat&rootTaskId=${PAYMENT_ID}&leafOnly=true` });

    // 결제 연동's subtree, leaves only: its subtask, not the summary itself.
    await waitFor(async () => expect(await rowTitles()).toEqual(['카드 등록']));
    expect(lastListQuery(api).get('rootTaskId')).toBe(PAYMENT_ID);
    expect(lastListQuery(api).get('leafOnly')).toBe('true');
    await waitFor(() => expect(screen.getByRole('combobox', { name: '최상위 업무' })).toHaveValue('2 결제 연동'));

    await user.click(screen.getByRole('radio', { name: '보관된 업무' }));

    // An archived task has no top-level task (always empty — D-131): the condition goes, leaf-only stays.
    await waitFor(() => expect(router.state.location.search).toBe('?mode=flat&leafOnly=true&archived=true'));
    expect(lastListQuery(api).has('rootTaskId')).toBe(false);
    expect(screen.getByRole('combobox', { name: '최상위 업무' })).toBeDisabled();
  });

  it('offers the first page when the address points past the last one', async () => {
    const { router, user } = await openList({ path: `${LIST}?mode=flat&page=5` });

    expect(await screen.findByText('이 페이지에는 업무가 없습니다.')).toBeInTheDocument();
    await user.click(screen.getByRole('button', { name: '첫 페이지로' }));

    expect(router.state.location.search).toBe('?mode=flat');
    expect(await rowTitles()).toHaveLength(3);
  });

  it('adds active custom fields as columns, never archived ones (FR-086, AC-090)', async () => {
    const { router, user } = await openList({ fields: [POINTS, LEGACY] });
    await rowTitles();

    await user.click(screen.getByRole('combobox', { name: '사용자 정의 필드 열' }));
    const options = within(await screen.findByRole('listbox')).getAllByRole('option');
    expect(options.map((option) => option.textContent)).toEqual(['스토리 포인트']);
    await user.click(options[0] ?? document.body);

    expect(await screen.findByRole('columnheader', { name: '스토리 포인트' })).toBeInTheDocument();
    expect(router.state.location.search).toBe('?mode=flat&column=points');
    expect(rowOf('결제 연동')).toHaveTextContent('1,234.5');
  });

  it('opens the new task form with the dates limited to what the server stores (D-063)', async () => {
    const { api, user } = await openList();

    await user.click(screen.getByRole('button', { name: '새 업무' }));
    const dialog = await screen.findByRole('dialog', { name: '새 업무' });
    const start = within(dialog).getByLabelText('시작일');
    const due = within(dialog).getByLabelText('마감일');
    for (const input of [start, due]) {
      expect(input).toHaveAttribute('min', '1000-01-01');
      expect(input).toHaveAttribute('max', '9999-12-31');
    }
    await waitFor(() => expect(within(dialog).getByRole('button', { name: '만들기' })).toBeEnabled());
    await user.type(within(dialog).getByRole('textbox', { name: '제목' }), '옛날 업무');
    await user.type(start, '0999-12-31');
    await user.click(within(dialog).getByRole('button', { name: '만들기' }));

    expect(start).toHaveAccessibleDescription('1000-01-01 ~ 9999-12-31 사이의 날짜를 입력하세요.');
    expect(api.callsTo('POST', '/projects/:projectId/tasks')).toHaveLength(0);
  });

  it('shows "not found or no access" for a project I cannot read (D-010)', async () => {
    const api = installFakeApi({ workspaces: [PERSONAL_WORKSPACE] });
    api.on('GET', '/projects/:projectId', problem(404, 'RESOURCE_NOT_FOUND'));
    renderRoute(LIST);

    expect(await screen.findByRole('heading', { level: 1, name: '찾을 수 없거나 접근 권한이 없습니다' })).toBeInTheDocument();
  });

  it('shows the loading state, then a retry when the list cannot be loaded', async () => {
    const { api, user } = await openList({ tasks: [] });
    // `openList` already answered once; the next load fails.
    api.on('GET', '/projects/:projectId/tasks', problem(500, 'INTERNAL_ERROR'));
    await user.click(screen.getByRole('radio', { name: '보관된 업무' }));

    expect(await screen.findByText('서버에서 예상하지 못한 오류가 발생했습니다. 잠시 후 다시 시도해 주세요.')).toBeInTheDocument();
    expect(screen.getByText(/오류 추적 ID/)).toBeInTheDocument();
    installTasks(api, { tasks: listTasks() });
    await user.click(screen.getByRole('button', { name: '다시 시도' }));

    expect(await rowTitles()).toEqual(['옛 업무']);
  });
});

describe('task list layout — tree or flat, in the URL (D-132, AC-390(a))', () => {
  beforeEach(async () => {
    await changeLanguage('ko');
  });

  it('opens as the tree, switches to the flat table and back, and a reload keeps the layout', async () => {
    const { api, router, user } = await openList({ path: LIST });

    const tree = await screen.findByRole('treegrid', { name: '업무 트리' });
    expect(within(tree).getByRole('link', { name: '카드 등록' })).toBeInTheDocument();
    expect(screen.getByRole('radio', { name: '트리' })).toBeChecked();
    expect(api.callsTo('GET', '/projects/:projectId/tasks')).toHaveLength(0);

    await user.click(screen.getByRole('radio', { name: '평평한 목록' }));

    await waitFor(() => expect(router.state.location.search).toBe('?mode=flat'));
    expect(await rowTitles()).toEqual(['카드 등록', '결제 연동', '로그인 화면 설계']);
    expect(screen.queryByRole('treegrid')).not.toBeInTheDocument();
    // The flat table is today's table plus the WBS code column.
    expect(screen.getByRole('columnheader', { name: 'WBS 코드' })).toBeInTheDocument();
    expect(within(rowOf('카드 등록')).getAllByRole('cell')[0]).toHaveTextContent('1');

    await user.click(screen.getByRole('radio', { name: '트리' }));
    await waitFor(() => expect(router.state.location.search).toBe(''));
    expect(await screen.findByRole('treegrid', { name: '업무 트리' })).toBeInTheDocument();
  });

  it('reads the flat layout from a reloaded address, the filters staying across a switch', async () => {
    const { api, router, user } = await openList({ path: `${LIST}?mode=flat&priority=HIGH&page=1` });

    expect(await rowTitles()).toEqual(['로그인 화면 설계']);
    expect(screen.getByRole('radio', { name: '평평한 목록' })).toBeChecked();
    expect(lastListQuery(api).getAll('priority')).toEqual(['HIGH']);

    await user.click(screen.getByRole('radio', { name: '트리' }));

    await waitFor(() => expect(router.state.location.search).toBe('?priority=HIGH'));
    const tree = await screen.findByRole('treegrid', { name: '업무 트리' });
    expect(api.callsTo('GET', '/projects/:projectId/task-tree').at(-1)?.query.getAll('priority')).toEqual(['HIGH']);
    expect(within(tree).getByRole('link', { name: '로그인 화면 설계' })).toBeInTheDocument();
  });

  it('treats an unknown layout as the tree, and a wrong sort does not keep the tree from showing', async () => {
    await openList({ path: `${LIST}?mode=cards&sort=description,asc` });

    expect(await screen.findByRole('treegrid', { name: '업무 트리' })).toBeInTheDocument();
    expect(screen.queryByText('주소의 조건을 쓸 수 없습니다')).not.toBeInTheDocument();
  });

  it('shows the archived tasks as the flat table, without the layout choice', async () => {
    const { user } = await openList({ path: LIST });
    await screen.findByRole('treegrid', { name: '업무 트리' });

    await user.click(screen.getByRole('radio', { name: '보관된 업무' }));

    expect(await rowTitles()).toEqual(['옛 업무']);
    expect(screen.getByText('보관된 업무는 평평한 목록으로 보입니다.')).toBeInTheDocument();
    expect(screen.queryByRole('radio', { name: '트리' })).not.toBeInTheDocument();
  });

  it('tells an empty project from an empty filter in the tree too', async () => {
    await openList({ path: LIST, tasks: [] });
    expect(await screen.findByText('아직 업무가 없습니다')).toBeInTheDocument();
  });

  it('says nothing matches in the tree when the filters leave no task', async () => {
    await openList({ path: `${LIST}?q=${encodeURIComponent('없는 제목')}` });
    expect(await screen.findByText('조건에 맞는 업무가 없습니다')).toBeInTheDocument();
  });
});

describe('task list in English', () => {
  beforeEach(async () => {
    await changeLanguage('en');
  });

  it('translates the table, filters and order', async () => {
    await openList({ account: { ...USER, locale: 'en' } });

    const table = await screen.findByRole('table', { name: 'Task list' });
    expect(within(table).getAllByRole('columnheader').map((header) => header.textContent)).toEqual([
      'WBS code',
      'Title',
      'Status',
      'Assignee',
      'Priority',
      'Start date',
      'Due date',
    ]);
    expect(screen.getByRole('combobox', { name: 'Status' })).toBeInTheDocument();
    expect(screen.getByRole('combobox', { name: 'Assignee' })).toBeInTheDocument();
    expect(screen.getByRole('combobox', { name: 'Sort key 1' })).toHaveValue('Created');
    expect(screen.getByRole('combobox', { name: 'Sort direction 1' })).toHaveValue('Descending');
    expect(screen.getByLabelText('Due from')).toBeInTheDocument();
    expect(within(table).getByRole('rowheader', { name: /^로그인 화면 설계/ }).closest('tr')).toHaveTextContent('Overdue');
  });
});
