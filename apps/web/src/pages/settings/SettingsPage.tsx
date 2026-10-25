import { Button, Group, Paper, Stack, Text, Title } from '@mantine/core';
import type { ReactNode } from 'react';
import { useTranslation } from 'react-i18next';

import { useErrorText } from '@/components/use-error-text';
import { AccountLanguageSwitcher } from '@/features/account/AccountLanguageSwitcher';
import { PasswordChangeForm } from '@/features/account/PasswordChangeForm';
import { ProfileForm } from '@/features/account/ProfileForm';
import { useLogout } from '@/features/auth/api';
import { notifyError } from '@/lib/notify';
import { usePageTitle } from '@/lib/use-page-title';

/** SCR-17 — profile, language, password and sign-out, each saved on its own. */
export function SettingsPage() {
  const { t } = useTranslation('settings');
  const { t: tPages } = useTranslation('pages');
  const title = tPages('settings.title');
  usePageTitle(title);
  const logout = useLogout();
  const errorText = useErrorText();

  return (
    <Stack gap="xl" maw={640}>
      <Title order={1}>{title}</Title>
      <SettingsSection id="settings-profile" title={t('profile.title')}>
        <ProfileForm />
      </SettingsSection>
      <SettingsSection id="settings-language" title={t('language.title')}>
        <AccountLanguageSwitcher variant="settings" label={t('language.label')} description={t('language.hint')} />
      </SettingsSection>
      <SettingsSection id="settings-password" title={t('password.title')} description={t('password.description')}>
        <PasswordChangeForm />
      </SettingsSection>
      <SettingsSection id="settings-sign-out" title={t('signOut.title')} description={t('signOut.description')}>
        <Group>
          <Button
            variant="default"
            loading={logout.isPending}
            onClick={() =>
              logout.mutate(undefined, {
                onError: (error) => notifyError(t('signOut.failed', { reason: errorText(error).message })),
              })
            }
          >
            {t('signOut.submit')}
          </Button>
        </Group>
      </SettingsSection>
    </Stack>
  );
}

interface SettingsSectionProps {
  id: string;
  title: string;
  description?: string;
  children: ReactNode;
}

/** A titled region; the heading names it for screen-reader landmark navigation. */
function SettingsSection({ id, title, description, children }: SettingsSectionProps) {
  const headingId = `${id}-heading`;
  return (
    <Paper component="section" aria-labelledby={headingId} withBorder p="lg">
      <Stack gap="md">
        <Stack gap={4}>
          <Title order={2} size="h3" id={headingId}>
            {title}
          </Title>
          {description ? <Text size="sm">{description}</Text> : null}
        </Stack>
        {children}
      </Stack>
    </Paper>
  );
}
