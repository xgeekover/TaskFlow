import { Anchor, Badge, Box, Button, Group, Modal, Stack, Table, Text } from '@mantine/core';
import { useState } from 'react';
import { useTranslation } from 'react-i18next';

import { isApiError } from '@/api/errors';
import { ConfirmDialog } from '@/components/ConfirmDialog';
import { PaperclipIcon } from '@/components/icons';
import { useFormatters } from '@/features/account/use-formatters';
import { useSignedInUser } from '@/features/auth/session';
import type { Project } from '@/features/projects/api';
import type { Task } from '@/features/tasks/api';
import { notifySuccess } from '@/lib/notify';

import { type Attachment, attachmentDownloadUrl, attachmentPreviewUrl, useDeleteAttachment } from './api';
import { fileTypeName } from './file-types';
import { canDeleteAttachment } from './permissions';

interface AttachmentListingProps {
  attachments: readonly Attachment[];
  task: Task;
  project: Project;
  /** `table`: the task's attachment section (every column of FR-224); `compact`: the files under one comment. */
  variant: 'table' | 'compact';
  /** Names the list (`compact`) or the table caption (`table`). */
  label: string;
  /** Unique on the page — prefixes the ids of the rows' links. */
  idPrefix: string;
  /** Takes the focus after the last file of the list was deleted (e.g. the section heading). */
  fallbackFocusId: string;
}

function linkId(prefix: string, attachment: Pick<Attachment, 'id'>): string {
  return `${prefix}-link-${attachment.id}`;
}

/**
 * Attachments as rows (SCR-15, FR-224~228): the file name is the download link (`Content-Disposition: attachment`
 * with the original name — the browser saves it), then size, type, uploader and time; "Preview" only for raster
 * images (`previewable` — anything else is 422 on the server), "Delete" for the uploader and managers. Archived tasks
 * keep preview and download (FR-229).
 */
export function AttachmentListing({
  attachments,
  task,
  project,
  variant,
  label,
  idPrefix,
  fallbackFocusId,
}: AttachmentListingProps) {
  const { t } = useTranslation('attachment');
  const me = useSignedInUser();
  const remove = useDeleteAttachment(task);
  const [previewing, setPreviewing] = useState<Attachment | null>(null);
  const [deleting, setDeleting] = useState<{ attachment: Attachment; focusAfter: string } | null>(null);

  const askDelete = (attachment: Attachment, index: number) => {
    const next = attachments[index + 1] ?? attachments[index - 1];
    setDeleting({ attachment, focusAfter: next ? linkId(idPrefix, next) : fallbackFocusId });
  };

  const confirmDelete = async (attachment: Attachment) => {
    try {
      await remove.mutateAsync(attachment.id);
      notifySuccess(t('deleted', { name: attachment.fileName }));
    } catch (error) {
      // Already deleted (elsewhere): what the user wanted is done — say so and let the list show it (D-048 A-17).
      if (!isApiError(error, 'RESOURCE_NOT_FOUND')) {
        throw error;
      }
      notifySuccess(t('deleteGone', { name: attachment.fileName }));
    }
    setDeleting(null);
  };

  const rows = attachments.map((attachment, index) => ({
    attachment,
    actions: (
      <AttachmentActions
        attachment={attachment}
        deletable={canDeleteAttachment(attachment, me.id, project, task)}
        onPreview={() => setPreviewing(attachment)}
        onDelete={() => askDelete(attachment, index)}
      />
    ),
  }));

  return (
    <>
      {variant === 'table' ? (
        <Table.ScrollContainer minWidth={720}>
          <Table verticalSpacing="xs">
            <Table.Caption>{label}</Table.Caption>
            <Table.Thead>
              <Table.Tr>
                <Table.Th scope="col">{t('table.name')}</Table.Th>
                <Table.Th scope="col">{t('table.size')}</Table.Th>
                <Table.Th scope="col">{t('table.type')}</Table.Th>
                <Table.Th scope="col">{t('table.uploader')}</Table.Th>
                <Table.Th scope="col">{t('table.uploadedAt')}</Table.Th>
                <Table.Th scope="col">{t('table.actions')}</Table.Th>
              </Table.Tr>
            </Table.Thead>
            <Table.Tbody>
              {rows.map(({ attachment, actions }) => (
                <Table.Tr key={attachment.id}>
                  <Table.Th scope="row" fw={500}>
                    <Group gap={6} wrap="wrap">
                      <FileLink attachment={attachment} id={linkId(idPrefix, attachment)} />
                      {attachment.commentId ? (
                        <Badge variant="default" tt="none">
                          {t('fromComment')}
                        </Badge>
                      ) : null}
                    </Group>
                  </Table.Th>
                  <FileFacts attachment={attachment} />
                  <Table.Td>{actions}</Table.Td>
                </Table.Tr>
              ))}
            </Table.Tbody>
          </Table>
        </Table.ScrollContainer>
      ) : (
        <Box component="ul" aria-label={label} m={0} p={0} style={{ listStyle: 'none' }}>
          <Stack gap={4}>
            {rows.map(({ attachment, actions }) => (
              <li key={attachment.id}>
                <Group gap="xs" wrap="wrap">
                  <FileLink attachment={attachment} id={linkId(idPrefix, attachment)} />
                  <CompactFacts attachment={attachment} />
                  {actions}
                </Group>
              </li>
            ))}
          </Stack>
        </Box>
      )}
      <PreviewDialog attachment={previewing} onClose={() => setPreviewing(null)} />
      <ConfirmDialog
        opened={deleting !== null}
        targetKey={deleting?.attachment.id ?? ''}
        title={t('deleteDialog.title')}
        confirmLabel={t('deleteDialog.confirm')}
        danger
        onConfirm={() => (deleting ? confirmDelete(deleting.attachment) : Promise.resolve())}
        onClose={() => setDeleting(null)}
        focusAfterSuccess={() =>
          deleting
            ? (document.getElementById(deleting.focusAfter) ?? document.getElementById(fallbackFocusId))
            : null
        }
      >
        <Text size="sm">{t('deleteDialog.description', { name: deleting?.attachment.fileName ?? '' })}</Text>
      </ConfirmDialog>
    </>
  );
}

/** The file name as a same-origin download link (D-012); the server checks access on every request (D-025). */
function FileLink({ attachment, id }: { attachment: Attachment; id: string }) {
  return (
    <Anchor
      id={id}
      href={attachmentDownloadUrl(attachment.id)}
      download={attachment.fileName}
      size="sm"
      style={{ overflowWrap: 'anywhere' }}
    >
      <Group component="span" gap={4} wrap="nowrap" display="inline-flex">
        <PaperclipIcon size={14} />
        <span>{attachment.fileName}</span>
      </Group>
    </Anchor>
  );
}

function useFileType() {
  const { t } = useTranslation('attachment');
  return (attachment: Pick<Attachment, 'contentType'>) => {
    const name = fileTypeName(attachment.contentType);
    return name ? t(`type.${name}`) : attachment.contentType;
  };
}

function FileFacts({ attachment }: { attachment: Attachment }) {
  const { dateTime, fileSize } = useFormatters();
  const fileType = useFileType();
  return (
    <>
      <Table.Td style={{ whiteSpace: 'nowrap' }}>{fileSize(attachment.sizeBytes)}</Table.Td>
      <Table.Td>{fileType(attachment)}</Table.Td>
      <Table.Td>{attachment.uploadedBy.displayName}</Table.Td>
      <Table.Td>
        <time dateTime={attachment.createdAt}>{dateTime(attachment.createdAt)}</time>
      </Table.Td>
    </>
  );
}

function CompactFacts({ attachment }: { attachment: Attachment }) {
  const { fileSize } = useFormatters();
  const fileType = useFileType();
  return (
    <Text size="xs">
      {fileSize(attachment.sizeBytes)} · {fileType(attachment)}
    </Text>
  );
}

interface AttachmentActionsProps {
  attachment: Attachment;
  deletable: boolean;
  onPreview: () => void;
  onDelete: () => void;
}

function AttachmentActions({ attachment, deletable, onPreview, onDelete }: AttachmentActionsProps) {
  const { t } = useTranslation('attachment');
  if (!attachment.previewable && !deletable) {
    return null;
  }
  return (
    <Group gap={6} wrap="nowrap">
      {attachment.previewable ? (
        <Button
          size="compact-xs"
          variant="default"
          aria-label={t('previewFor', { name: attachment.fileName })}
          onClick={onPreview}
        >
          {t('preview')}
        </Button>
      ) : null}
      {deletable ? (
        <Button
          size="compact-xs"
          variant="default"
          aria-label={t('deleteFor', { name: attachment.fileName })}
          onClick={onDelete}
        >
          {t('delete')}
        </Button>
      ) : null}
    </Group>
  );
}

/**
 * The image of a raster attachment in a dialog (FR-225): an `<img>` of the preview URL — the server answers with
 * `nosniff` and a sandboxing CSP, and only for PNG·JPEG·GIF·WebP. Mantine returns the focus to "Preview" on close.
 */
function PreviewDialog({ attachment, onClose }: { attachment: Attachment | null; onClose: () => void }) {
  const { t } = useTranslation();
  return (
    <Modal
      opened={attachment !== null}
      onClose={onClose}
      title={attachment?.fileName}
      size="xl"
      closeButtonProps={{ 'aria-label': t('actions.close') }}
    >
      {attachment ? <PreviewImage key={attachment.id} attachment={attachment} /> : null}
    </Modal>
  );
}

function PreviewImage({ attachment }: { attachment: Attachment }) {
  const { t } = useTranslation('attachment');
  const [failed, setFailed] = useState(false);
  if (failed) {
    return (
      <Stack gap="sm" align="flex-start">
        <Text size="sm" role="alert">
          {t('previewDialog.failed')}
        </Text>
        <Anchor href={attachmentDownloadUrl(attachment.id)} download={attachment.fileName} size="sm">
          {t('previewDialog.download')}
        </Anchor>
      </Stack>
    );
  }
  return (
    <img
      src={attachmentPreviewUrl(attachment.id)}
      alt={attachment.fileName}
      style={{ display: 'block', maxWidth: '100%', height: 'auto', margin: '0 auto' }}
      onError={() => setFailed(true)}
    />
  );
}
