/// <reference types="node" />
import { readFileSync } from 'node:fs';
import { dirname, resolve } from 'node:path';
import { fileURLToPath } from 'node:url';

import { DEFAULT_THEME } from '@mantine/core';
import { describe, expect, it } from 'vitest';

/**
 * D-122: the browser tab shows the TaskFlow mark as a tile — the light brand colour behind three white gantt bars — as
 * a static file (public/favicon.svg, linked from index.html). The tab's own background is unknown, so the tile keeps
 * its colour; this test pins it to the primary shade the app's `--tf-brand` uses in light and the bars to the approved
 * geometry, so a stray edit or a drift from the theme shows here.
 */

// Read from disk like tests/lib/limits.test.ts: files in public/ are served as they are, not imported.
const FAVICON_PATH = resolve(dirname(fileURLToPath(import.meta.url)), '../../public/favicon.svg');
const source = readFileSync(FAVICON_PATH, 'utf8');
const svg = new DOMParser().parseFromString(source, 'image/svg+xml').documentElement;

interface Geometry {
  x: number;
  y: number;
  width: number;
  height: number;
  rx: number;
}

/** The geometry of a rect as numbers (an attribute the file leaves out is 0, the SVG default). */
function geometry(rect: Element): Geometry {
  const value = (name: keyof Geometry) => Number(rect.getAttribute(name) ?? 0);
  return { x: value('x'), y: value('y'), width: value('width'), height: value('height'), rx: value('rx') };
}

describe('favicon.svg', () => {
  it('is a well-formed 32×32 svg', () => {
    expect(svg.querySelector('parsererror')).toBeNull();
    expect(svg.localName).toBe('svg');
    expect(svg.getAttribute('xmlns')).toBe('http://www.w3.org/2000/svg');
    expect(svg.getAttribute('viewBox')).toBe('0 0 32 32');
  });

  it('has one 32×32 tile with rounded corners (rx 7) in the light brand colour indigo.7', () => {
    const rects = [...svg.querySelectorAll('rect')];
    const tiles = rects.filter((rect) => rect.getAttribute('fill') !== '#fff');

    expect(tiles).toHaveLength(1);
    expect(rects[0]).toBe(tiles[0]);
    expect(geometry(tiles[0] as Element)).toEqual({ x: 0, y: 0, width: 32, height: 32, rx: 7 });
    expect(tiles[0]?.getAttribute('fill')?.toLowerCase()).toBe(DEFAULT_THEME.colors.indigo[7].toLowerCase());
    expect(tiles[0]?.getAttribute('fill')?.toLowerCase()).toBe('#4263eb');
  });

  it('draws exactly three white bars over the tile, stepping down to the right', () => {
    const bars = [...svg.querySelectorAll('rect')].filter((rect) => rect.getAttribute('fill') === '#fff').map(geometry);

    expect(bars).toEqual([
      { x: 6, y: 8, width: 12, height: 4.6, rx: 2.3 },
      { x: 10.5, y: 13.7, width: 12, height: 4.6, rx: 2.3 },
      { x: 15, y: 19.4, width: 11, height: 4.6, rx: 2.3 },
    ]);
    for (const [index, bar] of bars.entries()) {
      const previous = bars[index - 1];
      if (previous) {
        expect(bar.x).toBeGreaterThan(previous.x);
        expect(bar.y).toBeGreaterThan(previous.y);
      }
      // Each bar stays inside the tile.
      expect(bar.x + bar.width).toBeLessThanOrEqual(32);
      expect(bar.y + bar.height).toBeLessThanOrEqual(32);
    }
  });

  it('has no id, path, gradient, <defs> or <use> (the old check-mark path is gone)', () => {
    expect(svg.querySelectorAll('[id]')).toHaveLength(0);
    expect(svg.hasAttribute('id')).toBe(false);
    expect(svg.querySelectorAll('path, linearGradient, radialGradient, defs, use')).toHaveLength(0);
    expect(svg.querySelectorAll('*')).toHaveLength(4);
  });
});
