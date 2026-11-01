import { ActionIcon, Indicator } from '@mantine/core';
import { useQuery } from '@tanstack/react-query';
import { useTranslation } from 'react-i18next';
import { Link } from 'react-router';

import { BellIcon } from '@/components/icons';
import { useFormatters } from '@/features/account/use-formatters';

import { unreadCountQuery } from './api';

/** Shown as is up to this; more reads "99+" (the spoken name still says the exact number). */
const BADGE_MAX = 99;

/**
 * The header's link to the notifications (SCR-16) with the unread count as a number badge — polled every 60 s while
 * the tab is visible, fetched again when it becomes visible (D-026, FR-287). The count is part of the link's spoken
 * name, so it is not told by the badge (or its colour) alone. A failed poll keeps the last count (SCR-16).
 *
 * The name holds the badge's text as a word of its own, outside parentheses — "알림, 읽지 않음 3", "Notifications,
 * 99+ unread (exactly 150)" — so the link answers to what is on screen (WCAG 2.5.3 Label in Name, axe
 * `label-content-name-mismatch`: it drops parenthesised text and compares whole words, and "3개" is one word, so
 * "알림 (읽지 않은 알림 3개)" did not count — DEF-20261102-01).
 */
export function NotificationBell() {
  const { t } = useTranslation();
  const { number } = useFormatters();
  const unread = useQuery(unreadCountQuery());
  const count = unread.data ?? 0;
  const capped = count > BADGE_MAX;
  // One string for the badge and the name, so the name always says what the badge shows.
  const shown = capped ? `${number(BADGE_MAX)}+` : number(count);

  let name: string;
  if (count === 0) {
    name = t('header.notifications');
  } else if (capped) {
    name = t('header.notificationsUnreadCapped', { shown, unread: number(count) });
  } else {
    name = t('header.notificationsUnread', { unread: shown });
  }

  return (
    <ActionIcon component={Link} to="/notifications" variant="subtle" color="gray" size="lg" aria-label={name}>
      <Indicator label={shown} disabled={count === 0} size={16} offset={2} color="red.9" inline>
        <BellIcon />
      </Indicator>
    </ActionIcon>
  );
}
