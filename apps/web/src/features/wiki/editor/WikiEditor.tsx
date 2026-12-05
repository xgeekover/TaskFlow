import { Alert, Button, Group, Modal, Progress, Stack, Text } from '@mantine/core';
import { notifications } from '@mantine/notifications';
import { useQueryClient } from '@tanstack/react-query';
import type { Editor } from '@tiptap/core';
import { EditorContent, useEditor } from '@tiptap/react';
import { type ChangeEvent, type DragEvent, type KeyboardEvent, useCallback, useEffect, useRef, useState } from 'react';
import { useTranslation } from 'react-i18next';
import { useBlocker } from 'react-router';

import { ApiError } from '@/api/errors';
import { ConfirmDialog } from '@/components/ConfirmDialog';
import { ErrorAlert } from '@/components/ErrorAlert';
import type { WorkspaceRole } from '@/features/workspaces/api';
import { getCurrentLanguage, i18n } from '@/i18n/i18n';
import { formatNumber } from '@/lib/format';

import { type WikiDocument, type WikiPage, useSaveWikiContent, wikiPageQuery } from '../api';
import { transferredFiles, WikiUploadPlaceholders } from '../files/upload-placeholders';
import { useWikiUploadFailureText } from '../files/upload-errors';
import { MAX_FILES_PER_UPLOAD, useWikiFileUploads } from '../files/use-wiki-file-uploads';
import { WikiPageFiles } from '../files/WikiPageFiles';

import { MAX_REQUEST_BYTES, requestBytes, sizeLevel } from './document-size';
import { EditorToolbar } from './EditorToolbar';
import { LinkDialog } from './LinkDialog';
import type { PasteRefusal } from './paste/wiki-paste';
import { isApplePlatform, shortcutLabel } from './shortcuts';
import { wikiExtensions } from './wiki-schema';
import './wiki-content.css';

interface WikiEditorProps {
  page: WikiPage;
  /** My role in the page's workspace — the file panel offers "Delete" by it. */
  role: WorkspaceRole;
  /** Back to the read view (after a save, or when the user closes the editor without changes). */
  onClose: () => void;
}

/**
 * How long the size meter waits after the last change before it measures again: measuring serialises the whole
 * document, which near 1 MiB takes tens of milliseconds — too much for every keystroke (W10 review R5). A save always
 * measures exactly first.
 */
export const SIZE_METER_DELAY_MS = 300;

/**
 * A node's own path in a field error — `doc`, `doc.content[2]`, `doc.content[2].content[0]`… — not one of its
 * attributes (`….attrs.href`), its marks (`….marks[0]`), its type or its text.
 */
const NODE_PATH = /^doc(?:\.content\[\d+\])*$/;

/**
 * A 400 for one of the document limits of FR-355 (W10 review R6, narrowed by N2). The server
 * (`StreamingWikiDocumentCodec`) reports them on a node's own path:
 * - `TOO_LONG` on `doc`: more than 100,000 nodes; on a row or a cell: a table over 500 rows, 50 columns or 10,000 cells;
 * - `INVALID_VALUE` on a node: nesting deeper than 32. Every other `INVALID_VALUE` (an unknown or misplaced node type,
 *   a mark, a refused link or image address) is on `….type`, `….marks[i]…` or `….attrs.<name>`.
 * Anything else about the document — a refused `href`/`src`, a too-long `alt`, a missing attribute — keeps the generic
 * message: splitting the page would not help there.
 */
function isDocumentLimitError(error: unknown): boolean {
  return (
    error instanceof ApiError &&
    error.status === 400 &&
    error.code === 'VALIDATION_FAILED' &&
    error.fieldErrors.some(
      ({ field, code }) => field != null && NODE_PATH.test(field) && (code === 'TOO_LONG' || code === 'INVALID_VALUE'),
    )
  );
}

/** The draft as plain text for the clipboard (the conflict dialog and the 404 notice — FR-358 "내 초안 복사"). */
async function copyDraft(editor: Editor): Promise<boolean> {
  try {
    await navigator.clipboard.writeText(editor.getText({ blockSeparator: '\n\n' }));
    return true;
  } catch {
    return false;
  }
}

/**
 * The notice for a paste refused for the table limits (W11). The editor's extensions are made once, so the text is
 * looked up when the paste happens — in the language of that moment.
 */
function announcePasteRefusal({ rows, columns, cells }: PasteRefusal): void {
  const language = getCurrentLanguage();
  notifications.show({
    color: 'red',
    title: i18n.t('wiki:editor.paste.refusedTitle'),
    message: i18n.t('wiki:editor.paste.refused', {
      rows: formatNumber(rows, language),
      columns: formatNumber(columns, language),
      cells: formatNumber(cells, language),
    }),
  });
}

/**
 * The wiki page editor (FR-357, FR-358, ADR-013 §3.10): the shared TipTap schema with its Markdown input rules, the
 * toolbar, tables, the link dialog and an explicit save (the button or Mod+S — no autosave) that sends the page
 * `version` the edit started from.
 * - 409: the conflict dialog opens and the draft stays in the editor — keep editing, load the latest (after a
 *   confirmation, which drops the draft) or copy the draft. Nothing is ever overwritten silently.
 * - 404 on save (the page went to the trash meanwhile): a notice with a copy button; the draft stays.
 * - Unsaved changes, or files still uploading (W12 review R2): leaving inside the app asks first (router blocker),
 *   closing the tab too (`beforeunload`), and so does "Close"; leaving cancels the uploads still running.
 * - Size: the UTF-8 bytes of the request body are measured (after a pause in typing, and exactly before each save);
 *   from 90% a warning, above 1 MiB the save is blocked. A 400 for a document limit gets its own message.
 * - Edits typed while a save is on its way stay unsaved: a revision counter tells whether the saved document is still
 *   the one on screen (W10 review R1). The editor stays editable meanwhile.
 * - Mod+S and Mod+K work from the editor, its toolbar and the rest of the editing area down to the Save and Close
 *   buttons (W10 review N4), never from one of the dialogs (R12). Mod+Shift+S is TipTap's strikethrough, not a save
 *   (N1); a key something inside already handled (`defaultPrevented`) is left alone.
 * - Paste (W11): Excel/TSV and web tables become tables; a paste that would make a table cross FR-355's limits is
 *   refused, the page stays as it was, and a notification (`role="alert"`) says why and how large the table would be.
 * - Files (W12): dropped files go in where they were dropped (`posAtCoords`), pasted files and the toolbar's "Upload
 *   files" at the cursor — up to 10 per action, one after another, each behind a placeholder that is a decoration (not
 *   in the document). A raster image becomes an image (preview `src`, the file name as `alt`), anything else a download
 *   link named after the file. A refused upload inserts nothing and says why. These handlers are view props, so they
 *   run before the paste plugin's: a paste or drop without files is left to it (W11) untouched. A file dropped where
 *   ProseMirror finds no position (the frame's padding) goes in at the cursor instead of being opened by the browser
 *   (R9). The polite status line says which file is going up, then how many went in (R7). The page's file panel sits
 *   below the editor and counts the draft's references to a file it deletes.
 */
export function WikiEditor({ page, role, onClose }: WikiEditorProps) {
  const { t } = useTranslation('wiki');
  const { t: tCommon } = useTranslation();
  const { t: tApiErrors } = useTranslation('apiErrors');
  const queryClient = useQueryClient();
  const save = useSaveWikiContent(page.workspaceId);
  const [baseVersion, setBaseVersion] = useState(page.version);
  const [dirty, setDirty] = useState(false);
  const [bytes, setBytes] = useState(() => requestBytes(page.version, page.doc));
  const [linkOpen, setLinkOpen] = useState(false);
  const [conflict, setConflict] = useState(false);
  const [confirmLatest, setConfirmLatest] = useState(false);
  const [gone, setGone] = useState(false);
  const [saveError, setSaveError] = useState<unknown>(null);
  const [confirmClose, setConfirmClose] = useState(false);
  /** Bumped by every change of the document; a save remembers it to know whether it saved what is on screen. */
  const revision = useRef(0);
  const meterTimer = useRef<ReturnType<typeof setTimeout> | undefined>(undefined);
  const shortcutScope = useRef<HTMLDivElement>(null);
  const fileInput = useRef<HTMLInputElement>(null);
  /** The upload starter of the latest render — the editor's props are made once and call it through this ref. */
  const startUploads = useRef<(files: readonly File[], pos: number) => void>(() => undefined);

  const editor = useEditor({
    extensions: [...wikiExtensions({ onPasteRefused: announcePasteRefusal }), WikiUploadPlaceholders],
    content: page.doc,
    injectCSS: false,
    shouldRerenderOnTransaction: false,
    editorProps: {
      attributes: {
        class: 'tf-wiki-content tf-wiki-content-editable',
        role: 'textbox',
        'aria-multiline': 'true',
        'aria-label': t('editor.label'),
      },
      handleDrop: (view, event, slice) => {
        const files = transferredFiles(event.dataTransfer, slice);
        if (files.length === 0) {
          return false;
        }
        const at = view.posAtCoords({ left: event.clientX, top: event.clientY });
        startUploads.current(files, at?.pos ?? view.state.selection.from);
        return true;
      },
      handlePaste: (view, event, slice) => {
        const files = transferredFiles(event.clipboardData, slice);
        if (files.length === 0) {
          return false;
        }
        startUploads.current(files, view.state.selection.from);
        return true;
      },
    },
    onUpdate: ({ editor: current }) => {
      revision.current += 1;
      setDirty(true);
      clearTimeout(meterTimer.current);
      meterTimer.current = setTimeout(() => {
        if (!current.isDestroyed) {
          setBytes(requestBytes(baseVersion, current.getJSON()));
        }
      }, SIZE_METER_DELAY_MS);
    },
  });

  useEffect(() => {
    const timer = meterTimer;
    return () => clearTimeout(timer.current);
  }, []);

  const uploads = useWikiFileUploads(editor, page);
  const uploadFailureText = useWikiUploadFailureText();
  useEffect(() => {
    startUploads.current = uploads.start;
  }, [uploads.start]);

  const level = sizeLevel(bytes);

  const doSave = useCallback(() => {
    if (!editor || save.isPending) {
      return;
    }
    clearTimeout(meterTimer.current);
    const doc = editor.getJSON();
    const size = requestBytes(baseVersion, doc);
    setBytes(size);
    if (sizeLevel(size) === 'over') {
      return; // the size notice says why; the server would answer 413
    }
    const savedRevision = revision.current;
    setSaveError(null);
    save.mutate(
      { pageId: page.id, version: baseVersion, doc: doc as WikiDocument },
      {
        onSuccess: (saved) => {
          setBaseVersion(saved.version);
          // Changes typed while the request was on its way are not in the saved document: they stay unsaved.
          if (revision.current === savedRevision) {
            setDirty(false);
          }
          notifications.show({ message: t('editor.saved'), color: 'green' });
        },
        onError: (error) => {
          if (error instanceof ApiError && error.status === 409) {
            setConflict(true);
          } else if (error instanceof ApiError && error.status === 404) {
            setGone(true);
          } else {
            setSaveError(error);
          }
        },
      },
    );
  }, [editor, save, baseVersion, page.id, t]);

  /** Leaving now would lose something: unsaved changes, or files still uploading (cancelled on leaving — R2). */
  const guarded = dirty || uploads.busy;
  /** Nothing unsaved, only uploads running: the leave confirmation is about cancelling them. */
  const uploadsOnly = uploads.busy && !dirty;

  const blocker = useBlocker(
    ({ currentLocation, nextLocation }) =>
      guarded && (currentLocation.pathname !== nextLocation.pathname || currentLocation.search !== nextLocation.search),
  );

  useEffect(() => {
    if (!guarded) {
      return undefined;
    }
    const warn = (event: BeforeUnloadEvent) => {
      event.preventDefault();
      event.returnValue = '';
    };
    window.addEventListener('beforeunload', warn);
    return () => window.removeEventListener('beforeunload', warn);
  }, [guarded]);

  if (!editor) {
    return null;
  }

  const onKeyDown = (event: KeyboardEvent<HTMLDivElement>) => {
    if (!(event.metaKey || event.ctrlKey) || event.altKey) {
      return;
    }
    // Mod+Shift+S is strikethrough (TipTap's Strike — ProseMirror has already applied it and prevented the default):
    // neither that nor any other key an inner handler took is a save or a link (W10 review N1).
    if (event.shiftKey || event.defaultPrevented) {
      return;
    }
    // Behind the structure (the dialogs are outside the scope): React events bubble through portals, so a key pressed
    // in anything portaled from inside the scope would arrive here as well.
    if (!(event.target instanceof Node) || !shortcutScope.current?.contains(event.target)) {
      return;
    }
    const key = event.key.toLowerCase();
    if (key === 's') {
      event.preventDefault();
      doSave();
    } else if (key === 'k') {
      event.preventDefault();
      setLinkOpen(true);
    }
  };

  const copy = async () => {
    const copied = await copyDraft(editor);
    notifications.show({
      message: t(copied ? 'editor.copied' : 'editor.copyFailed'),
      color: copied ? 'green' : 'red',
    });
  };

  const loadLatest = async () => {
    const latest = await queryClient.fetchQuery({ ...wikiPageQuery(page.workspaceId, page.id), staleTime: 0 });
    clearTimeout(meterTimer.current);
    editor.commands.setContent(latest.doc, { emitUpdate: false });
    setBaseVersion(latest.version);
    setBytes(requestBytes(latest.version, latest.doc));
    setDirty(false);
    setConflict(false);
    setConfirmLatest(false); // the confirmation closes itself only on cancel (ConfirmDialog — W10 review R2)
  };

  const pickFiles = (event: ChangeEvent<HTMLInputElement>) => {
    const files = Array.from(event.currentTarget.files ?? []);
    // The same file can be picked again right away (the input only reports a change).
    event.currentTarget.value = '';
    uploads.start(files, editor.state.selection.from);
  };

  /** Files dragged over the frame may be dropped there (else the browser would open a file dropped on its padding). */
  const allowFileDrop = (event: DragEvent<HTMLDivElement>) => {
    if (Array.from(event.dataTransfer.types).includes('Files')) {
      event.preventDefault();
    }
  };

  /**
   * A file drop ProseMirror did not take — no document position under the pointer (the frame's padding, below the
   * last block) — goes in at the cursor rather than to the browser, which would open the file and leave the page (R9).
   */
  const dropOutsideText = (event: DragEvent<HTMLDivElement>) => {
    const files = Array.from(event.dataTransfer.files);
    if (event.isDefaultPrevented() || files.length === 0) {
      return;
    }
    event.preventDefault();
    uploads.start(files, editor.state.selection.from);
  };

  const close = () => {
    if (guarded) {
      setConfirmClose(true);
    } else {
      onClose();
    }
  };

  return (
    <Stack gap="sm">
      {/* The shortcut scope: the whole editing area down to the Save and Close buttons (N4). The dialogs below are
          React children of the outer Stack only, so their keys never reach onKeyDown (R12). */}
      <Stack gap="sm" ref={shortcutScope} onKeyDown={onKeyDown}>
        <EditorToolbar editor={editor} onLink={() => setLinkOpen(true)} onUpload={() => fileInput.current?.click()} />
        <input
          ref={fileInput}
          type="file"
          multiple
          hidden
          tabIndex={-1}
          aria-label={t('files.upload.inputLabel')}
          onChange={pickFiles}
        />
        <Text size="sm" c="dimmed" aria-live="polite">
          {uploads.current ? t('files.upload.status', { ...uploads.current }) : uploads.announcement}
        </Text>
        {uploads.skipped > 0 ? (
          <Alert
            color="yellow"
            role="alert"
            withCloseButton
            onClose={uploads.dismissSkipped}
            closeButtonLabel={tCommon('actions.close')}
          >
            {t('files.upload.tooMany', { max: MAX_FILES_PER_UPLOAD, count: uploads.skipped })}
          </Alert>
        ) : null}
        {uploads.failures.map((item) => {
          const { message, traceId } = uploadFailureText(item.failure, item.fileName);
          return (
            <Alert
              key={item.id}
              color="red"
              role="alert"
              withCloseButton
              onClose={() => uploads.dismiss(item.id)}
              closeButtonLabel={t('files.upload.dismissFor', { name: item.fileName })}
            >
              <Text size="sm">{message}</Text>
              {traceId ? (
                <Text size="xs" c="dimmed">
                  {tApiErrors('traceId', { traceId })}
                </Text>
              ) : null}
            </Alert>
          );
        })}
        {/* Only a drop target for files (R9): the editing itself is the textbox inside. */}
        <div className="tf-wiki-editor-frame" onDragOver={allowFileDrop} onDrop={dropOutsideText}>
          <EditorContent editor={editor} />
        </div>
        <Stack gap={4}>
          <Progress
            value={Math.min(100, (bytes / MAX_REQUEST_BYTES) * 100)}
            color={level === 'ok' ? 'blue' : level === 'warn' ? 'yellow' : 'red'}
            aria-label={t('editor.size.label')}
            size="sm"
          />
          <Text size="xs" c="dimmed">
            {t('editor.size.value', { used: Math.ceil(bytes / 1024), max: MAX_REQUEST_BYTES / 1024 })}
          </Text>
          {level === 'warn' ? (
            <Alert color="yellow" title={t('editor.size.warnTitle')}>
              {t('editor.size.warn')}
            </Alert>
          ) : null}
          {level === 'over' ? (
            <Alert color="red" title={t('editor.size.overTitle')} role="alert">
              {t('editor.size.over')}
            </Alert>
          ) : null}
        </Stack>
        {gone ? (
          <Alert color="red" title={t('editor.gone.title')} role="alert">
            <Stack gap="xs">
              <Text size="sm">{t('editor.gone.body')}</Text>
              <Group>
                <Button size="xs" variant="default" onClick={() => void copy()}>
                  {t('editor.copyDraft')}
                </Button>
              </Group>
            </Stack>
          </Alert>
        ) : null}
        {saveError && isDocumentLimitError(saveError) ? (
          <ErrorAlert
            error={saveError}
            title={t('editor.limits.title')}
            overrides={{ VALIDATION_FAILED: 'wiki:editor.limits.body' }}
          />
        ) : saveError ? (
          <ErrorAlert error={saveError} />
        ) : null}
        <Group justify="space-between">
          <Text size="sm" c="dimmed" aria-live="polite">
            {dirty ? t('editor.unsaved', { shortcut: shortcutLabel('Mod+S', isApplePlatform()) }) : t('editor.noChanges')}
          </Text>
          <Group gap="sm">
            <Button variant="default" onClick={close}>
              {t('editor.close')}
            </Button>
            <Button onClick={doSave} loading={save.isPending} disabled={level === 'over' || gone}>
              {t('editor.save')}
            </Button>
          </Group>
        </Group>
      </Stack>

      <WikiPageFiles
        workspaceId={page.workspaceId}
        pageId={page.id}
        role={role}
        currentDoc={() => editor.getJSON()}
      />

      <LinkDialog editor={editor} opened={linkOpen} onClose={() => setLinkOpen(false)} />

      <Modal
        opened={conflict && !confirmLatest}
        onClose={() => setConflict(false)}
        title={t('editor.conflict.title')}
        // Closing keeps the draft too — the same as "keep my draft".
        closeButtonProps={{ 'aria-label': tCommon('actions.close') }}
      >
        <Stack gap="lg">
          <Text>{t('editor.conflict.body')}</Text>
          <Group justify="flex-end" gap="sm">
            <Button variant="default" onClick={() => void copy()}>
              {t('editor.copyDraft')}
            </Button>
            <Button variant="default" color="red" onClick={() => setConfirmLatest(true)}>
              {t('editor.conflict.loadLatest')}
            </Button>
            <Button onClick={() => setConflict(false)} data-autofocus>
              {t('editor.conflict.keep')}
            </Button>
          </Group>
        </Stack>
      </Modal>

      <ConfirmDialog
        opened={confirmLatest}
        targetKey={`latest-${page.id}`}
        title={t('editor.conflict.confirmTitle')}
        confirmLabel={t('editor.conflict.loadLatest')}
        danger
        onConfirm={loadLatest}
        onClose={() => setConfirmLatest(false)}
        focusAfterSuccess={() => editor.view.dom}
      >
        <Text>{t('editor.conflict.confirmBody')}</Text>
      </ConfirmDialog>

      <ConfirmDialog
        opened={blocker.state === 'blocked' || confirmClose}
        targetKey={`leave-${page.id}`}
        title={t(uploadsOnly ? 'editor.leave.uploadingTitle' : 'editor.leave.title')}
        confirmLabel={t(uploadsOnly ? 'editor.leave.uploadingConfirm' : 'editor.leave.confirm')}
        danger
        onConfirm={() => {
          setDirty(false);
          if (blocker.state === 'blocked') {
            blocker.proceed();
          } else {
            setConfirmClose(false);
            onClose();
          }
          return Promise.resolve();
        }}
        onClose={() => {
          if (blocker.state === 'blocked') {
            blocker.reset();
          }
          setConfirmClose(false);
        }}
      >
        <Stack gap="xs">
          {uploadsOnly ? null : <Text>{t('editor.leave.body')}</Text>}
          {uploads.busy ? <Text>{t('editor.leave.uploading')}</Text> : null}
        </Stack>
      </ConfirmDialog>
    </Stack>
  );
}
