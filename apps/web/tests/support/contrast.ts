/**
 * WCAG 2.2 contrast ratio (https://www.w3.org/TR/WCAG22/#dfn-contrast-ratio) of two opaque sRGB colours — written out
 * here rather than taken from Mantine's colour helpers, so it is an independent oracle for the theme tests.
 */

/** SC 1.4.3 minimum for text below 18pt (14pt bold): every pair the theme tests check is body-size text. */
export const AA_NORMAL_TEXT = 4.5;

/** `#rgb` or `#rrggbb` → [r, g, b]. Anything else (named colours, `rgba()`, alpha) is refused, never guessed. */
export function parseHexColor(color: string): [number, number, number] {
  const match = /^#([0-9a-f]{3}|[0-9a-f]{6})$/i.exec(color.trim());
  const digits = match?.[1];
  if (!digits) {
    throw new Error(`not an opaque hex colour: ${color}`);
  }
  const full = digits.length === 3 ? [...digits].map((digit) => digit + digit).join('') : digits;
  return [0, 2, 4].map((offset) => Number.parseInt(full.slice(offset, offset + 2), 16)) as [number, number, number];
}

function linearChannel(value: number): number {
  const c = value / 255;
  return c <= 0.04045 ? c / 12.92 : ((c + 0.055) / 1.055) ** 2.4;
}

export function relativeLuminance(color: string): number {
  const [r, g, b] = parseHexColor(color);
  return 0.2126 * linearChannel(r) + 0.7152 * linearChannel(g) + 0.0722 * linearChannel(b);
}

/** From 1 (same colour) to 21 (black on white); the order of the two colours does not matter. */
export function contrastRatio(a: string, b: string): number {
  const [lighter, darker] = [relativeLuminance(a), relativeLuminance(b)].sort((x, y) => y - x) as [number, number];
  return (lighter + 0.05) / (darker + 0.05);
}

/** The ratio as axe-core reports it: cut (not rounded) to two decimals. */
export function axeReportedRatio(a: string, b: string): number {
  return Math.floor(contrastRatio(a, b) * 100) / 100;
}
