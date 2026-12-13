import { ActionIcon, Anchor, Button, Group, Loader, Paper, Stack, Text, Title, VisuallyHidden } from '@mantine/core';
import { useQuery } from '@tanstack/react-query';
import type { JSONContent } from '@tiptap/core';
import { useId, useRef, useState } from 'react';
import { useTranslation } from 'react-i18next';

import { isApiError } from '@/api/errors';
import { ConfirmDialog } from '@/components/ConfirmDialog';
import { ErrorAlert } from '@/components/ErrorAlert';
import { ChevronDownIcon, PaperclipIcon } from '@/components/icons';
import { useFormatters } from '@/features/account/use-formatters';
import { fileTypeName } from '@/features/attachments/file-types';
import { useSignedInUser } from '@/features/auth/session';
import type { WorkspaceRole } from '@/features/workspaces/api';
import { notifySuccess } from '@/lib/notify';

import { canDeleteWikiFile } from '../permissions';
import { useWikiUiPref } from '../ui-prefs';

import { type WikiFile, useDeleteWikiFile, wikiFileDownloadUrl, wikiFilesQuery } from './api';
import { countFileReferences } from './file-references';

interface WikiPageFilesProps {
  workspaceId: string;
  pageId: string;
  /** My role in the workspace — ADMIN/OWNER delete any file, a MEMBER only the ones they uploaded. */
  role: WorkspaceRole;
  /** The document on screen now (the saved one, or the editor's draft) — the delete confirmation counts its references. */
  currentDoc: () => JSONContent;
}

interface Deleting {
  file: WikiFile;
  references: number;
}

/**
 * The page's files (FR-362, card W12): every live file of the page (`listWikiPageFiles` — the newest first), each name a
 * download link (same-origin, `Content-Disposition: attachment`), with size, type, uploader and time. "Delete" only for
 * the uploader and ADMIN/OWNER — the server's rule (ADR-013 §3.4; it checks again, 403). Deleting asks first and warns
 * that links and images in the page that point to the file stop working (they stay in the page and become dead links),
 * with how many places of the document on screen point to it. The list reloads after an upload or a delete.
 *
 * The area folds with the toggle beside its heading (2026-12-13): the heading (the region's name and where the focus
 * goes after a delete) and the file count stay; the list, the empty text and an error are not rendered while folded.
 * The fold is remembered in the browser (`ui-prefs`) — the page view and the editor show the same component, so both
 * follow it.
 */
export function WikiPageFiles({ workspaceId, pageId, role, currentDoc }: WikiPageFilesProps) {
  const { t } = useTranslation('wiki');
  const me = useSignedInUser();
  const headingId = useId();
  const heading = useRef<HTMLHeadingElement>(null);
  const files = useQuery(wikiFilesQuery(workspaceId, pageId));
  const remove = useDeleteWikiFile(workspaceId, pageId);
  const [deleting, setDeleting] = useState<Deleting | null>(null);
  const [folded, setFolded] = useWikiUiPref('filesFolded');
  const bodyId = useId();

  const confirmDelete = async ({ file }: Deleting) => {
    try {
      await remove.mutateAsync(file.id);
      notifySuccess(t('files.delete.done', { name: file.fileName }));
    } catch (error) {
      // Already deleted elsewhere: what the user wanted is done — say so and let the list show it.
      if (!isApiError(error, 'RESOURCE_NOT_FOUND')) {
        throw error;
      }
      notifySuccess(t('files.delete.gone', { name: file.fileName }));
    }
    setDeleting(null);
  };

  return (
    <Paper withBorder p="md" component="section" aria-labelledby={headingId}>
      <Stack gap="sm">
        <Group gap="xs" justify="space-between" wrap="nowrap">
          <Group gap="xs" wrap="nowrap" align="baseline">
            <Title order={2} size="h4" id={headingId} ref={heading} tabIndex={-1}>
              {t('files.title')}
            </Title>
            {files.data ? (
              <Text size="sm" c="dimmed">
                {t('files.count', { count: files.data.length })}
              </Text>
            ) : null}
          </Group>
          <ActionIcon
            variant="subtle"
            color="gray"
            size={28}
            aria-label={t('files.toggle')}
            aria-expanded={!folded}
            aria-controls={bodyId}
            onClick={() => setFolded(!folded)}
          >
            {/* Down while folded (it opens downwards), up while open — the same in either text direction. */}
            <ChevronDownIcon size={16} style={folded ? undefined : { transform: 'rotate(180deg)' }} />
          </ActionIcon>
        </Group>
        {/* Always mounted (the toggle's aria-controls); its content only while the area is open. */}
        <div id={bodyId} hidden={folded || undefined}>
          {folded ? null : files.isPending ? (
            // A status with words, as the app's ContentLoader: a label on the spinner (a span without a role) is not
            // allowed (axe aria-prohibited-attr — found by E2E-15 when its axe check met a slow list, UX-01 cycle 2).
            <Group gap="xs" role="status">
              <Loader size="sm" aria-hidden="true" />
              <VisuallyHidden>{t('files.loading')}</VisuallyHidden>
            </Group>
          ) : files.error ? (
            <ErrorAlert error={files.error} onRetry={() => void files.refetch()} />
          ) : files.data.length === 0 ? (
            <Text size="sm" c="dimmed">
              {t('files.empty')}
            </Text>
          ) : (
            <Stack component="ul" gap={6} aria-label={t('files.listLabel')} m={0} p={0} style={{ listStyle: 'none' }}>
              {files.data.map((file) => (
                <li key={file.id}>
                  <FileRow
                    file={file}
                    deletable={canDeleteWikiFile(file, me.id, role)}
                    onDelete={() => setDeleting({ file, references: countFileReferences(currentDoc(), file.id) })}
                  />
                </li>
              ))}
            </Stack>
          )}
        </div>
      </Stack>
      <ConfirmDialog
        opened={deleting !== null}
        targetKey={deleting?.file.id ?? ''}
        title={t('files.delete.title')}
        confirmLabel={t('files.delete.confirm')}
        danger
        onConfirm={() => (deleting ? confirmDelete(deleting) : Promise.resolve())}
        onClose={() => setDeleting(null)}
        focusAfterSuccess={() => heading.current}
      >
        <Stack gap="xs">
          <Text size="sm">{t('files.delete.body', { name: deleting?.file.fileName ?? '' })}</Text>
          <Text size="sm" fw={600}>
            {t('files.delete.deadLinks')}
          </Text>
          <Text size="sm">
            {deleting && deleting.references > 0
              ? t('files.delete.references', { count: deleting.references })
              : t('files.delete.noReferences')}
          </Text>
        </Stack>
      </ConfirmDialog>
    </Paper>
  );
}

function FileRow({ file, deletable, onDelete }: { file: WikiFile; deletable: boolean; onDelete: () => void }) {
  const { t } = useTranslation('wiki');
  const { t: tAttachment } = useTranslation('attachment');
  const { dateTime, fileSize } = useFormatters();
  const typeName = fileTypeName(file.contentType);
  return (
    <Group gap="xs" wrap="wrap">
      <Anchor href={wikiFileDownloadUrl(file.id)} download={file.fileName} size="sm" style={{ overflowWrap: 'anywhere' }}>
        <Group component="span" gap={4} wrap="nowrap" display="inline-flex">
          <PaperclipIcon size={14} />
          <span>{file.fileName}</span>
        </Group>
      </Anchor>
      <Text size="xs">
        {fileSize(file.sizeBytes)} · {typeName ? tAttachment(`type.${typeName}`) : file.contentType} ·{' '}
        {file.uploadedBy.displayName} · <time dateTime={file.createdAt}>{dateTime(file.createdAt)}</time>
      </Text>
      {deletable ? (
        <Button
          size="compact-xs"
          variant="default"
          aria-label={t('files.delete.button', { name: file.fileName })}
          onClick={onDelete}
        >
          {t('files.delete.confirm')}
        </Button>
      ) : null}
    </Group>
  );
}
