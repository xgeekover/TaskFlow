import { describe, expect, it } from 'vitest';

import { taskListParams } from '@/features/tasks/keys';
import {
  assigneeChoice,
  clearFilters,
  DEFAULT_LIST_SORT,
  hasFilters,
  invalidFromFieldErrors,
  readBoardSearch,
  readListSearch,
  UNASSIGNED_OPTION,
  viewFilterSearch,
  withAssigneeChoice,
  withArchived,
  withFilter,
  withoutInvalid,
  withSort,
} from '@/features/tasks/view-search';

const A = '0192f5d0-0000-7000-8000-0000000000e1';
const B = '0192f5d0-0000-7000-8000-0000000000e2';
const PERSON = '0192f5d0-0000-7000-8000-0000000000a2';

function search(query: string): URLSearchParams {
  return new URLSearchParams(query);
}

describe('task list state in the URL (FR-082~084)', () => {
  it('reads the defaults from an empty address: active tasks, newest first, page 1', () => {
    const state = readListSearch(search(''));

    expect(state.params).toEqual(taskListParams());
    expect(state.sortKeys).toEqual(DEFAULT_LIST_SORT);
    expect(state.invalid).toEqual([]);
  });

  it('reads every condition under the contract parameter names; the page is 1-based in the URL (D-053)', () => {
    const state = readListSearch(
      search(
        `statusId=${A}&statusId=${B}&assigneeId=${PERSON}&unassigned=true&priority=URGENT&priority=HIGH` +
          '&dueAfter=2026-10-25&dueBefore=2026-10-31&q=보고서&archived=true&sort=dueDate,asc&sort=priority,desc&page=3' +
          '&column=points',
      ),
    );

    expect(state.invalid).toEqual([]);
    expect(state.params).toEqual(
      taskListParams({
        statusIds: [A, B],
        assigneeIds: [PERSON],
        unassigned: true,
        // In the contract's order, whatever the order in the address.
        priorities: ['HIGH', 'URGENT'],
        dueAfter: '2026-10-25',
        dueBefore: '2026-10-31',
        q: '보고서',
        archived: true,
        sort: ['dueDate,asc', 'priority,desc'],
        page: 2,
      }),
    );
    expect(state.sortKeys).toEqual([
      { field: 'dueDate', direction: 'asc' },
      { field: 'priority', direction: 'desc' },
    ]);
    expect(state.columns).toEqual(['points']);
  });

  it('merges repeated values, which the server would refuse as duplicates and which mean nothing more', () => {
    const state = readListSearch(search(`statusId=${A}&statusId=${A}&priority=LOW&priority=LOW&sort=title&sort=title,desc`));

    expect(state.invalid).toEqual([]);
    expect(state.params.statusIds).toEqual([A]);
    expect(state.params.priorities).toEqual(['LOW']);
    // The same sort field again changes nothing on the server either: the first one decides.
    expect(state.params.sort).toEqual(['title,asc']);
  });

  it.each([
    ['sort=description,asc', ['sort']],
    ['sort=title,up', ['sort']],
    ['sort=title&sort=status&sort=dueDate&sort=createdAt', ['sort']],
    ['priority=SUPER', ['priority']],
    ['statusId=not-a-uuid', ['statusId']],
    ['assigneeId=123', ['assigneeId']],
    ['unassigned=yes', ['unassigned']],
    ['dueAfter=2026-13-01', ['dueAfter']],
    ['dueBefore=tomorrow', ['dueBefore']],
    [`q=${'가'.repeat(101)}`, ['q']],
    ['q=a&q=b', ['q']],
    ['sort=nope&priority=SUPER', ['priority', 'sort']],
  ])('names the conditions the server would refuse: %s', (query, invalid) => {
    expect([...readListSearch(search(query)).invalid].sort()).toEqual([...invalid].sort());
  });

  it('stays lenient about the page and the archived view, like the other lists', () => {
    const state = readListSearch(search('page=abc&archived=maybe'));

    expect(state.invalid).toEqual([]);
    expect(state.params.page).toBe(0);
    expect(state.params.archived).toBe(false);
  });

  it('takes an empty search as no search (the contract needs at least one character)', () => {
    expect(readListSearch(search('q=')).params.q).toBeNull();
  });

  it('restores only the conditions that were wrong, from the first page', () => {
    const next = withoutInvalid(search('sort=nope&priority=HIGH&page=3'), ['sort']);

    expect(next.toString()).toBe('priority=HIGH');
  });

  it('starts every changed filter, order or view from the first page', () => {
    expect(withFilter(search('page=2&priority=LOW'), 'priority', ['HIGH', 'URGENT']).toString()).toBe(
      'priority=HIGH&priority=URGENT',
    );
    expect(withSort(search('page=2'), [{ field: 'title', direction: 'asc' }]).toString()).toBe('sort=title%2Casc');
    expect(withArchived(search('page=2&q=x'), true).toString()).toBe('q=x&archived=true');
  });

  it('leaves the server default order out of the address', () => {
    expect(withSort(search('sort=title,asc'), DEFAULT_LIST_SORT).toString()).toBe('');
  });

  it('clears the filters but keeps the archived view, the order and the columns', () => {
    const next = clearFilters(search(`statusId=${A}&q=x&unassigned=true&archived=true&sort=title,asc&column=points&page=2`));

    expect(next.toString()).toBe('archived=true&sort=title%2Casc&column=points');
    expect(hasFilters(next)).toBe(false);
    expect(hasFilters(search('unassigned=false'))).toBe(false);
    expect(hasFilters(search('dueBefore=2026-10-31'))).toBe(true);
  });

  it('keeps "unassigned" in the assignee choice: one dimension, OR with the people (A-20)', () => {
    expect(assigneeChoice({ assigneeIds: [PERSON], unassigned: true })).toEqual([UNASSIGNED_OPTION, PERSON]);
    expect(withAssigneeChoice(search(''), [UNASSIGNED_OPTION, PERSON]).toString()).toBe(
      `assigneeId=${PERSON}&unassigned=true`,
    );
    expect(withAssigneeChoice(search(`assigneeId=${PERSON}&unassigned=true`), []).toString()).toBe('');
  });

  it('maps the parameters a 400 names; an unnamed 400 suspects every condition', () => {
    expect(invalidFromFieldErrors(['sort'])).toEqual(['sort']);
    expect(invalidFromFieldErrors(['statusId[0]', 'q'])).toEqual(['statusId', 'q']);
    expect(invalidFromFieldErrors([null])).toEqual([
      'statusId',
      'assigneeId',
      'unassigned',
      'priority',
      'dueAfter',
      'dueBefore',
      'q',
      'sort',
    ]);
  });
});

describe('board filters in the URL (FR-066 — the list\'s meaning)', () => {
  it('reads the shared filters only, in the default column order', () => {
    const state = readBoardSearch(search(`assigneeId=${PERSON}&unassigned=true&priority=HIGH&q=결제&statusId=${A}`));

    expect(state.invalid).toEqual([]);
    expect(state.params).toEqual({
      assigneeIds: [PERSON],
      unassigned: true,
      priorities: ['HIGH'],
      milestoneId: null,
      q: '결제',
      sort: [],
    });
  });

  it('carries its filters to the list (FR-067: "use the list view")', () => {
    const { params } = readBoardSearch(search(`assigneeId=${PERSON}&priority=HIGH&q=결제`));

    expect(viewFilterSearch(params).toString()).toBe(
      `assigneeId=${PERSON}&priority=HIGH&q=${encodeURIComponent('결제')}`,
    );
  });
});
