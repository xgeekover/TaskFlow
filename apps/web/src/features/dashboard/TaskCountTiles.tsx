import { Anchor, Group, Paper, SimpleGrid, Text } from '@mantine/core';
import type { ComponentType, ReactNode, SVGProps } from 'react';
import { useTranslation } from 'react-i18next';
import { type To, useHref, useLinkClickHandler } from 'react-router';

import { AlertIcon, CancelledIcon, ClockIcon, DoneIcon, InProgressIcon, NotStartedIcon } from '@/components/icons';
import { useFormatters } from '@/features/account/use-formatters';
import type { TaskCounts } from '@/features/projects/api';

type CountField = Exclude<keyof TaskCounts, 'progress'>;

/**
 * The counts that lead to a list (AC-267, D-085): my overdue and my due-soon tasks. The category counts (not started,
 * in progress, done, cancelled) and the total are numbers only.
 */
export type LinkedCountField = Extract<CountField, 'overdue' | 'dueSoon'>;

/** Where a linked count leads. */
export interface CountLinkTarget {
  /** The address that shows the list — the link's `href`, so a new tab or a copied link shows the same list. */
  to: To;
  /** Called once the router has followed the link in this tab (not for a new tab or window): the list takes the focus. */
  onFollow: () => void;
}

export type CountLinks = Partial<Record<LinkedCountField, CountLinkTarget>>;

function isLinked(field: CountField): field is LinkedCountField {
  return field === 'overdue' || field === 'dueSoon';
}

interface Tile {
  field: CountField;
  Icon?: ComponentType<SVGProps<SVGSVGElement> & { size?: number }>;
  /** A tint for the icon only — a second cue next to the label, never the only one (NFR-084). */
  tint?: string;
}

/** Every number of `TaskCounts`, in the order the contract lists them; done and cancelled apart (D-015). */
const TILES: readonly Tile[] = [
  { field: 'total' },
  { field: 'notStarted', Icon: NotStartedIcon },
  { field: 'inProgress', Icon: InProgressIcon },
  { field: 'done', Icon: DoneIcon },
  { field: 'cancelled', Icon: CancelledIcon },
  { field: 'overdue', Icon: AlertIcon, tint: 'var(--mantine-color-red-9)' },
  { field: 'dueSoon', Icon: ClockIcon, tint: 'var(--mantine-color-orange-9)' },
];

interface CountLinkProps extends CountLinkTarget {
  /** The accessible name: the tile's label and the number, then where the link leads. */
  name: string;
  /** The number exactly as the tile shows it. */
  children: ReactNode;
}

/**
 * A count that opens its list (AC-267). The click goes through the router's own link handling, so a modified or middle
 * click opens the address in a new tab or window like any link; only a click the router followed in this tab moves the
 * focus to the list. The visible text stays the number alone (the tile's definition); the name adds the label and the
 * destination, with the number as a word of its own (WCAG 2.5.3 — "1개" would not contain "1", DEF-20261102-01).
 * Always underlined: the linked numbers are not told apart from the plain ones by colour alone.
 */
function CountLink({ to, onFollow, name, children }: CountLinkProps) {
  const href = useHref(to);
  // A list state change like the "mine only" switch and the pages of the dashboard: it replaces the history entry.
  const follow = useLinkClickHandler(to, { replace: true });

  return (
    <Anchor
      href={href}
      aria-label={name}
      underline="always"
      inherit
      onClick={(event) => {
        follow(event);
        if (event.defaultPrevented) {
          onFollow();
        }
      }}
    >
      {children}
    </Anchor>
  );
}

/**
 * Task counts as labelled tiles (`<dl>`: the label is the term, the number its definition): each number exactly as
 * the server sent it, in the UI language's digits — the screen never adds or derives one (TS-07). Category tiles carry
 * the same icon shapes as the status badges; nothing depends on colour. With `links`, the overdue and due-soon numbers
 * are links to their lists — a zero too: its list says that nothing is there, and a count that drops to zero while it
 * has the focus keeps it.
 */
export function TaskCountTiles({ counts, links = {} }: { counts: TaskCounts; links?: CountLinks }) {
  const { t } = useTranslation('project');
  const { t: tDashboard } = useTranslation('dashboard');
  const { number } = useFormatters();

  return (
    <SimpleGrid component="dl" cols={{ base: 2, xs: 4, md: 7 }} spacing="sm" m={0}>
      {TILES.map(({ field, Icon, tint }) => {
        const label = t(`counts.${field}`);
        const value = number(counts[field]);
        const linked = isLinked(field) ? field : null;
        const target = linked ? links[linked] : undefined;
        return (
          <Paper key={field} withBorder p="sm">
            <Group component="dt" gap={6} wrap="nowrap">
              {Icon ? <Icon size={14} color={tint} /> : null}
              <Text span size="sm">
                {label}
              </Text>
            </Group>{' '}
            <Text component="dd" m={0} fz="xl" fw={700}>
              {linked && target ? (
                <CountLink {...target} name={tDashboard(`summary.countLinks.${linked}`, { label, value })}>
                  {value}
                </CountLink>
              ) : (
                value
              )}
            </Text>
          </Paper>
        );
      })}
    </SimpleGrid>
  );
}
