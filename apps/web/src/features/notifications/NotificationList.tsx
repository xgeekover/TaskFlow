import { Anchor, Badge, Button, Group, Paper, Stack, Text } from '@mantine/core';
import { useTranslation } from 'react-i18next';
import { Link } from 'react-router';

import { isApiError } from '@/api/errors';
import { useErrorText } from '@/components/use-error-text';
import { useFormatters } from '@/features/account/use-formatters';
import { ArchivedBadge } from '@/features/projects/ProjectBadges';
import { taskPath } from '@/features/tasks/paths';
import { notifyError, notifySuccess } from '@/lib/notify';

import { type Notification, useMarkNotificationRead } from './api';
import { useNotificationMessage } from './message';

function notificationItemId(notification: Pick<Notification, 'id'>): string {
  return `notification-${notification.id}`;
}

/**
 * Notifications as a list (SCR-16): the sentence (a link to the task — opening it also marks it read), the project
 * and the time in my zone, and whether it is read — as the words "Unread"/"Read" and weight, never colour alone.
 * Unread ones offer "Mark as read" without leaving the page.
 */
export function NotificationList({ items, label }: { items: readonly Notification[]; label: string }) {
  const { t } = useTranslation('notification');
  const { t: tTask } = useTranslation('task');
  const { dateTime } = useFormatters();
  const message = useNotificationMessage();
  const errorText = useErrorText();
  const markRead = useMarkNotificationRead();

  /** Marking read while the screen moves on to the task: the mutation still refreshes the badge and the lists. */
  const markOnOpen = (notification: Notification) => {
    if (!notification.read) {
      markRead.mutate(notification.id);
    }
  };

  const markOne = (notification: Notification) =>
    markRead.mutate(notification.id, {
      onSuccess: () => notifySuccess(t('markedRead')),
      onError: (error) => {
        // Gone or not mine (404): the list is reloaded anyway; nothing else to say.
        if (!isApiError(error, 'RESOURCE_NOT_FOUND')) {
          notifyError(errorText(error).message);
        }
      },
    });

  return (
    <Stack component="ul" gap="xs" aria-label={label} m={0} p={0} style={{ listStyle: 'none' }}>
      {items.map((notification) => {
        const sentence = message(notification);
        return (
          <li key={notification.id} id={notificationItemId(notification)}>
            {/* The text stays on white (link contrast — NFR-085); the bar only repeats what "Unread" says. */}
            <Paper
              withBorder
              p="sm"
              style={
                notification.read ? undefined : { borderLeft: '4px solid var(--mantine-primary-color-filled)' }
              }
            >
              <Group justify="space-between" align="flex-start" wrap="nowrap" gap="sm">
                <Stack gap={4} style={{ flex: 1, minWidth: 0 }}>
                  {notification.task ? (
                    <Anchor
                      component={Link}
                      to={taskPath(notification.task.id)}
                      size="sm"
                      fw={notification.read ? 400 : 700}
                      style={{ overflowWrap: 'anywhere' }}
                      onClick={() => markOnOpen(notification)}
                    >
                      {sentence}
                    </Anchor>
                  ) : (
                    <Text size="sm" fw={notification.read ? 400 : 700} style={{ overflowWrap: 'anywhere' }}>
                      {sentence}
                    </Text>
                  )}
                  <Group gap="xs" wrap="wrap">
                    {notification.project ? (
                      <Text size="xs">{t('inProject', { project: notification.project.name })}</Text>
                    ) : null}
                    <Text size="xs">
                      <time dateTime={notification.createdAt}>{dateTime(notification.createdAt)}</time>
                    </Text>
                    {notification.task?.archived ? <ArchivedBadge label={tTask('archivedBadge')} /> : null}
                  </Group>
                </Stack>
                <Stack gap={6} align="flex-end">
                  <Badge variant={notification.read ? 'default' : 'filled'} tt="none">
                    {notification.read ? t('read') : t('unread')}
                  </Badge>
                  {notification.read ? null : (
                    <Button
                      size="compact-xs"
                      variant="default"
                      aria-label={t('markReadFor', { message: sentence })}
                      loading={markRead.isPending && markRead.variables === notification.id}
                      onClick={() => markOne(notification)}
                    >
                      {t('markRead')}
                    </Button>
                  )}
                </Stack>
              </Group>
            </Paper>
          </li>
        );
      })}
    </Stack>
  );
}
