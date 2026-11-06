import { Group, Paper, SimpleGrid, Text } from '@mantine/core';
import type { ComponentType, SVGProps } from 'react';
import { useTranslation } from 'react-i18next';

import { AlertIcon, CancelledIcon, ClockIcon, DoneIcon, InProgressIcon, NotStartedIcon } from '@/components/icons';
import { useFormatters } from '@/features/account/use-formatters';
import type { TaskCounts } from '@/features/projects/api';

type CountField = Exclude<keyof TaskCounts, 'progress'>;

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

/**
 * Task counts as labelled tiles (`<dl>`: the label is the term, the number its definition): each number exactly as
 * the server sent it, in the UI language's digits — the screen never adds or derives one (TS-07). Category tiles carry
 * the same icon shapes as the status badges; nothing depends on colour.
 */
export function TaskCountTiles({ counts }: { counts: TaskCounts }) {
  const { t } = useTranslation('project');
  const { number } = useFormatters();

  return (
    <SimpleGrid component="dl" cols={{ base: 2, xs: 4, md: 7 }} spacing="sm" m={0}>
      {TILES.map(({ field, Icon, tint }) => (
        <Paper key={field} withBorder p="sm">
          <Group component="dt" gap={6} wrap="nowrap">
            {Icon ? <Icon size={14} color={tint} /> : null}
            <Text span size="sm">
              {t(`counts.${field}`)}
            </Text>
          </Group>{' '}
          <Text component="dd" m={0} fz="xl" fw={700}>
            {number(counts[field])}
          </Text>
        </Paper>
      ))}
    </SimpleGrid>
  );
}
