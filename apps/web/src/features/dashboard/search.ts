/**
 * The dashboards' state in the URL (CLAUDE.md §4: filters, sort and pages are URL state; D-075): a reload or a shared
 * address shows the same lists. Pages are 1-based in the URL and 0-based in the API (D-053), and each list of SCR-04
 * has a page of its own. Switches read `true` only; anything else is "off", as `archived` and `unreadOnly` do.
 */
import { LIMITS } from '@/lib/limits';
import { readPage, withParam, withValues } from '@/lib/search-params';

import { myTaskListParams, type MyTaskListParams, OPEN_CATEGORIES } from './api';

// ───────────────────────────── SCR-04 integrated dashboard ─────────────────────────────

/** `?overdueMine=true`: the overdue list shows my tasks only (`assigneeId` = my id — FR-263, A-24). */
export const OVERDUE_MINE_PARAM = 'overdueMine';
export const OVERDUE_PAGE_PARAM = 'overduePage';
export const DUE_SOON_PAGE_PARAM = 'dueSoonPage';
export const PROJECT_PAGE_PARAM = 'projectPage';

export interface DashboardSearch {
  overdueMine: boolean;
  /** 1-based. */
  overduePage: number;
  dueSoonPage: number;
  projectPage: number;
}

export function readDashboardSearch(search: URLSearchParams): DashboardSearch {
  return {
    overdueMine: search.get(OVERDUE_MINE_PARAM) === 'true',
    overduePage: readPage(search, OVERDUE_PAGE_PARAM),
    dueSoonPage: readPage(search, DUE_SOON_PAGE_PARAM),
    projectPage: readPage(search, PROJECT_PAGE_PARAM),
  };
}

/** A page of one list; page 1 is left out, so the address stays short. */
export function withPage(search: URLSearchParams, name: string, page: number): URLSearchParams {
  return withParam(search, name, page > 1 ? String(page) : null);
}

/** "Mine only" is another list: it starts from its first page. */
export function withOverdueMine(search: URLSearchParams, mine: boolean): URLSearchParams {
  return withParam(withParam(search, OVERDUE_PAGE_PARAM, null), OVERDUE_MINE_PARAM, mine ? 'true' : null);
}

// ───────────────────────────── SCR-05 my tasks ─────────────────────────────

/** `?includeClosed=true`: done and cancelled tasks too; without it, the open ones (`NOT_STARTED`, `IN_PROGRESS`). */
export const INCLUDE_CLOSED_PARAM = 'includeClosed';
export const SORT_PARAM = 'sort';
export const PAGE_PARAM = 'page';

/** Contract `MyTaskSort` fields (the allow list — anything else is refused with 400). */
export const MY_TASK_SORT_FIELDS = ['title', 'priority', 'startDate', 'dueDate', 'createdAt', 'updatedAt'] as const;

export type MyTaskSortField = (typeof MY_TASK_SORT_FIELDS)[number];

/**
 * The orders the sort control offers: due date first — the server's default (`dueDate,asc` → `priority,desc`, A-23,
 * sent as no `sort` at all) — or due date last first, with the same tie-break.
 */
export const SORT_PRESETS = {
  dueDateAsc: [],
  dueDateDesc: ['dueDate,desc', 'priority,desc'],
} as const satisfies Record<string, readonly string[]>;

export type SortPreset = keyof typeof SORT_PRESETS;

/** The server default, spelled out: the address `sort=dueDate,asc&sort=priority,desc` is the default order too. */
const DEFAULT_SORT = ['dueDate,asc', 'priority,desc'];

const SORT_ITEM = /^([A-Za-z]+)(?:,(asc|desc))?$/;

function isSortField(value: string): value is MyTaskSortField {
  return MY_TASK_SORT_FIELDS.some((field) => field === value);
}

export interface SortKey {
  field: MyTaskSortField;
  direction: 'asc' | 'desc';
}

export interface MyTasksSearch {
  /** What `listMyTasks` is asked for (`page` 0-based). Only to be sent while `invalid` is empty. */
  params: MyTaskListParams;
  includeClosed: boolean;
  /** The order the rows are in: the URL's keys, or the server default. */
  sortKeys: readonly SortKey[];
  /** The control's choice; `null` when the address asks for another (valid) order. */
  preset: SortPreset | null;
  /** `['sort']` when the address has a sort the server would refuse (400) — nothing is requested then (SCR-09). */
  invalid: readonly 'sort'[];
}

function sameItems(items: readonly string[], other: readonly string[]): boolean {
  return items.length === other.length && items.every((item, index) => item === other[index]);
}

/**
 * SCR-05's state: open tasks or all of them, the order and the page. A `sort` the contract does not allow (unknown
 * field, bad direction, more than three keys) is named instead of being dropped silently; a field given twice is
 * dropped — the first one decides, as on the server.
 */
export function readMyTasksSearch(search: URLSearchParams): MyTasksSearch {
  const includeClosed = search.get(INCLUDE_CLOSED_PARAM) === 'true';
  const raw = search.getAll(SORT_PARAM);
  let invalid = raw.length > LIMITS.sortKeysMax;
  const keys: SortKey[] = [];
  for (const item of raw) {
    const [, field = '', direction] = SORT_ITEM.exec(item) ?? [];
    if (!isSortField(field)) {
      invalid = true;
      continue;
    }
    if (!keys.some((key) => key.field === field)) {
      keys.push({ field, direction: direction === 'desc' ? 'desc' : 'asc' });
    }
  }
  const sort = keys.map(({ field, direction }) => `${field},${direction}`);
  const preset: SortPreset | null =
    sort.length === 0 || sameItems(sort, DEFAULT_SORT)
      ? 'dueDateAsc'
      : sameItems(sort, SORT_PRESETS.dueDateDesc)
        ? 'dueDateDesc'
        : null;
  return {
    params: myTaskListParams({
      statusCategories: includeClosed ? [] : OPEN_CATEGORIES,
      sort,
      page: readPage(search, PAGE_PARAM) - 1,
    }),
    includeClosed,
    sortKeys: keys.length > 0 ? keys : [{ field: 'dueDate', direction: 'asc' }],
    preset,
    invalid: invalid ? ['sort'] : [],
  };
}

/** Done and cancelled shown or not: another list, from its first page. */
export function withIncludeClosed(search: URLSearchParams, includeClosed: boolean): URLSearchParams {
  return withParam(withParam(search, PAGE_PARAM, null), INCLUDE_CLOSED_PARAM, includeClosed ? 'true' : null);
}

/** One of the offered orders, from the first page; the default leaves `sort` out of the address. */
export function withSortPreset(search: URLSearchParams, preset: SortPreset): URLSearchParams {
  return withValues(withParam(search, PAGE_PARAM, null), SORT_PARAM, SORT_PRESETS[preset]);
}

/** Without the order the server would refuse ("restore the defaults" — SCR-09), from the first page. */
export function withoutSort(search: URLSearchParams): URLSearchParams {
  return withValues(withParam(search, PAGE_PARAM, null), SORT_PARAM, []);
}
