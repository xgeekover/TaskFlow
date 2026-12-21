import { Alert, Button, FileButton, Group, Paper, Progress, Stack, Text } from '@mantine/core';
import { useQueryClient } from '@tanstack/react-query';
import { useEffect, useRef, useState } from 'react';
import { useTranslation } from 'react-i18next';

import { isUploadCancelled } from '@/api/upload';
import { PaperclipIcon } from '@/components/icons';
import { useFormatters } from '@/features/account/use-formatters';
import { notifyInfo, notifySuccess } from '@/lib/notify';

import { type UploadTarget, useUploadAttachment } from './api';
import { type AttachmentLimits, preCheckUploads, projectAttachmentLimitsQuery, type UploadPreCheck } from './limits';
import { type UploadFailure, useUploadFailureText } from './upload-errors';

interface UploadItem {
  id: number;
  file: File;
  /** Sent share of the body (0–1); `null` before the browser reported anything. */
  progress: number | null;
  /** Set once the upload failed — the item then stays until it is dismissed. */
  failure: UploadFailure | null;
  controller: AbortController | null;
}

let nextItemId = 0;

interface AttachmentUploaderProps {
  target: UploadTarget;
  projectId: string;
  /** The button's text — "Attach files" in the section, "Attach files to this comment" in a comment. */
  label: string;
  /** Unique on the page: the button gets this id and the file input `${id}-input`. */
  id: string;
}

/**
 * "Attach files" (SCR-15): one or more files, each uploaded at once as its own request, with its progress and a
 * cancel button while it goes. A refusal stays on screen with the file's name until dismissed (413 size, 415 type,
 * 400 empty file or name, 422 count limit or quota, …). When files are picked, the project's effective limits are read
 * fresh (D-149 — an owner or a system administrator may have changed them): a file above the per-file limit, or one
 * the workspace quota has no room left for, is refused before anything is sent — the server would answer 413/422 only
 * after receiving it. If the limits cannot be read, the files are sent and the server decides. After a 413 or a 422
 * the limits are read again, so the next check uses the new values. The file types are left to the server (it judges
 * the bytes). Leaving the screen cancels the uploads still running.
 */
export function AttachmentUploader({ target, projectId, label, id }: AttachmentUploaderProps) {
  const { t } = useTranslation('attachment');
  const { fileSize, percent } = useFormatters();
  const queryClient = useQueryClient();
  const upload = useUploadAttachment(target, projectId);
  const failureText = useUploadFailureText(target.kind);
  const [items, setItems] = useState<UploadItem[]>([]);
  const button = useRef<HTMLButtonElement>(null);
  const resetInput = useRef<() => void>(null);
  const running = useRef(new Set<AbortController>());
  const live = useRef(true);

  useEffect(() => {
    const controllers = running.current;
    live.current = true;
    return () => {
      live.current = false;
      for (const controller of controllers) {
        controller.abort();
      }
    };
  }, []);

  const change = (itemId: number, update: (item: UploadItem) => UploadItem | null) =>
    setItems((current) =>
      current.flatMap((item) => {
        if (item.id !== itemId) {
          return [item];
        }
        const next = update(item);
        return next ? [next] : [];
      }),
    );

  /** The last effective per-file limit read for this project — what a server 413 is explained with. */
  const knownMaxBytes = () =>
    queryClient.getQueryData(projectAttachmentLimitsQuery(projectId).queryKey)?.maxFileSizeBytes ?? null;

  const start = (file: File, verdict: UploadPreCheck) => {
    nextItemId += 1;
    const itemId = nextItemId;
    if (verdict !== null) {
      setItems((current) => [...current, { id: itemId, file, progress: null, failure: verdict, controller: null }]);
      return;
    }
    const controller = new AbortController();
    running.current.add(controller);
    setItems((current) => [...current, { id: itemId, file, progress: null, failure: null, controller }]);
    upload
      .mutateAsync({
        file,
        signal: controller.signal,
        onProgress: ({ loaded, total }) =>
          change(itemId, (item) => ({ ...item, progress: total > 0 ? Math.min(1, loaded / total) : null })),
      })
      .then(
        (saved) => {
          change(itemId, () => null);
          notifySuccess(t('upload.done', { name: saved.fileName }));
        },
        (error: unknown) => {
          if (isUploadCancelled(error)) {
            change(itemId, () => null);
            notifyInfo(t('upload.cancelled', { name: file.name }));
            return;
          }
          // The upload read the limits again before it settled (useUploadAttachment): after a 413 or a 422 the
          // refusal names the value that applies now, and the next check uses it.
          const maxBytes = knownMaxBytes();
          change(itemId, (item) => ({ ...item, controller: null, failure: { kind: 'error', error, maxBytes } }));
        },
      )
      .finally(() => running.current.delete(controller));
  };

  /** The limits that apply now, read fresh; `null` when they cannot be read (the server then decides). */
  const readLimits = async (): Promise<AttachmentLimits | null> => {
    try {
      return await queryClient.fetchQuery(projectAttachmentLimitsQuery(projectId));
    } catch {
      return null;
    }
  };

  const pick = (files: File[]) => {
    // The same file can be picked again right away (the input only reports a change).
    resetInput.current?.();
    if (files.length === 0) {
      return;
    }
    void readLimits().then((limits) => {
      if (!live.current) {
        return; // the screen was left meanwhile: nothing is sent
      }
      const verdicts = preCheckUploads(files.map((file) => file.size), limits);
      files.forEach((file, index) => start(file, verdicts[index] ?? null));
    });
  };

  const cancel = (item: UploadItem) => {
    item.controller?.abort();
    button.current?.focus();
  };

  const dismiss = (item: UploadItem) => {
    change(item.id, () => null);
    button.current?.focus();
  };

  return (
    <Stack gap="sm">
      <Group>
        <FileButton
          onChange={pick}
          multiple
          resetRef={resetInput}
          inputProps={{ id: `${id}-input`, 'aria-label': t('upload.inputLabel') }}
        >
          {(props) => (
            // The label wraps (Mantine: one line, the rest cut off): in a comment on a phone the longer text did not fit
            // its row with a wider font (Linux: DejaVu Sans — DEF-20261122-01) and was clipped. Two lines fit the
            // button's height; where the text fits on one line, nothing changes.
            <Button
              {...props}
              ref={button}
              id={id}
              variant="default"
              leftSection={<PaperclipIcon size={16} />}
              styles={{ label: { whiteSpace: 'normal' } }}
            >
              {label}
            </Button>
          )}
        </FileButton>
      </Group>
      {items.length > 0 ? (
        <Stack component="ul" gap="xs" aria-label={t('upload.itemsLabel')} m={0} p={0} style={{ listStyle: 'none' }}>
          {items.map((item) => (
            <li key={item.id}>
              {item.failure ? (
                <FailedUpload item={item} failure={item.failure} text={failureText} onDismiss={dismiss} />
              ) : (
                <Paper withBorder p="xs">
                  <Group justify="space-between" wrap="nowrap" gap="sm">
                    <Stack gap={4} style={{ flex: 1, minWidth: 0 }}>
                      <Group gap="xs" wrap="nowrap">
                        <Text size="sm" fw={500} truncate>
                          {item.file.name}
                        </Text>
                        <Text size="xs" style={{ whiteSpace: 'nowrap' }}>
                          {fileSize(item.file.size)}
                        </Text>
                      </Group>
                      <Progress value={Math.round((item.progress ?? 0) * 100)} aria-label={t('upload.progress', { name: item.file.name })} />
                      <Text size="xs">{item.progress === null ? t('upload.starting') : percent(item.progress)}</Text>
                    </Stack>
                    <Button
                      size="compact-sm"
                      variant="default"
                      aria-label={t('upload.cancelFor', { name: item.file.name })}
                      onClick={() => cancel(item)}
                    >
                      {t('upload.cancel')}
                    </Button>
                  </Group>
                </Paper>
              )}
            </li>
          ))}
        </Stack>
      ) : null}
    </Stack>
  );
}

interface FailedUploadProps {
  item: UploadItem;
  failure: UploadFailure;
  text: ReturnType<typeof useUploadFailureText>;
  onDismiss: (item: UploadItem) => void;
}

/** A refused upload, announced (`role="alert"`) and kept until dismissed. */
function FailedUpload({ item, failure, text, onDismiss }: FailedUploadProps) {
  const { t } = useTranslation('attachment');
  const { t: tApi } = useTranslation('apiErrors');
  const { message, traceId } = text(failure, item.file.name);
  return (
    <Alert
      color="red"
      variant="light"
      withCloseButton
      onClose={() => onDismiss(item)}
      closeButtonLabel={t('upload.dismissFor', { name: item.file.name })}
    >
      <Stack gap={4}>
        <Text size="sm">{message}</Text>
        {traceId ? (
          <Text size="xs" c="dimmed">
            {tApi('traceId', { traceId })}
          </Text>
        ) : null}
      </Stack>
    </Alert>
  );
}
