import { Button, Checkbox, Group, Skeleton, Stack, Text, Title, VisuallyHidden } from '@mantine/core';
import { useQuery } from '@tanstack/react-query';
import { useTranslation } from 'react-i18next';
import { useSearchParams } from 'react-router';

import { ErrorAlert } from '@/components/ErrorAlert';
import { LabelledPagination } from '@/components/LabelledPagination';
import { useErrorText } from '@/components/use-error-text';
import { notificationsQuery, unreadCountQuery, useMarkAllNotificationsRead } from '@/features/notifications/api';
import { NotificationList } from '@/features/notifications/NotificationList';
import { notifyError, notifySuccess } from '@/lib/notify';
import { PAGE_PARAM, readPage, withParam } from '@/lib/search-params';
import { usePageTitle } from '@/lib/use-page-title';

/** `?unreadOnly=true` shows unread notifications only (contract `unreadOnly`); any other value shows all. */
const UNREAD_ONLY_PARAM = 'unreadOnly';

/**
 * SCR-16 notifications (FR-285~287): mine, newest first, by page — the filter and the page live in the URL. Opening one
 * goes to its task and marks it read; "Mark as read" one at a time, or all at once. The list is fetched again every
 * 60 s while it is visible, like the header badge (ADR-006 §3.3).
 */
export function NotificationsPage() {
  const { t } = useTranslation('notification');
  const { t: tPages } = useTranslation('pages');
  const { t: tCommon } = useTranslation();
  usePageTitle(tPages('notifications.title'));
  const errorText = useErrorText();
  const [searchParams, setSearchParams] = useSearchParams();
  const unreadOnly = searchParams.get(UNREAD_ONLY_PARAM) === 'true';
  const page = readPage(searchParams);
  const list = useQuery(notificationsQuery({ unreadOnly, page: page - 1 }));
  // The header's polled count, read without a second poll of its own.
  const unread = useQuery({ ...unreadCountQuery(), enabled: false });
  const markAll = useMarkAllNotificationsRead();
  const data = list.data;

  const changeSearch = (change: (current: URLSearchParams) => URLSearchParams) =>
    setSearchParams((current) => change(current), { replace: true });

  const showUnreadOnly = (next: boolean) =>
    changeSearch((current) => withParam(withParam(current, PAGE_PARAM, null), UNREAD_ONLY_PARAM, next ? 'true' : null));

  const goToPage = (next: number) => changeSearch((current) => withParam(current, PAGE_PARAM, next > 1 ? String(next) : null));

  const readAll = () =>
    markAll.mutate(undefined, {
      onSuccess: () => notifySuccess(t('markedAll')),
      onError: (error) => notifyError(errorText(error).message),
    });

  return (
    <Stack gap="lg" maw={900}>
      <Stack gap={4}>
        <Title order={1}>{tPages('notifications.title')}</Title>
        <Text size="sm">{t('description')}</Text>
      </Stack>
      <Group justify="space-between" gap="sm" wrap="wrap">
        <Checkbox
          label={t('unreadOnly')}
          checked={unreadOnly}
          onChange={(event) => showUnreadOnly(event.currentTarget.checked)}
        />
        <Button variant="default" onClick={readAll} loading={markAll.isPending} disabled={unread.data === 0}>
          {t('markAll')}
        </Button>
      </Group>
      {list.isPending ? (
        <Stack gap="xs" role="status">
          <VisuallyHidden>{tCommon('loading')}</VisuallyHidden>
          {[0, 1, 2].map((index) => (
            <Skeleton key={index} height={56} aria-hidden="true" />
          ))}
        </Stack>
      ) : !data ? (
        <ErrorAlert error={list.error} onRetry={() => void list.refetch()} />
      ) : data.totalElements === 0 ? (
        unreadOnly ? (
          <Group gap="sm">
            <Text>{t('emptyUnread')}</Text>
            <Button size="compact-sm" variant="default" onClick={() => showUnreadOnly(false)}>
              {t('showAll')}
            </Button>
          </Group>
        ) : (
          <Text fw={500}>{t('empty')}</Text>
        )
      ) : (
        <>
          {/* A failed poll keeps the list on screen; the failure is said above it. */}
          {list.isError ? <ErrorAlert error={list.error} onRetry={() => void list.refetch()} /> : null}
          {data.items.length === 0 ? (
            <Group gap="sm">
              <Text>{t('pageEmpty')}</Text>
              <Button size="compact-sm" variant="default" onClick={() => goToPage(1)}>
                {t('firstPage')}
              </Button>
            </Group>
          ) : (
            <NotificationList items={data.items} label={t('listLabel')} />
          )}
          <LabelledPagination label={t('pagination')} page={page} totalPages={data.totalPages} onChange={goToPage} />
        </>
      )}
    </Stack>
  );
}
