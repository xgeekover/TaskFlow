import { Center, Group, Stack, Text, Title } from '@mantine/core';
import { useDocumentTitle } from '@mantine/hooks';
import type { ReactNode } from 'react';
import { useTranslation } from 'react-i18next';

interface StatusScreenProps {
  title: string;
  description: string;
  actions?: ReactNode;
}

/** Full-page message used outside the layouts (404, route errors). Renders its own `<main>` landmark. */
export function StatusScreen({ title, description, actions }: StatusScreenProps) {
  const { t } = useTranslation();
  useDocumentTitle(`${title} · ${t('appName')}`);

  return (
    <Center component="main" mih="100dvh" p="md">
      <Stack align="center" gap="md" maw={520} ta="center">
        <Title order={1}>{title}</Title>
        <Text>{description}</Text>
        {actions ? <Group justify="center">{actions}</Group> : null}
      </Stack>
    </Center>
  );
}
