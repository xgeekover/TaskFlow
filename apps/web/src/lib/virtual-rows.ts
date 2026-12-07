/**
 * Vertical virtualisation of fixed-height rows (D-132 — no package): which rows to render for a scroll position, and
 * the gaps that stand in for the rows that are not rendered, so the scroll height stays that of every row. Rows the
 * caller must keep (the one that holds the focus, say) are rendered wherever they are, with a gap on either side.
 * Generic: nothing here knows about tasks.
 */

/** Rows rendered above and below the visible ones, so a short scroll or an arrow key needs no new rows at once. */
export const OVERSCAN_ROWS = 8;

export interface VirtualRowsInput {
  scrollTop: number;
  /** The visible height of the rows (0 while not measured — `fallbackHeight` then). */
  viewportHeight: number;
  count: number;
  rowHeight: number;
  /** Used while the viewport has no height yet (not laid out, or a test DOM). */
  fallbackHeight?: number;
  overscan?: number;
  /** Indexes rendered even outside the window (e.g. the focused row — unmounting it would lose the focus). */
  keep?: readonly number[];
}

export type VirtualItem = { kind: 'row'; index: number } | { kind: 'gap'; key: string; size: number };

/** The first and last index of the window (both included); `last < first` when there are no rows. */
export function rowWindow({
  scrollTop,
  viewportHeight,
  count,
  rowHeight,
  fallbackHeight = 640,
  overscan = OVERSCAN_ROWS,
}: VirtualRowsInput): { first: number; last: number } {
  const height = viewportHeight > 0 ? viewportHeight : fallbackHeight;
  const top = Math.max(0, scrollTop);
  const first = Math.max(0, Math.floor(top / rowHeight) - overscan);
  const last = Math.min(count - 1, Math.ceil((top + height) / rowHeight) + overscan);
  return { first: Math.min(first, Math.max(0, count - 1)), last };
}

/**
 * The rows to render, top to bottom, with a gap item for every run of rows left out (its `size` in pixels). An empty
 * list when there are no rows.
 */
export function virtualRows(input: VirtualRowsInput): VirtualItem[] {
  const { count, rowHeight, keep = [] } = input;
  if (count <= 0) {
    return [];
  }
  const { first, last } = rowWindow(input);
  const indexes = new Set<number>();
  for (let index = first; index <= last; index += 1) {
    indexes.add(index);
  }
  for (const index of keep) {
    if (Number.isInteger(index) && index >= 0 && index < count) {
      indexes.add(index);
    }
  }
  const sorted = [...indexes].sort((a, b) => a - b);
  const items: VirtualItem[] = [];
  let next = 0;
  for (const index of sorted) {
    if (index > next) {
      items.push({ kind: 'gap', key: `gap-${next}`, size: (index - next) * rowHeight });
    }
    items.push({ kind: 'row', index });
    next = index + 1;
  }
  if (next < count) {
    items.push({ kind: 'gap', key: `gap-${next}`, size: (count - next) * rowHeight });
  }
  return items;
}

/**
 * The scroll position that shows row `index` whole, moving as little as possible (unchanged when it is visible).
 * `stickyTop` is the height covering the top of the viewport (a sticky header row).
 */
export function revealScrollTop(
  index: number,
  rowHeight: number,
  scrollTop: number,
  viewportHeight: number,
  stickyTop = 0,
): number {
  const top = index * rowHeight;
  const bottom = top + rowHeight;
  const visible = Math.max(rowHeight, viewportHeight - stickyTop);
  if (top < scrollTop) {
    return top;
  }
  if (bottom > scrollTop + visible) {
    return bottom - visible;
  }
  return scrollTop;
}
