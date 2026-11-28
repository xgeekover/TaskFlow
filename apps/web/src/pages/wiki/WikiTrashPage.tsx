import { Anchor, Button, Group, Skeleton, Stack, Table, Text, VisuallyHidden } from '@mantine/core';
import { useQuery } from '@tanstack/react-query';
import { useRef, useState } from 'react';
import { useTranslation } from 'react-i18next';
import { Link } from 'react-router';

import { ApiError, isApiError } from '@/api/errors';
import { ConfirmDialog } from '@/components/ConfirmDialog';
import { ErrorAlert } from '@/components/ErrorAlert';
import { InaccessiblePanel } from '@/components/InaccessiblePanel';
import { useFormatters } from '@/features/account/use-formatters';
import { useSignedInUser } from '@/features/auth/session';
import { usePurgeWikiPage, useRestoreWikiPage, type WikiTrashEntry, wikiTrashQuery } from '@/features/wiki/api';
import { wikiPath } from '@/features/wiki/paths';
import { canPurgeWikiTrash, canRestoreWikiTrash } from '@/features/wiki/permissions';
import { notifySuccess } from '@/lib/notify';
import { usePageTitle } from '@/lib/use-page-title';

import { useWikiBreadcrumbs } from './wiki-breadcrumbs';
import { useWikiWorkspace } from './wiki-outlet';
import { WikiHeader } from './WikiLayout';

/** Trash and restore are not idempotent: a second try is 404 (README §17.5) — the list is reloaded meanwhile. */
const TRASH_ERRORS = { RESOURCE_NOT_FOUND: 'wiki:trash.gone' } as const;

/**
 * The wiki's trash (FR-354): the roots of the trashed groups, latest first. Whoever trashed a group, or ADMIN/OWNER,
 * restores it; ADMIN/OWNER purge it for good after a confirmation (FR-364).
 */
export function WikiTrashPage() {
  const { t } = useTranslation('wiki');
  const { t: tCommon } = useTranslation();
  const { dateTime } = useFormatters();
  const me = useSignedInUser();
  const workspace = useWikiWorkspace();
  const trash = useQuery(wikiTrashQuery(workspace.id));
  const restore = useRestoreWikiPage(workspace.id);
  const purge = usePurgeWikiPage(workspace.id);
  const [actionError, setActionError] = useState<unknown>(null);
  const [purgeTarget, setPurgeTarget] = useState<WikiTrashEntry | null>(null);
  const title = useRef<HTMLHeadingElement>(null);
  const breadcrumbs = useWikiBreadcrumbs(workspace, false);
  const lostAccess = trash.error instanceof ApiError && trash.error.status === 404;
  usePageTitle(lostAccess ? tCommon('inaccessible.title') : t('trash.title'));

  if (lostAccess) {
    return <InaccessiblePanel />;
  }

  const restoreEntry = (entry: WikiTrashEntry) => {
    if (restore.isPending) {
      return;
    }
    setActionError(null);
    restore.mutate(entry.id, {
      onSuccess: () => {
        notifySuccess(t('trash.restored', { title: entry.title }));
        // The row is gone with its buttons: the focus goes to the page title.
        title.current?.focus();
      },
      onError: (error) => setActionError(error),
    });
  };

  return (
    <WikiHeader breadcrumbs={[...breadcrumbs, { label: t('trash.title') }]} title={t('trash.title')} titleRef={title}>
      <Stack gap="md">
        <Text>{t('trash.description')}</Text>
        {actionError ? <ErrorAlert error={actionError} overrides={TRASH_ERRORS} focusOnShow /> : null}
        {trash.isPending ? (
          <Stack gap="xs" role="status">
            <VisuallyHidden>{tCommon('loading')}</VisuallyHidden>
            {[0, 1, 2].map((index) => (
              <Skeleton key={index} height={40} aria-hidden="true" />
            ))}
          </Stack>
        ) : trash.isError ? (
          <ErrorAlert error={trash.error} onRetry={() => void trash.refetch()} />
        ) : trash.data.length === 0 ? (
          <Text>{t('trash.empty')}</Text>
        ) : (
          <Table.ScrollContainer minWidth={640}>
            <Table aria-label={t('trash.listLabel')} verticalSpacing="xs">
              <Table.Thead>
                <Table.Tr>
                  <Table.Th scope="col">{t('trash.columns.title')}</Table.Th>
                  <Table.Th scope="col">{t('trash.columns.pages')}</Table.Th>
                  <Table.Th scope="col">{t('trash.columns.deletedBy')}</Table.Th>
                  <Table.Th scope="col">{t('trash.columns.deletedAt')}</Table.Th>
                  <Table.Th scope="col">{t('trash.columns.actions')}</Table.Th>
                </Table.Tr>
              </Table.Thead>
              <Table.Tbody>
                {trash.data.map((entry) => (
                  <Table.Tr key={entry.id}>
                    <Table.Th scope="row" fw={500}>
                      {entry.title}
                    </Table.Th>
                    <Table.Td>{t('trash.pageCount', { count: entry.pageCount })}</Table.Td>
                    <Table.Td>{entry.deletedBy.displayName}</Table.Td>
                    <Table.Td>{dateTime(entry.deletedAt)}</Table.Td>
                    <Table.Td>
                      <Group gap="xs" wrap="nowrap">
                        {canRestoreWikiTrash(entry, me.id, workspace.myRole) ? (
                          <Button
                            size="compact-sm"
                            variant="default"
                            aria-label={t('trash.restoreFor', { title: entry.title })}
                            loading={restore.isPending && restore.variables === entry.id}
                            onClick={() => restoreEntry(entry)}
                          >
                            {t('trash.restore')}
                          </Button>
                        ) : null}
                        {canPurgeWikiTrash(workspace.myRole) ? (
                          <Button
                            size="compact-sm"
                            variant="default"
                            aria-label={t('trash.purgeFor', { title: entry.title })}
                            onClick={() => {
                              setActionError(null);
                              setPurgeTarget(entry);
                            }}
                          >
                            {t('trash.purge')}
                          </Button>
                        ) : null}
                      </Group>
                    </Table.Td>
                  </Table.Tr>
                ))}
              </Table.Tbody>
            </Table>
          </Table.ScrollContainer>
        )}
        <Anchor component={Link} to={wikiPath(workspace.id)} size="sm">
          {t('trash.backToWiki')}
        </Anchor>
      </Stack>
      <ConfirmDialog
        opened={purgeTarget !== null}
        targetKey={purgeTarget?.id ?? 'none'}
        title={t('trash.purgeTitle')}
        confirmLabel={t('trash.purge')}
        danger
        errorOverrides={TRASH_ERRORS}
        onClose={() => setPurgeTarget(null)}
        focusAfterSuccess={() => title.current}
        onConfirm={async () => {
          if (!purgeTarget) {
            return;
          }
          try {
            await purge.mutateAsync(purgeTarget.id);
          } catch (error) {
            if (isApiError(error, 'RESOURCE_NOT_FOUND')) {
              // Someone else restored or purged it meanwhile, and its row (the dialog's opener) left the reloaded
              // list: the dialog closes and the page's alert says so — it takes the focus, as a failed restore's does.
              setPurgeTarget(null);
              setActionError(error);
              return;
            }
            throw error;
          }
          notifySuccess(t('trash.purged', { title: purgeTarget.title }));
          setPurgeTarget(null);
        }}
      >
        <Text>
          {t('trash.purgeBody', { title: purgeTarget?.title ?? '', count: purgeTarget?.pageCount ?? 1 })}
        </Text>
      </ConfirmDialog>
    </WikiHeader>
  );
}
