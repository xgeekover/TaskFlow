import { act, screen, waitFor, within } from '@testing-library/react';
import { userEvent } from '@testing-library/user-event';
import { useSearchParams } from 'react-router';
import { afterEach, beforeEach, describe, expect, it } from 'vitest';

import type { components } from '@/api/generated/schema';
import { taskKeys } from '@/features/tasks/keys';
import { TaskFilterBar } from '@/features/tasks/TaskFilterBar';
import { readListSearch } from '@/features/tasks/view-search';
import { changeLanguage } from '@/i18n/i18n';

import { type FakeApi, installFakeApi } from '../../support/fake-api';
import { installTasks } from '../../support/fake-tasks';
import { PROJECT_ID, taskListItem } from '../../support/fixtures';
import { renderRoute, withRootRoute } from '../../test-utils';

type TaskListItem = components['schemas']['TaskListItem'];

const id = (n: number) => `0192f5d0-0000-7000-8000-${String(n).padStart(12, '0')}`;
const [LAUNCH, DESIGN, OPS, UNKNOWN] = [id(951), id(952), id(953), id(959)];

/**
 * 1 출시 준비
 *   1.1 디자인
 * 2 운영
 */
function tasks(): TaskListItem[] {
  return [
    taskListItem({ id: LAUNCH, title: '출시 준비' }),
    taskListItem({ id: DESIGN, title: '디자인', parentTaskId: LAUNCH }),
    taskListItem({ id: OPS, title: '운영' }),
  ];
}

/** The filter bar of a view whose state is the address, as the pages use it (FR-084). */
function FilterView({ archived = false }: { archived?: boolean }) {
  const [search, setSearch] = useSearchParams();
  const state = readListSearch(search);
  return (
    <TaskFilterBar
      projectId={PROJECT_ID}
      search={search}
      onChange={(next) => setSearch(next, { replace: true })}
      filters={state.params}
      members={[]}
      archived={archived}
    />
  );
}

let api: FakeApi;

function open(query = '', { archived = false } = {}) {
  const view = renderRoute(`/view${query}`, withRootRoute([{ path: '/view', element: <FilterView archived={archived} /> }]));
  const address = () => new URLSearchParams(view.router.state.location.search);
  return { ...view, address };
}

const treeCalls = () => api.callsTo('GET', '/projects/:projectId/task-tree');

describe('the shared filter bar\'s hierarchy filters (D-132, WBS-12)', () => {
  beforeEach(async () => {
    api = installFakeApi();
    installTasks(api, { tasks: tasks() });
    await changeLanguage('ko');
  });

  afterEach(async () => {
    await changeLanguage('ko');
  });

  it('offers the top-level tasks of the tree, by code and title, and asks for the tree only once opened', async () => {
    const user = userEvent.setup();
    const { address } = open();

    const picker = await screen.findByRole('combobox', { name: '최상위 업무' });
    expect(treeCalls()).toHaveLength(0);
    await user.click(picker);

    expect(await screen.findByRole('option', { name: '1 출시 준비' })).toBeInTheDocument();
    expect(screen.getByRole('option', { name: '2 운영' })).toBeInTheDocument();
    // Only the top level: a subtask is not a choice.
    expect(screen.queryByRole('option', { name: /디자인/ })).not.toBeInTheDocument();
    // The unfiltered tree — the same request (and cache entry) as the list's unfiltered tree.
    expect(treeCalls()).toHaveLength(1);
    expect(treeCalls()[0]?.query.toString()).toBe('');

    await user.click(screen.getByRole('option', { name: '2 운영' }));
    await waitFor(() => expect(address().get('rootTaskId')).toBe(OPS));
  });

  it('shows the top-level task an address names by its title, and clears it', async () => {
    const user = userEvent.setup();
    const { address } = open(`?rootTaskId=${LAUNCH}&page=2`);

    const picker = await screen.findByRole('combobox', { name: '최상위 업무' });
    await waitFor(() => expect(picker).toHaveValue('1 출시 준비'));

    // Mantine's clear button is a mouse control (`aria-hidden`, out of the tab order) — found by its label.
    await user.click(screen.getByLabelText('지우기'));
    await waitFor(() => expect(address().has('rootTaskId')).toBe(false));
    // A changed filter starts from the first page.
    expect(address().has('page')).toBe(false);
  });

  it('clears the top-level task from the keyboard too: choosing the chosen one again', async () => {
    const user = userEvent.setup();
    const { address } = open(`?rootTaskId=${OPS}`);

    const picker = await screen.findByRole('combobox', { name: '최상위 업무' });
    await waitFor(() => expect(picker).toHaveValue('2 운영'));
    picker.focus();
    await user.keyboard('{ArrowDown}');
    const chosen = await screen.findByRole('option', { name: '2 운영', selected: true });
    // Arrow keys to the chosen one (where the highlight starts is Mantine's), then Enter takes it out.
    for (let step = 0; step < 3 && !chosen.hasAttribute('data-combobox-selected'); step += 1) {
      await user.keyboard('{ArrowDown}');
    }
    expect(chosen).toHaveAttribute('data-combobox-selected');
    await user.keyboard('{Enter}');

    await waitFor(() => expect(address().has('rootTaskId')).toBe(false));
  });

  it('keeps a top-level task the choices do not list visible as it is (an ID from elsewhere)', async () => {
    open(`?rootTaskId=${UNKNOWN}`);

    const picker = await screen.findByRole('combobox', { name: '최상위 업무' });
    await waitFor(() => expect(picker).toHaveValue(UNKNOWN));
  });

  it('names a nested task the address names by its code and title from the same tree (WBS-12 R5)', async () => {
    open(`?rootTaskId=${DESIGN}`);

    const picker = await screen.findByRole('combobox', { name: '최상위 업무' });
    await waitFor(() => expect(picker).toHaveValue('1.1 디자인'));
    expect(treeCalls()).toHaveLength(1);
  });

  it('does not reload the tree when the task views are refreshed once the chosen task is named (WBS-12 R1)', async () => {
    const user = userEvent.setup();
    const { address, queryClient } = open(`?rootTaskId=${LAUNCH}`);

    const picker = await screen.findByRole('combobox', { name: '최상위 업무' });
    await waitFor(() => expect(picker).toHaveValue('1 출시 준비'));
    expect(treeCalls()).toHaveLength(1);
    // The picker used: opened, another task chosen (the dropdown closes).
    await user.click(picker);
    await user.click(await screen.findByRole('option', { name: '2 운영' }));
    await waitFor(() => expect(address().get('rootTaskId')).toBe(OPS));
    await waitFor(() => expect(screen.queryByRole('listbox')).not.toBeInTheDocument());

    // What every task write does (`refreshTaskViews`): the tree is not reloaded, and the name stays.
    await act(() => queryClient.invalidateQueries({ queryKey: taskKeys.all }));
    expect(treeCalls()).toHaveLength(1);
    expect(picker).toHaveValue('2 운영');

    // Opened again, the stale tree is asked for once more (fresh choices).
    await user.click(picker);
    await waitFor(() => expect(treeCalls()).toHaveLength(2));
  });

  it('says the choices may miss top-level tasks when the tree is past its 2,000 nodes (WBS-12 R6)', async () => {
    const user = userEvent.setup();
    api = installFakeApi();
    // A cap of 2 nodes here: 출시 준비 and 디자인 — 운영 is past it.
    installTasks(api, { tasks: tasks(), treeLimit: 2 });
    open();

    const picker = await screen.findByRole('combobox', { name: '최상위 업무' });
    expect(picker).toHaveAccessibleDescription('고른 업무와 그 하위 업무만');
    await user.click(picker);
    expect(await screen.findByRole('option', { name: '1 출시 준비' })).toBeInTheDocument();
    expect(screen.queryByRole('option', { name: '2 운영' })).not.toBeInTheDocument();
    expect(picker).toHaveAccessibleDescription(
      '고른 업무와 그 하위 업무만 · 업무가 많아 트리의 앞 2,000개에 든 최상위 업무만 고를 수 있습니다',
    );
  });

  it('turns leaf tasks only on and off in the address', async () => {
    const user = userEvent.setup();
    const { address } = open('?q=x');

    const leafOnly = await screen.findByRole('checkbox', { name: '잎 업무만' });
    expect(leafOnly).not.toBeChecked();
    await user.click(leafOnly);
    await waitFor(() => expect(address().get('leafOnly')).toBe('true'));
    expect(screen.getByRole('checkbox', { name: '잎 업무만' })).toBeChecked();

    await user.click(screen.getByRole('checkbox', { name: '잎 업무만' }));
    await waitFor(() => expect(address().has('leafOnly')).toBe(false));
    expect(address().get('q')).toBe('x');
    // The leaf toggle never needs the tree.
    expect(treeCalls()).toHaveLength(0);
  });

  it('reads both back from the address after a reload, and a reset clears them with the other filters', async () => {
    const user = userEvent.setup();
    const { address } = open(`?rootTaskId=${OPS}&leafOnly=true&sort=title,asc`);

    expect(await screen.findByRole('checkbox', { name: '잎 업무만' })).toBeChecked();
    await waitFor(() => expect(screen.getByRole('combobox', { name: '최상위 업무' })).toHaveValue('2 운영'));

    await user.click(screen.getByRole('button', { name: '필터 초기화' }));
    await waitFor(() => expect(address().toString()).toBe('sort=title%2Casc'));
    expect(screen.getByRole('checkbox', { name: '잎 업무만' })).not.toBeChecked();
    expect(screen.queryByRole('button', { name: '필터 초기화' })).not.toBeInTheDocument();
  });

  it('has no top-level task to pick in the archived view, and says why', async () => {
    open('', { archived: true });

    const picker = await screen.findByRole('combobox', { name: '최상위 업무' });
    expect(picker).toBeDisabled();
    expect(screen.getByText('보관된 업무는 트리에 없어 최상위 업무로 거를 수 없습니다.')).toBeInTheDocument();
    // Leaf tasks only still applies there.
    expect(screen.getByRole('checkbox', { name: '잎 업무만' })).toBeEnabled();
  });

  it('lets an address that still names a top-level task in the archived view clear it, and offers nothing else (WBS-12 R2)', async () => {
    const user = userEvent.setup();
    const { address } = open(`?archived=true&rootTaskId=${LAUNCH}`, { archived: true });

    const picker = await screen.findByRole('combobox', { name: '최상위 업무' });
    expect(picker).toBeEnabled();
    await user.click(picker);
    // The current value is the only choice — another top-level task would always give an empty list (D-131) — and
    // the tree is not asked for (no name for it then: the ID as it is).
    const listbox = await screen.findByRole('listbox');
    expect(within(listbox).getAllByRole('option').map((option) => option.textContent)).toEqual([LAUNCH]);
    expect(treeCalls()).toHaveLength(0);
    await user.keyboard('{Escape}');

    await user.click(screen.getByLabelText('지우기'));
    await waitFor(() => expect(address().toString()).toBe('archived=true'));
    expect(treeCalls()).toHaveLength(0);
  });

  it('says so when the top-level tasks cannot be loaded', async () => {
    const user = userEvent.setup();
    api.on('GET', '/projects/:projectId/task-tree', () => new Response(null, { status: 500 }));
    open();

    await user.click(await screen.findByRole('combobox', { name: '최상위 업무' }));
    expect(await screen.findByText('최상위 업무를 불러오지 못했습니다')).toBeInTheDocument();
  });

  it('speaks English in English', async () => {
    await changeLanguage('en');
    open();

    expect(await screen.findByRole('combobox', { name: 'Top-level task' })).toBeInTheDocument();
    expect(screen.getByRole('checkbox', { name: 'Leaf tasks only' })).toBeInTheDocument();
  });
});
