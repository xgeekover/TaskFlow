import { Paper, Stack, Text, Title } from '@mantine/core';
import type { ReactNode } from 'react';

interface SectionProps {
  /**
   * Unique on the page. The region itself gets this id (so `aria-controls` can point at it) and the heading gets
   * `${id}-heading`, which names the region.
   */
  id: string;
  title: string;
  description?: ReactNode;
  /** Controls shown next to the heading (e.g. "Add member"). */
  actions?: ReactNode;
  children: ReactNode;
}

/** A titled region of a page; the heading names it for screen-reader landmark navigation. */
export function Section({ id, title, description, actions, children }: SectionProps) {
  const headingId = `${id}-heading`;
  return (
    <Paper component="section" id={id} aria-labelledby={headingId} withBorder p="lg">
      <Stack gap="md">
        <Stack gap={4}>
          <Title order={2} size="h3" id={headingId} tabIndex={-1}>
            {title}
          </Title>
          {description ? <Text size="sm">{description}</Text> : null}
        </Stack>
        {actions}
        {children}
      </Stack>
    </Paper>
  );
}
