import type { SVGProps } from 'react';

interface MilestoneIconProps extends Omit<SVGProps<SVGSVGElement>, 'children'> {
  size?: number;
}

/**
 * A milestone's diamond (FR-126). Decorative like the shared icons in `components/icons`: always hidden from assistive
 * technology, next to the milestone's name.
 */
export function MilestoneIcon({ size = 14, ...props }: MilestoneIconProps) {
  return (
    <svg
      xmlns="http://www.w3.org/2000/svg"
      width={size}
      height={size}
      viewBox="0 0 24 24"
      fill="currentColor"
      aria-hidden="true"
      focusable="false"
      {...props}
    >
      <path d="M12 2.5 21.5 12 12 21.5 2.5 12z" />
    </svg>
  );
}
