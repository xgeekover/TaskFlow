import { describe, expect, it } from 'vitest';

import { revealScrollTop, rowWindow, virtualRows } from '@/lib/virtual-rows';

const base = { rowHeight: 40, overscan: 2 };

describe('virtual rows (D-132 — no package)', () => {
  it('renders the visible rows with overscan, and gaps the size of the rows left out', () => {
    // 400 px from 800: rows 20..30 visible, 18..32 with overscan.
    const items = virtualRows({ ...base, scrollTop: 800, viewportHeight: 400, count: 100 });
    expect(items[0]).toEqual({ kind: 'gap', key: 'gap-0', size: 18 * 40 });
    expect(items.filter((item) => item.kind === 'row').map((item) => item.index)).toEqual(
      Array.from({ length: 15 }, (_, index) => 18 + index),
    );
    expect(items.at(-1)).toEqual({ kind: 'gap', key: 'gap-33', size: 67 * 40 });
    const total = items.reduce((sum, item) => sum + (item.kind === 'gap' ? item.size : 40), 0);
    expect(total).toBe(100 * 40);
  });

  it('keeps rows outside the window (the focused one) with a gap on either side', () => {
    const items = virtualRows({ ...base, scrollTop: 0, viewportHeight: 80, count: 50, keep: [40, -1, 99] });
    expect(items.map((item) => (item.kind === 'row' ? item.index : `gap ${item.size / 40}`))).toEqual([
      0,
      1,
      2,
      3,
      4,
      'gap 35',
      40,
      'gap 9',
    ]);
  });

  it('uses the fallback height before the viewport is measured, and renders nothing for no rows', () => {
    expect(rowWindow({ ...base, scrollTop: 0, viewportHeight: 0, count: 100, fallbackHeight: 200 })).toEqual({
      first: 0,
      last: 7,
    });
    expect(virtualRows({ ...base, scrollTop: 0, viewportHeight: 400, count: 0 })).toEqual([]);
    // Fewer rows than the window: all of them, no gaps.
    expect(virtualRows({ ...base, scrollTop: 0, viewportHeight: 400, count: 3 })).toEqual([
      { kind: 'row', index: 0 },
      { kind: 'row', index: 1 },
      { kind: 'row', index: 2 },
    ]);
  });

  it('scrolls as little as possible to show a row whole, below a sticky header', () => {
    // Visible rows area: 200 - 40 header = 160 px.
    expect(revealScrollTop(5, 40, 0, 200, 40)).toBe(80);
    expect(revealScrollTop(2, 40, 0, 200, 40)).toBe(0);
    expect(revealScrollTop(1, 40, 120, 200, 40)).toBe(40);
    expect(revealScrollTop(3, 40, 120, 200, 40)).toBe(120);
  });
});
