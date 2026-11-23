import { Box, type MantineSpacing, type StyleProp } from '@mantine/core';

/** A size in px, or one below Mantine's `sm` breakpoint (48em) and one from `sm` up. */
export type BrandMarkSize = number | { base: number; sm: number };

interface BrandMarkProps {
  /** Width and height (the mark is square). */
  size: BrandMarkSize;
  /** Space after the mark, before the text it stands next to. */
  me?: StyleProp<MantineSpacing>;
}

/**
 * The TaskFlow mark (D-122): three rounded gantt bars stepping down to the right. The first two bars take the body text
 * colour — pinned on the svg, so a link around it does not tint them — and the last one the brand colour `--tf-brand`
 * (theme.ts), which has at least 3:1 against every background the mark sits on (tests/app/theme.test.tsx).
 *
 * Decorative: hidden from assistive technology, so the link or heading around it keeps its own text as its name. No
 * `id`, gradient, `<defs>` or `<use>`, so the mark can appear more than once on a page.
 */
export function BrandMark({ size, me }: BrandMarkProps) {
  // A plain number is the svg's own size; base/sm values become Mantine style props (a class and its media query).
  const fixed = typeof size === 'number';

  return (
    <Box
      component="svg"
      xmlns="http://www.w3.org/2000/svg"
      viewBox="0 0 32 32"
      width={fixed ? size : undefined}
      height={fixed ? size : undefined}
      w={fixed ? undefined : size}
      h={fixed ? undefined : size}
      me={me}
      aria-hidden="true"
      focusable="false"
      style={{ color: 'var(--mantine-color-text)', flexShrink: 0 }}
    >
      <rect x={3} y={5} width={14} height={6} rx={3} fill="currentColor" />
      <rect x={9} y={13} width={14} height={6} rx={3} fill="currentColor" />
      <rect x={15} y={21} width={14} height={6} rx={3} style={{ fill: 'var(--tf-brand)' }} />
    </Box>
  );
}
