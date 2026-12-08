/**
 * The task views' state in the URL (CLAUDE.md §4, FR-066, FR-084): filters, sort and page of the list, filters of the
 * board. The URL uses the contract's own query parameter names and forms (`statusId=a&statusId=b`, `sort=dueDate,asc`),
 * so an address reads like the request it makes and a shared address shows the same tasks (AC-087).
 *
 * Values are checked against the contract before anything is sent: a hand-edited address with a value the server would
 * refuse (400) is reported by name — with a way back to the defaults (SCR-09) — instead of being silently dropped.
 * Repeated values are merged (the server would refuse them as duplicates; they mean nothing more). `page` and
 * `archived` stay lenient, as on the other list screens: anything unexpected is page 1 and the active tasks.
 */
import type { CustomFieldDefinition } from '@/features/custom-fields/api';
import { isDateInRange, isIsoDate } from '@/lib/form-values';
import { LIMITS } from '@/lib/limits';
import { ARCHIVED_PARAM, PAGE_PARAM, readArchived, readPage, withoutParams, withValues } from '@/lib/search-params';
import { codePointLength } from '@/lib/text';

import { type Priority, PRIORITIES } from './api';
import {
  type BoardParams,
  NO_VIEW_FILTERS,
  type TaskListParams,
  taskListParams,
  type TaskTreeParams,
  type TaskViewFilters,
} from './keys';

/**
 * Parameters whose value narrows the tasks shown (the "filters" a reset clears). `rootTaskId` and `leafOnly` are the
 * hierarchy filters (D-131, D-132 — WBS-12): a top-level node with its subtree, and leaves only.
 */
export const FILTER_PARAMS = [
  'statusId',
  'assigneeId',
  'unassigned',
  'priority',
  'dueAfter',
  'dueBefore',
  'q',
  'rootTaskId',
  'leafOnly',
] as const;

export type FilterParam = (typeof FILTER_PARAMS)[number];

/** Parameters a wrong value of which makes the request fail; each is named when it does. */
export type CheckedParam = FilterParam | 'sort';

export const SORT_PARAM = 'sort';
/** Custom field columns shown in the list (FR-086), by `fieldKey`. Display only — never sent to the API. */
export const COLUMN_PARAM = 'column';

/**
 * The list's layout (D-132, WBS-09): `tree` — the WBS treegrid, the default, so it has no parameter — or `flat`, the
 * paged table (`mode=flat`). Lenient like `page`: any other value is the default.
 */
export const MODE_PARAM = 'mode';

export const LIST_MODES = ['tree', 'flat'] as const;

export type ListMode = (typeof LIST_MODES)[number];

/** The option of the assignee filter that stands for `unassigned=true` (a UUID can never look like this). */
export const UNASSIGNED_OPTION = 'unassigned';

/** Contract `TaskSort` fields, in the order the sort control offers them. */
export const LIST_SORT_FIELDS = ['createdAt', 'updatedAt', 'title', 'status', 'priority', 'startDate', 'dueDate'] as const;

export type ListSortField = (typeof LIST_SORT_FIELDS)[number];

export const SORT_DIRECTIONS = ['asc', 'desc'] as const;

export type SortDirection = (typeof SORT_DIRECTIONS)[number];

export interface SortKey {
  field: ListSortField;
  direction: SortDirection;
}

/** The server's default order of `listTasks` (contract `TaskSort` default `createdAt,desc`). */
export const DEFAULT_LIST_SORT: readonly SortKey[] = [{ field: 'createdAt', direction: 'desc' }];

const UUID = /^[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}$/i;
const SORT_ITEM = /^([A-Za-z]+)(?:,(asc|desc))?$/;

function isPriority(value: string): value is Priority {
  return PRIORITIES.some((priority) => priority === value);
}

function isListSortField(value: string): value is ListSortField {
  return LIST_SORT_FIELDS.some((field) => field === value);
}

/** Collects which parameters were wrong while the values are read. */
class Reader {
  readonly invalid: CheckedParam[] = [];
  private readonly search: URLSearchParams;

  constructor(search: URLSearchParams) {
    this.search = search;
  }

  private flag(name: CheckedParam): void {
    if (!this.invalid.includes(name)) {
      this.invalid.push(name);
    }
  }

  /** A repeated UUID filter, merged; more values than the contract allows, or one that is not a UUID, is wrong. */
  ids(name: 'statusId' | 'assigneeId', max: number): string[] {
    const raw = this.search.getAll(name);
    if (raw.some((value) => !UUID.test(value)) || raw.length > max) {
      this.flag(name);
    }
    return [...new Set(raw.filter((value) => UUID.test(value)).map((value) => value.toLowerCase()))];
  }

  priorities(): Priority[] {
    const raw = this.search.getAll('priority');
    if (raw.some((value) => !isPriority(value)) || raw.length > LIMITS.priorityFilterMax) {
      this.flag('priority');
    }
    return PRIORITIES.filter((priority) => raw.includes(priority));
  }

  /** At most one value of a single-valued parameter. */
  private single(name: CheckedParam): string | null {
    const raw = this.search.getAll(name);
    if (raw.length > 1) {
      this.flag(name);
    }
    return raw[0] ?? null;
  }

  /**
   * A strict query boolean (D-069 P5-S-03): `true` or `false` only — an empty value is refused too. The same value
   * repeated is merged (D-068, WBS-12 R3); two different ones are wrong.
   */
  private strictBoolean(name: 'unassigned' | 'leafOnly'): boolean {
    const values = [...new Set(this.search.getAll(name))];
    if (values.length > 1 || values.some((value) => value !== 'true' && value !== 'false')) {
      this.flag(name);
    }
    return values[0] === 'true';
  }

  unassigned(): boolean {
    return this.strictBoolean('unassigned');
  }

  leafOnly(): boolean {
    return this.strictBoolean('leafOnly');
  }

  /**
   * `rootTaskId`: one task ID. The same ID repeated is merged (D-068); two different ones, or anything that is not a
   * UUID — an empty value included, which the server refuses (contract `TaskRootTaskIdQuery`) — is wrong.
   */
  rootTaskId(): string | null {
    const raw = this.search.getAll('rootTaskId');
    const ids = [...new Set(raw.map((value) => value.toLowerCase()))];
    if (raw.some((value) => !UUID.test(value)) || ids.length > 1) {
      this.flag('rootTaskId');
      return null;
    }
    return ids[0] ?? null;
  }

  /**
   * A real `YYYY-MM-DD` date in the range the server stores (D-063). A date before 1000-01-01 is refused by the server
   * as `OUT_OF_RANGE` (D-086), so it is named like a malformed one and not sent.
   */
  date(name: 'dueAfter' | 'dueBefore'): string | null {
    const value = this.single(name);
    if (value === null || value === '') {
      return null;
    }
    if (!isIsoDate(value) || !isDateInRange(value)) {
      this.flag(name);
      return null;
    }
    return value;
  }

  /** `q`: an empty value means no search (the contract needs at least one character). */
  query(): string | null {
    const value = this.single('q');
    if (value === null || value === '') {
      return null;
    }
    if (codePointLength(value) > LIMITS.searchQueryMax) {
      this.flag('q');
    }
    return value;
  }

  /**
   * `sort=field[,asc|desc]`, at most three items (counted as sent, like the server). The same field again changes
   * nothing — the first one decides, as on the server — so it is dropped.
   */
  sort(): SortKey[] {
    const raw = this.search.getAll(SORT_PARAM);
    const keys: SortKey[] = [];
    if (raw.length > LIMITS.sortKeysMax) {
      this.flag('sort');
    }
    for (const item of raw) {
      const [, field = '', direction] = SORT_ITEM.exec(item) ?? [];
      if (!isListSortField(field)) {
        this.flag('sort');
        continue;
      }
      if (!keys.some((key) => key.field === field)) {
        keys.push({ field, direction: direction === 'desc' ? 'desc' : 'asc' });
      }
    }
    return keys;
  }

  filters(): TaskViewFilters {
    return {
      ...NO_VIEW_FILTERS,
      assigneeIds: this.ids('assigneeId', LIMITS.assigneeFilterMax),
      unassigned: this.unassigned(),
      priorities: this.priorities(),
      q: this.query(),
      rootTaskId: this.rootTaskId(),
      leafOnly: this.leafOnly(),
    };
  }
}

export function sortItem({ field, direction }: SortKey): string {
  return `${field},${direction}`;
}

function sameSort(keys: readonly SortKey[], other: readonly SortKey[]): boolean {
  return (
    keys.length === other.length &&
    keys.every((key, index) => key.field === other[index]?.field && key.direction === other[index]?.direction)
  );
}

export interface ListSearch {
  /** Tree (default) or flat table — the archived view is always the flat table (`getTaskTree` has no `archived`). */
  mode: ListMode;
  /** What `listTasks` is asked for (`page` 0-based). Only to be sent while `invalid` is empty. */
  params: TaskListParams;
  /** What `getTaskTree` is asked for in tree mode: the same filters, without sort, page and `archived`. */
  treeParams: TaskTreeParams;
  /** The order as the sort control shows it: the URL's keys, or the server default. */
  sortKeys: readonly SortKey[];
  /** The custom field columns asked for, by `fieldKey` (unknown keys are ignored by the table). */
  columns: readonly string[];
  /** Parameters whose URL value the server would refuse — the list is not requested then. */
  invalid: readonly CheckedParam[];
}

/** The list view's state (SCR-09): filters, archived view, sort, page (1-based in the URL — D-053) and columns. */
export function readListSearch(search: URLSearchParams): ListSearch {
  const reader = new Reader(search);
  const filters = reader.filters();
  const statusIds = reader.ids('statusId', LIMITS.statusFilterMax);
  const dueAfter = reader.date('dueAfter');
  const dueBefore = reader.date('dueBefore');
  const sort = reader.sort();
  const archived = readArchived(search);
  return {
    mode: archived ? 'flat' : readMode(search),
    treeParams: { ...filters, statusIds, dueAfter, dueBefore },
    params: taskListParams({
      ...filters,
      archived,
      statusIds,
      dueAfter,
      dueBefore,
      sort: sort.map(sortItem),
      page: readPage(search) - 1,
    }),
    sortKeys: sort.length > 0 ? sort : DEFAULT_LIST_SORT,
    columns: [...new Set(search.getAll(COLUMN_PARAM))],
    invalid: reader.invalid,
  };
}

/** The layout asked for in the URL: `mode=flat`, or the tree for anything else (lenient, like `page`). */
export function readMode(search: URLSearchParams): ListMode {
  return search.get(MODE_PARAM) === 'flat' ? 'flat' : 'tree';
}

/** Another layout: the tree (the default) leaves no parameter; the page starts again, filters stay. */
export function withMode(search: URLSearchParams, mode: ListMode): URLSearchParams {
  return withValues(withoutParams(search, [PAGE_PARAM]), MODE_PARAM, mode === 'flat' ? ['flat'] : []);
}

export interface BoardSearch {
  /** What `getBoard` is asked for — in the FR-065 default column order. */
  params: BoardParams;
  invalid: readonly CheckedParam[];
}

/** The board's filters (FR-066): assignee (with "unassigned"), priority and title search, as in the list. */
export function readBoardSearch(search: URLSearchParams): BoardSearch {
  const reader = new Reader(search);
  return { params: { ...reader.filters(), sort: [] }, invalid: reader.invalid };
}

/** Whether any filter narrows the tasks (the archived view and the sort do not). */
export function hasFilters(search: URLSearchParams): boolean {
  return FILTER_PARAMS.some((name) => search.getAll(name).some((value) => value !== '' && value !== 'false'));
}

/** Without filters, from the first page; the archived view, the order and the columns stay. */
export function clearFilters(search: URLSearchParams): URLSearchParams {
  return withoutParams(search, [...FILTER_PARAMS, PAGE_PARAM]);
}

/** Without the parameters that were wrong (and from the first page) — "restore the defaults" for them. */
export function withoutInvalid(search: URLSearchParams, invalid: readonly CheckedParam[]): URLSearchParams {
  return withoutParams(search, [...invalid, PAGE_PARAM]);
}

/** A changed filter shows its results from the first page. */
export function withFilter(search: URLSearchParams, name: FilterParam, values: readonly string[]): URLSearchParams {
  return withoutParams(withValues(search, name, values), [PAGE_PARAM]);
}

/** The assignee filter's values as one choice list: "unassigned" first, then the assignees (one dimension — FR-082). */
export function assigneeChoice(filters: Pick<TaskViewFilters, 'assigneeIds' | 'unassigned'>): string[] {
  return [...(filters.unassigned ? [UNASSIGNED_OPTION] : []), ...filters.assigneeIds];
}

export function withAssigneeChoice(search: URLSearchParams, choice: readonly string[]): URLSearchParams {
  const ids = choice.filter((value) => value !== UNASSIGNED_OPTION);
  const unassigned = choice.includes(UNASSIGNED_OPTION);
  return withFilter(withFilter(search, 'assigneeId', ids), 'unassigned', unassigned ? ['true'] : []);
}

/** The order in the URL; the server default is left out, so the address stays short and canonical. */
export function withSort(search: URLSearchParams, keys: readonly SortKey[]): URLSearchParams {
  const items = sameSort(keys, DEFAULT_LIST_SORT) ? [] : keys.map(sortItem);
  return withoutParams(withValues(search, SORT_PARAM, items), [PAGE_PARAM]);
}

/**
 * The archived view is its own list: filters stay, the page starts again — except the top-level node, which only
 * active tasks have (D-131: `rootTaskId` with `archived=true` is always empty), so it is dropped on the way in.
 */
export function withArchived(search: URLSearchParams, archived: boolean): URLSearchParams {
  const dropped = archived ? [PAGE_PARAM, 'rootTaskId'] : [PAGE_PARAM];
  return withValues(withoutParams(search, dropped), ARCHIVED_PARAM, archived ? ['true'] : []);
}

export function withColumns(search: URLSearchParams, fieldKeys: readonly string[]): URLSearchParams {
  return withValues(search, COLUMN_PARAM, fieldKeys);
}

/** The custom field columns to show: the requested keys that name an active field, in the fields' own order. */
export function shownColumns(
  definitions: readonly CustomFieldDefinition[],
  requested: readonly string[],
): CustomFieldDefinition[] {
  return definitions.filter((definition) => requested.includes(definition.fieldKey));
}

/** The shared filters as URL parameters — e.g. to open the list with the board's filters (FR-067). */
export function viewFilterSearch(filters: TaskViewFilters): URLSearchParams {
  let search = new URLSearchParams();
  search = withValues(search, 'assigneeId', filters.assigneeIds);
  search = withValues(search, 'unassigned', filters.unassigned ? ['true'] : []);
  search = withValues(search, 'priority', filters.priorities);
  search = withValues(search, 'q', filters.q ? [filters.q] : []);
  search = withValues(search, 'rootTaskId', filters.rootTaskId ? [filters.rootTaskId] : []);
  search = withValues(search, 'leafOnly', filters.leafOnly ? ['true'] : []);
  return search;
}

/**
 * The parameters a 400 from the server names (`fieldErrors[].field` is the query parameter, e.g. `sort` or
 * `statusId`). Unknown or missing names mean the whole state is suspect: every checked parameter is returned.
 */
export function invalidFromFieldErrors(fields: readonly (string | null)[]): CheckedParam[] {
  const checked: readonly CheckedParam[] = [...FILTER_PARAMS, 'sort'];
  const named = checked.filter((name) =>
    fields.some((field) => field !== null && (field === name || field.startsWith(`${name}[`) || field.startsWith(`${name}.`))),
  );
  return named.length > 0 ? named : [...checked];
}
