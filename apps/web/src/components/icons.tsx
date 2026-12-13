import type { ReactNode, SVGProps } from 'react';

interface IconProps extends Omit<SVGProps<SVGSVGElement>, 'children'> {
  size?: number;
}

/** Decorative stroke icon: always hidden from assistive technology, so the control around it must carry the label. */
function StrokeIcon({ size = 18, children, ...props }: IconProps & { children: ReactNode }) {
  return (
    <svg
      xmlns="http://www.w3.org/2000/svg"
      width={size}
      height={size}
      viewBox="0 0 24 24"
      fill="none"
      stroke="currentColor"
      strokeWidth={2}
      strokeLinecap="round"
      strokeLinejoin="round"
      aria-hidden="true"
      focusable="false"
      {...props}
    >
      {children}
    </svg>
  );
}

export function BellIcon(props: IconProps) {
  return (
    <StrokeIcon {...props}>
      <path d="M6 16v-5a6 6 0 1 1 12 0v5l2 2H4z" />
      <path d="M10 20a2 2 0 0 0 4 0" />
    </StrokeIcon>
  );
}

export function UserIcon(props: IconProps) {
  return (
    <StrokeIcon {...props}>
      <circle cx="12" cy="8" r="4" />
      <path d="M4 20a8 8 0 0 1 16 0" />
    </StrokeIcon>
  );
}

export function TeamIcon(props: IconProps) {
  return (
    <StrokeIcon {...props}>
      <circle cx="9" cy="8" r="3.5" />
      <path d="M2.5 20a6.5 6.5 0 0 1 13 0" />
      <path d="M16 4.5a3.5 3.5 0 0 1 0 7" />
      <path d="M18 14a6.5 6.5 0 0 1 3.5 6" />
    </StrokeIcon>
  );
}

export function AlertIcon(props: IconProps) {
  return (
    <StrokeIcon {...props}>
      <circle cx="12" cy="12" r="9" />
      <path d="M12 7.5v5.5" />
      <path d="M12 16.5h.01" />
    </StrokeIcon>
  );
}

export function InfoIcon(props: IconProps) {
  return (
    <StrokeIcon {...props}>
      <circle cx="12" cy="12" r="9" />
      <path d="M12 11v5.5" />
      <path d="M12 7.5h.01" />
    </StrokeIcon>
  );
}

/* Colour-scheme settings (`ColorSchemeMenu`, D-121): the header's theme button shows the current one. */

/** The dark scheme (a crescent moon). */
export function MoonIcon(props: IconProps) {
  return (
    <StrokeIcon {...props}>
      <path d="M20 14.5A8 8 0 1 1 9.5 4a6.5 6.5 0 0 0 10.5 10.5z" />
    </StrokeIcon>
  );
}

/** The light scheme (a sun). */
export function SunIcon(props: IconProps) {
  return (
    <StrokeIcon {...props}>
      <circle cx="12" cy="12" r="4" />
      <path d="M12 2.5v2M12 19.5v2M2.5 12h2M19.5 12h2M5.3 5.3l1.4 1.4M17.3 17.3l1.4 1.4M5.3 18.7l1.4-1.4M17.3 6.7l1.4-1.4" />
    </StrokeIcon>
  );
}

/** The operating system's scheme (a monitor). */
export function MonitorIcon(props: IconProps) {
  return (
    <StrokeIcon {...props}>
      <rect x="3" y="4" width="18" height="12" rx="1.5" />
      <path d="M8.5 20h7" />
      <path d="M12 16v4" />
    </StrokeIcon>
  );
}

/* Status categories: each has its own shape, so they are told apart without colour (NFR-084). */

export function NotStartedIcon(props: IconProps) {
  return (
    <StrokeIcon {...props}>
      <circle cx="12" cy="12" r="8" strokeDasharray="3 2.5" />
    </StrokeIcon>
  );
}

export function InProgressIcon(props: IconProps) {
  return (
    <StrokeIcon {...props}>
      <circle cx="12" cy="12" r="8" />
      <path d="M12 4a8 8 0 0 1 0 16z" fill="currentColor" />
    </StrokeIcon>
  );
}

export function DoneIcon(props: IconProps) {
  return (
    <StrokeIcon {...props}>
      <circle cx="12" cy="12" r="8" />
      <path d="m8.5 12.5 2.5 2.5 4.5-5" />
    </StrokeIcon>
  );
}

export function CancelledIcon(props: IconProps) {
  return (
    <StrokeIcon {...props}>
      <circle cx="12" cy="12" r="8" />
      <path d="m9.5 9.5 5 5" />
      <path d="m14.5 9.5-5 5" />
    </StrokeIcon>
  );
}

/* Priorities: arrow direction and count carry the level next to the text. */

export function PriorityNoneIcon(props: IconProps) {
  return (
    <StrokeIcon {...props}>
      <path d="M7 12h10" />
    </StrokeIcon>
  );
}

export function PriorityLowIcon(props: IconProps) {
  return (
    <StrokeIcon {...props}>
      <path d="m7 10 5 5 5-5" />
    </StrokeIcon>
  );
}

export function PriorityMediumIcon(props: IconProps) {
  return (
    <StrokeIcon {...props}>
      <path d="M7 9.5h10" />
      <path d="M7 14.5h10" />
    </StrokeIcon>
  );
}

export function PriorityHighIcon(props: IconProps) {
  return (
    <StrokeIcon {...props}>
      <path d="m7 14 5-5 5 5" />
    </StrokeIcon>
  );
}

export function PriorityUrgentIcon(props: IconProps) {
  return (
    <StrokeIcon {...props}>
      <path d="m7 12 5-5 5 5" />
      <path d="m7 17 5-5 5 5" />
    </StrokeIcon>
  );
}

export function ArchiveIcon(props: IconProps) {
  return (
    <StrokeIcon {...props}>
      <rect x="3.5" y="4.5" width="17" height="4" rx="1" />
      <path d="M5 8.5v10a1 1 0 0 0 1 1h12a1 1 0 0 0 1-1v-10" />
      <path d="M10 12.5h4" />
    </StrokeIcon>
  );
}

export function ClockIcon(props: IconProps) {
  return (
    <StrokeIcon {...props}>
      <circle cx="12" cy="12" r="9" />
      <path d="M12 7.5V12l3 2" />
    </StrokeIcon>
  );
}

export function StarIcon(props: IconProps) {
  return (
    <StrokeIcon {...props}>
      <path d="m12 4 2.4 4.9 5.4.8-3.9 3.8.9 5.4L12 16.4l-4.8 2.5.9-5.4-3.9-3.8 5.4-.8z" />
    </StrokeIcon>
  );
}

export function LockIcon(props: IconProps) {
  return (
    <StrokeIcon {...props}>
      <rect x="5" y="10.5" width="14" height="9.5" rx="1.5" />
      <path d="M8 10.5V8a4 4 0 0 1 8 0v2.5" />
    </StrokeIcon>
  );
}

export function SubtaskIcon(props: IconProps) {
  return (
    <StrokeIcon {...props}>
      <path d="M6 5v8a3 3 0 0 0 3 3h9" />
      <path d="m15 13 3 3-3 3" />
    </StrokeIcon>
  );
}

/** "Not allowed" (a move the transition rules forbid — FR-068): a circle struck through, always shown with its text. */
export function BlockedIcon(props: IconProps) {
  return (
    <StrokeIcon {...props}>
      <circle cx="12" cy="12" r="9" />
      <path d="m5.6 5.6 12.8 12.8" />
    </StrokeIcon>
  );
}

export function ChevronDownIcon(props: IconProps) {
  return (
    <StrokeIcon {...props}>
      <path d="m6 9 6 6 6-6" />
    </StrokeIcon>
  );
}

export function CalendarIcon(props: IconProps) {
  return (
    <StrokeIcon {...props}>
      <rect x="4" y="5" width="16" height="15" rx="1.5" />
      <path d="M4 10h16" />
      <path d="M8.5 3v4" />
      <path d="M15.5 3v4" />
    </StrokeIcon>
  );
}

/** An attachment (paperclip) — next to "attach files" and file names, always with their text. */
export function PaperclipIcon(props: IconProps) {
  return (
    <StrokeIcon {...props}>
      <path d="m20 11.5-8.2 8.2a5 5 0 0 1-7.1-7.1l8.5-8.5a3.3 3.3 0 0 1 4.7 4.7l-8.5 8.5a1.7 1.7 0 0 1-2.4-2.4l7.8-7.8" />
    </StrokeIcon>
  );
}

/** "More actions" (three dots in a row) — the wiki tree's per-page actions menu button. */
export function MoreIcon(props: IconProps) {
  return (
    <StrokeIcon {...props}>
      <circle cx="5" cy="12" r="1" />
      <circle cx="12" cy="12" r="1" />
      <circle cx="19" cy="12" r="1" />
    </StrokeIcon>
  );
}

/** "Add" (a plus) — the wiki tree's per-row "add a child page" button and its "New page" button. */
export function PlusIcon(props: IconProps) {
  return (
    <StrokeIcon {...props}>
      <path d="M12 5v14" />
      <path d="M5 12h14" />
    </StrokeIcon>
  );
}

/** A tick — the wiki tree's inline title form: "Save". */
export function CheckIcon(props: IconProps) {
  return (
    <StrokeIcon {...props}>
      <path d="m5 12.5 4.5 4.5L19 7.5" />
    </StrokeIcon>
  );
}

/** A cross — the wiki tree's inline title form: "Cancel". */
export function CloseIcon(props: IconProps) {
  return (
    <StrokeIcon {...props}>
      <path d="M6 6l12 12" />
      <path d="M18 6 6 18" />
    </StrokeIcon>
  );
}

/** A magnifier — the wiki tree's button that shows or hides its title filter. */
export function SearchIcon(props: IconProps) {
  return (
    <StrokeIcon {...props}>
      <circle cx="11" cy="11" r="7" />
      <path d="m20 20-3.5-3.5" />
    </StrokeIcon>
  );
}

/** Chevrons apart (one up, one down) — "expand all" in the wiki tree. */
export function ExpandAllIcon(props: IconProps) {
  return (
    <StrokeIcon {...props}>
      <path d="m7 15 5 5 5-5" />
      <path d="m7 9 5-5 5 5" />
    </StrokeIcon>
  );
}

/** Chevrons together (pointing at each other) — "collapse all" in the wiki tree. */
export function CollapseAllIcon(props: IconProps) {
  return (
    <StrokeIcon {...props}>
      <path d="m7 20 5-5 5 5" />
      <path d="m7 4 5 5 5-5" />
    </StrokeIcon>
  );
}

/**
 * A side panel with an arrow towards its edge (`folded` false — fold it) or away from it (`folded` true — unfold it): the
 * wiki tree panel's toggle. Drawn for left-to-right; the stylesheet mirrors it in right-to-left (`.tf-wiki-nav-toggle`).
 */
export function SidePanelIcon({ folded, ...props }: IconProps & { folded: boolean }) {
  return (
    <StrokeIcon {...props}>
      <rect x="3" y="3" width="18" height="18" rx="2" />
      <path d="M9 3v18" />
      {folded ? <path d="m14 9 3 3-3 3" /> : <path d="m16 15-3-3 3-3" />}
    </StrokeIcon>
  );
}
