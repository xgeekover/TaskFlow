import { ActionIcon, Menu } from '@mantine/core';
import { useTranslation } from 'react-i18next';
import { Link } from 'react-router';

import { UserIcon } from '@/components/icons';

/** Placeholder for the signed-in user's menu; profile and sign-out arrive with authentication (Phase 2). */
export function UserMenu() {
  const { t } = useTranslation();

  return (
    <Menu position="bottom-end" withinPortal>
      <Menu.Target>
        <ActionIcon variant="subtle" color="gray" size="lg" aria-label={t('header.userMenu')}>
          <UserIcon />
        </ActionIcon>
      </Menu.Target>
      <Menu.Dropdown>
        <Menu.Item component={Link} to="/settings">
          {t('header.accountSettings')}
        </Menu.Item>
      </Menu.Dropdown>
    </Menu>
  );
}
