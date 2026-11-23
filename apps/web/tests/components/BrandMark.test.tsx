import { render } from '@testing-library/react';
import { describe, expect, it } from 'vitest';

import { AppProviders } from '@/app/providers/AppProviders';
import { BrandMark, type BrandMarkSize } from '@/components/BrandMark';

/** D-122: the TaskFlow mark — three rounded gantt bars stepping down to the right, the last in `--tf-brand`. */

function renderMark(size: BrandMarkSize = 56) {
  const { container } = render(
    <AppProviders env="test">
      <BrandMark size={size} />
    </AppProviders>,
  );
  const svg = container.querySelector('svg');
  if (!svg) {
    throw new Error('BrandMark rendered no svg');
  }
  return { container, svg };
}

/** The bars' geometry as the svg states it. */
function bars(svg: SVGSVGElement) {
  return [...svg.querySelectorAll('rect')].map((rect) =>
    ['x', 'y', 'width', 'height', 'rx'].map((name) => rect.getAttribute(name)),
  );
}

describe('BrandMark', () => {
  it('is a decorative 32×32 svg: hidden from assistive technology and never a Tab stop', () => {
    const { svg } = renderMark();

    expect(svg).toHaveAttribute('aria-hidden', 'true');
    expect(svg).toHaveAttribute('focusable', 'false');
    expect(svg).toHaveAttribute('viewBox', '0 0 32 32');
    expect(svg).not.toHaveAttribute('role');
    expect(svg).not.toHaveAttribute('tabindex');
  });

  it('draws exactly three bars of 14×6 with round ends, each 6 px right of and 8 px below the one before', () => {
    const { svg } = renderMark();

    expect(svg.children).toHaveLength(3);
    expect(bars(svg)).toEqual([
      ['3', '5', '14', '6', '3'],
      ['9', '13', '14', '6', '3'],
      ['15', '21', '14', '6', '3'],
    ]);
  });

  it('paints the first two bars in the text colour pinned on the svg and the last in --tf-brand', () => {
    const { svg } = renderMark();
    const [first, second, brand] = [...svg.querySelectorAll('rect')];

    expect(first).toHaveAttribute('fill', 'currentColor');
    expect(second).toHaveAttribute('fill', 'currentColor');
    // The svg's own colour, so a link around the mark (the anchor colour) does not tint the two neutral bars.
    expect(svg.getAttribute('style')).toMatch(/(^|;\s*)color:\s*var\(--mantine-color-text\)/);
    // An inline style declaration: var() in a CSS declaration resolves in every engine (E2E-14 checks the computed
    // colour in Chromium; jsdom cannot resolve var()).
    expect(brand).not.toHaveAttribute('fill');
    expect(brand?.getAttribute('style')).toMatch(/^fill:\s*var\(--tf-brand\);?$/);
  });

  it('has no id, gradient, <defs> or <use>, so it can appear more than once on a page', () => {
    const { container, svg } = renderMark();
    renderMark({ base: 22, sm: 26 });

    expect(svg.querySelectorAll('[id]')).toHaveLength(0);
    expect(svg).not.toHaveAttribute('id');
    expect(svg.querySelectorAll('linearGradient, radialGradient, defs, use, path')).toHaveLength(0);
    expect(document.body.querySelectorAll('svg [id], svg[id]')).toHaveLength(0);
    expect(container.querySelectorAll('svg')).toHaveLength(1);
  });

  it.each([16, 56])('is %i px wide and high for size %i', (size) => {
    const { svg } = renderMark(size);

    expect(svg).toHaveAttribute('width', String(size));
    expect(svg).toHaveAttribute('height', String(size));
  });

  it('takes one size below Mantine sm (48em) and another from sm up, through a class and its media query', () => {
    const { container, svg } = renderMark({ base: 22, sm: 26 });

    // No fixed svg size: the rule below sets it, so the media query can change it.
    expect(svg).not.toHaveAttribute('width');
    expect(svg).not.toHaveAttribute('height');
    const rules = [...container.querySelectorAll('style')].map((style) => style.textContent).join('\n');
    const selector = [...svg.classList].find((name) => rules.includes(`.${name}`));
    expect(selector).toBeDefined();
    // Mantine writes px as rem: 22 px = 1.375rem, 26 px = 1.625rem.
    const base = new RegExp(`\\.${selector}\\s*\\{[^}]*width:\\s*calc\\(1\\.375rem[^}]*height:\\s*calc\\(1\\.375rem`);
    const fromSm = new RegExp(
      `@media\\s*\\(min-width:\\s*48em\\)\\s*\\{\\s*\\.${selector}\\s*\\{[^}]*width:\\s*calc\\(1\\.625rem[^}]*height:\\s*calc\\(1\\.625rem`,
    );
    expect(rules).toMatch(base);
    expect(rules).toMatch(fromSm);
  });
});
