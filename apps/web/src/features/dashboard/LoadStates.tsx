import { Button, Group, Skeleton, Stack, Text, VisuallyHidden } from '@mantine/core';
import { useTranslation } from 'react-i18next';

/** A section still loading (requirements §7.1: skeletons, announced once as "loading"). */
export function SectionSkeleton({ rows = 3, height = 36 }: { rows?: number; height?: number }) {
  const { t } = useTranslation();
  return (
    <Stack gap="xs" role="status">
      <VisuallyHidden>{t('loading')}</VisuallyHidden>
      {Array.from({ length: rows }, (_, index) => (
        <Skeleton key={index} height={height} aria-hidden="true" />
      ))}
    </Stack>
  );
}

/**
 * A poll that failed while the last answer is still on screen (ADR-006 §3.3: keep the screen, retry quietly — the next
 * poll tries again — and say so). Polite, not an alert: nothing was lost and nothing needs doing.
 */
export function RefreshFailedNote({ onRetry }: { onRetry: () => void }) {
  const { t } = useTranslation('dashboard');
  const { t: tCommon } = useTranslation();
  return (
    <Group gap="xs" role="status">
      <Text size="sm">{t('refreshFailed')}</Text>
      <Button size="compact-sm" variant="default" onClick={onRetry}>
        {tCommon('actions.retry')}
      </Button>
    </Group>
  );
}
