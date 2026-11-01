/**
 * Helpers for list state kept in the URL (CLAUDE.md §4: filters and pages are URL state). Pages are 1-based in the URL
 * and 0-based in the API (D-053).
 */

export const PAGE_PARAM = 'page';
export const ARCHIVED_PARAM = 'archived';

/**
 * `?page=` (or another page parameter, e.g. `commentPage` on a screen with two paged lists) as a 1-based page;
 * anything else (missing, `0`, `abc`, `1.5`) is page 1.
 */
export function readPage(searchParams: URLSearchParams, name: string = PAGE_PARAM): number {
  const page = Number(searchParams.get(name));
  return Number.isInteger(page) && page >= 1 ? page : 1;
}

/** `?archived=true` switches a list to archived items only (contract `archived`); any other value is "active". */
export function readArchived(searchParams: URLSearchParams): boolean {
  return searchParams.get(ARCHIVED_PARAM) === 'true';
}

/** A copy of `current` with `key` set, or removed when `value` is `null` (keeps URLs short and canonical). */
export function withParam(current: URLSearchParams, key: string, value: string | null): URLSearchParams {
  const next = new URLSearchParams(current);
  if (value === null) {
    next.delete(key);
  } else {
    next.set(key, value);
  }
  return next;
}

/**
 * A copy of `current` with a repeated parameter (`key=a&key=b`, the contract's `explode: true` form) set to `values`
 * in their order, or removed when there are none.
 */
export function withValues(current: URLSearchParams, key: string, values: readonly string[]): URLSearchParams {
  const next = new URLSearchParams(current);
  next.delete(key);
  for (const value of values) {
    next.append(key, value);
  }
  return next;
}

/** A copy of `current` without these parameters. */
export function withoutParams(current: URLSearchParams, keys: readonly string[]): URLSearchParams {
  const next = new URLSearchParams(current);
  for (const key of keys) {
    next.delete(key);
  }
  return next;
}
