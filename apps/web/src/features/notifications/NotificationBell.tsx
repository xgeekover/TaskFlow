import { ActionIcon, Indicator } from '@mantine/core';
import { useQuery } from '@tanstack/react-query';
import { useTranslation } from 'react-i18next';
import { Link } from 'react-router';

import { BellIcon } from '@/components/icons';

import { unreadCountQuery } from './api';

/** Shown as is up to this; more reads "99+" (the spoken name still says the exact number). */
const BADGE_MAX = 99;

/**
 * The header's link to the notifications (SCR-16) with the unread count as a number badge — polled every 60 s while
 * the tab is visible, fetched again when it becomes visible (D-026, FR-287). The count is part of the link's spoken
 * name, so it is not told by the badge (or its colour) alone. A failed poll keeps the last count (SCR-16).
 */
export function NotificationBell() {
  const { t } = useTranslation();
  const unread = useQuery(unreadCountQuery());
  const count = unread.data ?? 0;

  return (
    <ActionIcon
      component={Link}
      to="/notifications"
      variant="subtle"
      color="gray"
      size="lg"
      aria-label={count > 0 ? t('header.notificationsUnread', { unread: count }) : t('header.notifications')}
    >
      <Indicator
        label={count > BADGE_MAX ? `${BADGE_MAX}+` : String(count)}
        disabled={count === 0}
        size={16}
        offset={2}
        color="red.9"
        inline
      >
        <BellIcon />
      </Indicator>
    </ActionIcon>
  );
}
