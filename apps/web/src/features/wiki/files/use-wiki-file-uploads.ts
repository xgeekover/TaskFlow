import { useQueryClient } from '@tanstack/react-query';
import type { Editor } from '@tiptap/core';
import { useCallback, useEffect, useRef, useState } from 'react';
import { useTranslation } from 'react-i18next';

import { isUploadCancelled } from '@/api/upload';
import { useFormatters } from '@/features/account/use-formatters';
import {
  type AttachmentLimits,
  preCheckUploads,
  type UploadPreCheck,
  workspaceAttachmentLimitsQuery,
} from '@/features/attachments/limits';
import { type UploadFailure } from '@/features/attachments/upload-errors';
import { notifyInfo } from '@/lib/notify';

import { type WikiFile, useUploadWikiFile } from './api';
import { addPlaceholder, fileContent, insertUploaded, placeholderPosition, removePlaceholder } from './upload-placeholders';

/** Files one drop, paste or pick uploads at most (plan §5H W12); the rest are not sent and the editor says so. */
export const MAX_FILES_PER_UPLOAD = 10;

export interface FailedWikiUpload {
  id: number;
  fileName: string;
  failure: UploadFailure;
}

/** The file going up now, for the status line (the placeholder in the page shows its percentage). */
export interface CurrentWikiUpload {
  fileName: string;
  index: number;
  total: number;
}

let nextId = 0;

/**
 * The wiki editor's uploads (card W12, ADR-013 §3.8): `start(files, pos)` takes the files of one drop, paste or pick —
 * at most {@link MAX_FILES_PER_UPLOAD}, the rest are refused with a notice that stays until dismissed (a later action
 * does not hide it — W12 review R5) — and shows a placeholder at `pos` at once. The files go up one after another
 * (`uploadWikiPageFile`), and actions after one another too. Each file that arrives is inserted at its action's
 * position (an image node or a download link — `fileContent`); a refused file inserts nothing and its reason stays on
 * screen until dismissed (the attachments' words — `useWikiUploadFailureText`). Each action reads the workspace's
 * effective limits once (D-149 — the wiki value, which no project override changes): a file above the per-file limit,
 * or one the workspace quota has no room left for (counted over the action), is refused before it is sent, as for task
 * attachments; a failed read sends the files and the server decides; a 413 or 422 makes the next action read the limits
 * again. A stored file that cannot be inserted (its position was replaced with the whole
 * document, or the insert failed) is reported as stored but not inserted — never as "could not be uploaded" (R6).
 * When an action ends, `announcement` says how many files went in (for the polite live region — R7). `busy` is true
 * while an action is queued or running: leaving the editor then asks first (R2), and leaving cancels what is running.
 */
export function useWikiFileUploads(editor: Editor | null, page: { workspaceId: string; id: string }) {
  const { t } = useTranslation('wiki');
  const { percent } = useFormatters();
  const queryClient = useQueryClient();
  const upload = useUploadWikiFile(page.workspaceId, page.id);
  const [current, setCurrent] = useState<CurrentWikiUpload | null>(null);
  const [failures, setFailures] = useState<FailedWikiUpload[]>([]);
  const [skipped, setSkipped] = useState(0);
  const [pending, setPending] = useState(0);
  const [announcement, setAnnouncement] = useState('');
  const queue = useRef<Promise<void>>(Promise.resolve());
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

  const fail = useCallback((fileName: string, failure: UploadFailure) => {
    nextId += 1;
    const id = nextId;
    setFailures((list) => [...list, { id, fileName, failure }]);
  }, []);

  /** Inserts a stored file at its action's position; false when it could not be (no position, a refused id, an error). */
  const place = useCallback(
    (saved: WikiFile, placeholder: string): boolean => {
      if (!editor || editor.isDestroyed) {
        return false;
      }
      try {
        const pos = placeholderPosition(editor.state, placeholder);
        const content = fileContent(editor.schema, saved);
        if (pos === null || content === null) {
          return false;
        }
        editor.view.dispatch(insertUploaded(editor.state, placeholder, pos, content).transaction);
        return true;
      } catch {
        return false;
      }
    },
    [editor],
  );

  /** Uploads one file and inserts it; true when it went into the page. */
  const uploadOne = useCallback(
    async (
      file: File,
      verdict: UploadPreCheck,
      maxBytes: number | null,
      placeholder: string,
      element: HTMLElement,
    ): Promise<boolean> => {
      if (!editor || editor.isDestroyed || !live.current) {
        return false;
      }
      if (verdict !== null) {
        fail(file.name, verdict);
        return false;
      }
      const controller = new AbortController();
      running.current.add(controller);
      element.textContent = t('files.upload.placeholder', { name: file.name, percent: percent(0) });
      let saved: WikiFile;
      try {
        saved = await upload.mutateAsync({
          file,
          signal: controller.signal,
          onProgress: ({ loaded, total }) => {
            const share = total > 0 ? Math.min(1, loaded / total) : 0;
            element.textContent = t('files.upload.placeholder', { name: file.name, percent: percent(share) });
          },
        });
      } catch (error) {
        // The upload read the limits again before it settled (useUploadWikiFile): after a 413 or a 422 the refusal
        // names the value that applies now, and the next action uses it.
        const known =
          queryClient.getQueryData(workspaceAttachmentLimitsQuery(page.workspaceId).queryKey)?.maxFileSizeBytes ??
          maxBytes;
        if (!isUploadCancelled(error) && live.current) {
          fail(file.name, { kind: 'error', error, maxBytes: known });
        }
        return false;
      } finally {
        running.current.delete(controller);
      }
      if (!live.current || editor.isDestroyed) {
        return false; // the editor was left meanwhile: nothing to insert into, nothing to say
      }
      if (place(saved, placeholder)) {
        return true;
      }
      // The file is stored and listed in the panel; only the insert did not happen.
      notifyInfo(t('files.upload.notInserted', { name: saved.fileName }));
      return false;
    },
    [editor, upload, t, percent, fail, place, queryClient, page.workspaceId],
  );

  /** The workspace's limits that apply now, read fresh; `null` when they cannot be read (the server then decides). */
  const readLimits = useCallback(async (): Promise<AttachmentLimits | null> => {
    try {
      return await queryClient.fetchQuery(workspaceAttachmentLimitsQuery(page.workspaceId));
    } catch {
      return null;
    }
  }, [queryClient, page.workspaceId]);

  /** Uploads the files of one action and inserts them at `pos` (a drop position or the cursor). */
  const start = useCallback(
    (files: readonly File[], pos: number) => {
      if (!editor || editor.isDestroyed || files.length === 0) {
        return;
      }
      const accepted = files.slice(0, MAX_FILES_PER_UPLOAD);
      if (files.length > accepted.length) {
        setSkipped(files.length - accepted.length);
      }
      nextId += 1;
      const placeholder = `wiki-upload-${nextId}`;
      const element = document.createElement('span');
      element.className = 'tf-wiki-upload-placeholder';
      element.contentEditable = 'false';
      element.setAttribute('data-wiki-upload-placeholder', '');
      element.textContent = t('files.upload.waiting', { name: accepted[0]?.name ?? '' });
      addPlaceholder(editor.view, placeholder, pos, element);
      setPending((count) => count + 1);
      const run = async () => {
        let added = 0;
        try {
          if (live.current) {
            setAnnouncement('');
          }
          const limits = await readLimits();
          const verdicts = preCheckUploads(accepted.map((file) => file.size), limits);
          // What a server 413 is explained with: this read, or the last one that succeeded.
          const maxBytes =
            limits?.maxFileSizeBytes ??
            queryClient.getQueryData(workspaceAttachmentLimitsQuery(page.workspaceId).queryKey)?.maxFileSizeBytes ??
            null;
          for (const [index, file] of accepted.entries()) {
            if (!live.current) {
              return;
            }
            setCurrent({ fileName: file.name, index: index + 1, total: accepted.length });
            if (await uploadOne(file, verdicts[index] ?? null, maxBytes, placeholder, element)) {
              added += 1;
            }
          }
        } finally {
          if (live.current) {
            setCurrent(null);
            setPending((count) => count - 1);
            if (added > 0) {
              setAnnouncement(t('files.upload.added', { count: added }));
            }
          }
          if (!editor.isDestroyed) {
            removePlaceholder(editor.view, placeholder);
          }
        }
      };
      // Whatever goes wrong in one action ends that action only: the queue never stays rejected (W12 review R6).
      queue.current = queue.current.then(run).catch(() => undefined);
    },
    [editor, t, uploadOne, readLimits, queryClient, page.workspaceId],
  );

  const dismiss = useCallback((id: number) => setFailures((list) => list.filter((item) => item.id !== id)), []);
  const dismissSkipped = useCallback(() => setSkipped(0), []);

  return { start, current, failures, dismiss, skipped, dismissSkipped, busy: pending > 0, announcement };
}
