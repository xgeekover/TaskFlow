import { ActionIcon, Menu, Text } from '@mantine/core';
import { useTranslation } from 'react-i18next';
import { Link } from 'react-router';

import { UserIcon } from '@/components/icons';
import { useErrorText } from '@/components/use-error-text';
import { useLogout } from '@/features/auth/api';
import { useSignedInUser } from '@/features/auth/session';
import { notifyError } from '@/lib/notify';

/** The signed-in user's menu: who is signed in, account settings and sign-out (SCR-17). */
export function UserMenu() {
  const { t } = useTranslation();
  const { t: tSettings } = useTranslation('settings');
  const user = useSignedInUser();
  const logout = useLogout();
  const errorText = useErrorText();

  return (
    <Menu position="bottom-end" withinPortal>
      <Menu.Target>
        <ActionIcon variant="subtle" color="gray" size="lg" aria-label={t('header.userMenu')}>
          <UserIcon />
        </ActionIcon>
      </Menu.Target>
      <Menu.Dropdown>
        <Menu.Label>
          <Text size="sm" fw={700} c="var(--mantine-color-text)">
            {user.displayName}
          </Text>
          <Text size="xs">{user.email}</Text>
        </Menu.Label>
        <Menu.Item component={Link} to="/settings">
          {t('header.accountSettings')}
        </Menu.Item>
        <Menu.Item
          disabled={logout.isPending}
          onClick={() =>
            logout.mutate(undefined, {
              onError: (error) => notifyError(tSettings('signOut.failed', { reason: errorText(error).message })),
            })
          }
        >
          {t('header.signOut')}
        </Menu.Item>
      </Menu.Dropdown>
    </Menu>
  );
}
