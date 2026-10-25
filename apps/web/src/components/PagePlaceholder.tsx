import { Paper, Stack, Text, Title } from '@mantine/core';
import { useDocumentTitle } from '@mantine/hooks';
import { useTranslation } from 'react-i18next';

interface PagePlaceholderProps {
  /** Already translated screen title. */
  title: string;
  /** Phase that implements the screen (docs/development/implementation-plan.md). */
  phase: number;
}

/** Marks a registered route whose screen is not built yet. Shows no data on purpose — nothing here is backed by the API. */
export function PagePlaceholder({ title, phase }: PagePlaceholderProps) {
  const { t } = useTranslation();
  useDocumentTitle(`${title} · ${t('appName')}`);

  return (
    <Stack gap="lg">
      <Title order={1}>{title}</Title>
      <Paper withBorder p="lg">
        <Stack gap="xs">
          <Text fw={700}>{t('placeholder.status', { phase })}</Text>
          <Text>{t('placeholder.description', { phase })}</Text>
        </Stack>
      </Paper>
    </Stack>
  );
}
