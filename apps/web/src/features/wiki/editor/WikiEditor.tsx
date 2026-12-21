import { Alert, Box, Button, Group, List, Modal, Progress, Stack, Text, Textarea, VisuallyHidden } from '@mantine/core';
import { notifications } from '@mantine/notifications';
import { useQuery, useQueryClient } from '@tanstack/react-query';
import type { JSONContent } from '@tiptap/core';
import { EditorContent, useEditor } from '@tiptap/react';
import { type ChangeEvent, type DragEvent, type KeyboardEvent, useCallback, useEffect, useId, useRef, useState } from 'react';
import { flushSync } from 'react-dom';
import { useTranslation } from 'react-i18next';
import { useBlocker } from 'react-router';

import { ApiError } from '@/api/errors';
import { ConfirmDialog } from '@/components/ConfirmDialog';
import { ErrorAlert } from '@/components/ErrorAlert';
import { useFormatters } from '@/features/account/use-formatters';
import { remainingQuotaBytes, workspaceAttachmentLimitsQuery } from '@/features/attachments/limits';
import type { WorkspaceRole } from '@/features/workspaces/api';
import { getCurrentLanguage, i18n } from '@/i18n/i18n';
import { formatNumber } from '@/lib/format';

import { type WikiDocument, type WikiPage, useSaveWikiContent, wikiPageQuery } from '../api';
import { transferredFiles, UPLOAD_TARGETS_RESET, WikiUploadPlaceholders } from '../files/upload-placeholders';
import { useWikiUploadFailureText } from '../files/upload-errors';
import { MAX_FILES_PER_UPLOAD, useWikiFileUploads } from '../files/use-wiki-file-uploads';
import { WikiPageFiles } from '../files/WikiPageFiles';

import { MAX_REQUEST_BYTES, requestBytes, sizeLevel } from './document-size';
import { EditorToolbar } from './EditorToolbar';
import { LinkDialog } from './LinkDialog';
import { replaceDocument } from './markdown/replace-document';
import {
  docToMarkdown,
  hasMarkdownLosses,
  MARKDOWN_LOSS_KINDS,
  MAX_MARKDOWN_HTML_TAGS,
  MAX_MARKDOWN_NESTING,
  MarkdownConversionError,
  type MarkdownLosses,
  markdownLosses,
  markdownToDoc,
  markdownTooLarge,
  utf8Length,
} from './markdown/wiki-markdown';
import type { PasteRefusal } from './paste/wiki-paste';
import { isApplePlatform, shortcutLabel, shortcutLetter } from './shortcuts';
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

/**
 * The draft for the clipboard (the conflict dialog and the 404 notice — FR-358 "내 초안 복사"): as Markdown since W13
 * (the Markdown view's text as it stands, or the rich text converted), and as plain text when the conversion fails.
 * Resolves to what was copied, or null when the clipboard refused.
 */
async function copyDraft(markdown: () => string, plainText: () => string): Promise<'markdown' | 'text' | null> {
  let text: string;
  let kind: 'markdown' | 'text';
  try {
    text = markdown();
    kind = 'markdown';
  } catch {
    text = plainText();
    kind = 'text';
  }
  try {
    await navigator.clipboard.writeText(text);
    return kind;
  } catch {
    return null;
  }
}

/** The bound a Markdown conversion error names (`{{max}}` in its text). */
const MARKDOWN_ERROR_MAX: Partial<Record<MarkdownConversionError['reason'], number>> = {
  tooDeep: MAX_MARKDOWN_NESTING,
  tooManyTags: MAX_MARKDOWN_HTML_TAGS,
};

/** What the editor is showing: the rich-text editor, or the Markdown source of the page (card W13). */
type EditorMode = 'rich' | 'markdown';

/** The Markdown text the view was opened (or last committed) with, and whether opening it flattened the document. */
interface MarkdownBaseline {
  text: string;
  flattened: boolean;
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
 *   buttons (W10 review N4), never from one of the dialogs (R12) — on non-Latin layouts too, by the key code (R-C3-4).
 *   Mod+Shift+S is TipTap's strikethrough, not a save (N1) — from the toolbar and the Save/Close row as well (R-C3-1);
 *   a key something inside already handled (`defaultPrevented`) is left alone.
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
  const [mode, setMode] = useState<EditorMode>('rich');
  /** The Markdown view's text (card W13) — the document itself stays in the editor until the text is committed. */
  const [markdown, setMarkdown] = useState('');
  /** What GFM cannot hold, while the flattening warning asks before the Markdown view opens. */
  const [flattenPrompt, setFlattenPrompt] = useState<MarkdownLosses | null>(null);
  const [markdownError, setMarkdownError] = useState<MarkdownConversionError['reason'] | null>(null);
  /** Links and images the last Markdown conversion left out (`url-policy` refused their address). */
  const [refused, setRefused] = useState(0);
  const baseline = useRef<MarkdownBaseline | null>(null);
  const toggleHintId = useId();
  const source = useRef<HTMLTextAreaElement>(null);
  /** Set when the Markdown view closes, so the focus goes back to the rich-text editor. */
  const focusEditorNext = useRef(false);
  /** Bumped by every change of the document; a save remembers it to know whether it saved what is on screen. */
  const revision = useRef(0);
  /**
   * Whether the editor's document itself — not the Markdown view's text — differs from the saved version, and its own
   * change counter: what "Discard Markdown edits" returns to (W14, W13 review F2).
   */
  const docDirty = useRef(false);
  const docRevision = useRef(0);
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
      docRevision.current += 1;
      docDirty.current = true;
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
  // The hint near the upload control (D-149): the wiki's effective per-file limit and the storage left, when known.
  const uploadLimits = useQuery(workspaceAttachmentLimitsQuery(page.workspaceId));
  const { fileSize } = useFormatters();
  useEffect(() => {
    startUploads.current = uploads.start;
  }, [uploads.start]);

  const level = sizeLevel(bytes);

  /**
   * The Markdown view's text into the editor (closing the view, or saving from it — W13): converted, brought into the
   * §3.5 ranges and put in as one undo step of its own. Nothing happens while the text is still the one the view opened
   * with and opening it flattened nothing. False when the text cannot become a document: the view stays and says why.
   */
  const commitMarkdown = useCallback((): boolean => {
    if (!editor) {
      return false;
    }
    const base = baseline.current;
    if (base !== null && base.text === markdown && !base.flattened) {
      return true;
    }
    let converted;
    try {
      converted = markdownToDoc(markdown, editor.schema);
    } catch (error) {
      const reason = error instanceof MarkdownConversionError ? error.reason : 'invalid';
      if (reason === 'tooLarge') {
        // Not converted at all (W13 review R3): the size block shows the text's own size, which is already over.
        clearTimeout(meterTimer.current);
        setBytes(utf8Length(markdown));
      }
      setMarkdownError(reason);
      return false;
    }
    if (!replaceDocument(editor, converted.doc)) {
      setMarkdownError('nestedTable');
      return false;
    }
    baseline.current = { text: markdown, flattened: false };
    setMarkdownError(null);
    setRefused(converted.refused);
    return true;
  }, [editor, markdown]);

  const doSave = useCallback(() => {
    if (!editor || save.isPending) {
      return;
    }
    // In the Markdown view the text becomes the document first; the save below is the same as from rich text.
    if (mode === 'markdown' && !commitMarkdown()) {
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
    const savedDocRevision = docRevision.current;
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
          if (docRevision.current === savedDocRevision) {
            docDirty.current = false;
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
  }, [editor, save, baseVersion, page.id, t, mode, commitMarkdown]);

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

  useEffect(() => {
    if (mode === 'markdown') {
      source.current?.focus();
    } else if (focusEditorNext.current) {
      focusEditorNext.current = false;
      editor?.commands.focus();
    }
  }, [mode, editor]);

  if (!editor) {
    return null;
  }

  const onKeyDown = (event: KeyboardEvent<HTMLDivElement>) => {
    if (!(event.metaKey || event.ctrlKey) || event.altKey) {
      return;
    }
    // A key an inner handler took is neither a save nor a link (W10 review N1) — in the editor that includes
    // Mod+Shift+S, which ProseMirror has already struck through with (TipTap's Strike) and prevented.
    if (event.defaultPrevented) {
      return;
    }
    // Behind the structure (the dialogs are outside the scope): React events bubble through portals, so a key pressed
    // in anything portaled from inside the scope would arrive here as well.
    if (!(event.target instanceof Node) || !shortcutScope.current?.contains(event.target)) {
      return;
    }
    // On a non-Latin layout `key` is the layout's letter: the key code names S and K (R-C3-4).
    const key = shortcutLetter(event.nativeEvent);
    if (event.shiftKey) {
      // Mod+Shift+S is strikethrough, never a save. From the toolbar or the Save/Close row ProseMirror never sees the
      // key, so it strikes the editor's selection through here, and the browser does nothing with it (R-C3-1).
      const mod = isApplePlatform() ? event.metaKey && !event.ctrlKey : event.ctrlKey && !event.metaKey;
      if (key === 's' && mod && mode === 'rich' && !editor.view.dom.contains(event.target)) {
        event.preventDefault();
        editor.chain().toggleStrike().run();
      }
      return;
    }
    if (key === 's') {
      event.preventDefault();
      doSave();
    } else if (key === 'k' && mode === 'rich') {
      event.preventDefault();
      setLinkOpen(true);
    }
  };

  const copy = async () => {
    const copied = await copyDraft(
      () => (mode === 'markdown' ? markdown : docToMarkdown(editor.getJSON())),
      () => editor.getText({ blockSeparator: '\n\n' }),
    );
    notifications.show({
      message: t(copied === 'markdown' ? 'editor.copied' : copied === 'text' ? 'editor.copiedText' : 'editor.copyFailed'),
      color: copied ? 'green' : 'red',
    });
  };

  /** Opens the Markdown view on the document as it is (after the flattening warning, when it had to ask — W13). */
  const openMarkdown = (flattening: boolean) => {
    let text: string;
    try {
      text = docToMarkdown(editor.getJSON());
    } catch {
      // The rich text stays as it is, and so does the view (W13 review R6).
      notifications.show({ color: 'red', message: t('editor.markdown.openFailed') });
      return;
    }
    baseline.current = { text, flattened: flattening };
    setMarkdown(text);
    setMarkdownError(null);
    setRefused(0);
    setMode('markdown');
  };

  const toggleMode = () => {
    // Announced as unavailable (aria-disabled) but still focusable, so its reason can be read (W13 review R5).
    if (uploads.busy) {
      return;
    }
    if (mode === 'markdown') {
      if (commitMarkdown()) {
        focusEditorNext.current = true;
        setMode('rich');
      }
      return;
    }
    const losses = markdownLosses(editor.getJSON());
    if (hasMarkdownLosses(losses)) {
      setFlattenPrompt(losses);
    } else {
      openMarkdown(false);
    }
  };

  /**
   * "Discard Markdown edits" (W14, W13 review F2 — Queen decision): back to the rich-text document as the Markdown view
   * found it, or as its last commit (a save from the view) left it — nothing of the text is converted or put in, so the
   * document, its undo history and whether it is unsaved are what they were. The way out of a text that cannot become a
   * document (a bound, code that trips `tooDeep`), also after the flattening warning, which otherwise forces a commit.
   */
  const discardMarkdown = () => {
    clearTimeout(meterTimer.current);
    baseline.current = null;
    setMarkdownError(null);
    setDirty(docDirty.current);
    setBytes(requestBytes(baseVersion, editor.getJSON()));
    focusEditorNext.current = true;
    setMode('rich');
  };

  const editMarkdown = (event: ChangeEvent<HTMLTextAreaElement>) => {
    const text = event.currentTarget.value;
    setMarkdown(text);
    revision.current += 1;
    setDirty(true);
    clearTimeout(meterTimer.current);
    meterTimer.current = setTimeout(() => {
      // A text already larger than a save may be is not converted at all: its own size shows the block (R3).
      if (markdownTooLarge(text)) {
        setBytes(utf8Length(text));
        return;
      }
      try {
        setBytes(requestBytes(baseVersion, markdownToDoc(text).doc));
      } catch {
        // A text that cannot become a document is reported when it is committed.
      }
    }, SIZE_METER_DELAY_MS);
  };

  /** Files are uploaded in rich text only; one dropped on the Markdown field must not be opened by the browser. */
  const refuseFileDrop = (event: DragEvent<HTMLTextAreaElement>) => {
    if (Array.from(event.dataTransfer.types).includes('Files')) {
      event.preventDefault();
    }
  };

  /** The draft the file panel counts references in: the Markdown view's text when it can be converted. */
  const currentDoc = (): JSONContent => {
    if (mode === 'markdown') {
      try {
        return markdownToDoc(markdown).doc;
      } catch {
        // fall back to the editor's document
      }
    }
    return editor.getJSON();
  };

  const loadLatest = async () => {
    const latest = await queryClient.fetchQuery({ ...wikiPageQuery(page.workspaceId, page.id), staleTime: 0 });
    clearTimeout(meterTimer.current);
    // The only change that takes the uploads' places away: they were places in the dropped draft (W12 review R11).
    editor.chain().setMeta(UPLOAD_TARGETS_RESET, true).setContent(latest.doc, { emitUpdate: false }).run();
    setBaseVersion(latest.version);
    setBytes(requestBytes(latest.version, latest.doc));
    setDirty(false);
    docDirty.current = false;
    setConflict(false);
    setConfirmLatest(false); // the confirmation closes itself only on cancel (ConfirmDialog — W10 review R2)
    // The latest version is shown in rich text: a Markdown view of the dropped draft would no longer match it (W13).
    baseline.current = null;
    setMarkdownError(null);
    setRefused(0);
    setMode('rich');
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
   * It is the paste of the same transfer at the cursor (R14): ProseMirror reads its HTML as for any paste (the paste
   * cleaner, the schema) and the editor's paste handler applies the files rule — the files go up unless the HTML holds
   * content (Excel cells with a picture of them), which then goes in as that paste would, never the cells' picture.
   */
  const dropOutsideText = (event: DragEvent<HTMLDivElement>) => {
    if (event.isDefaultPrevented() || event.dataTransfer.files.length === 0) {
      return;
    }
    event.preventDefault();
    const asPaste = new Event('paste', { cancelable: true });
    Object.defineProperty(asPaste, 'clipboardData', { value: event.dataTransfer });
    editor.view.pasteHTML(event.dataTransfer.getData('text/html'), asPaste as ClipboardEvent);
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
        <Group justify="space-between" align="flex-start" gap="sm" wrap="nowrap">
          <Box flex={1} miw={0}>
            {mode === 'rich' ? (
              <EditorToolbar editor={editor} onLink={() => setLinkOpen(true)} onUpload={() => fileInput.current?.click()} />
            ) : null}
          </Box>
          {/* Not a toolbar item: it stays while the Markdown view hides the formatting toolbar. */}
          <Button
            size="compact-sm"
            variant={mode === 'markdown' ? 'filled' : 'default'}
            aria-pressed={mode === 'markdown'}
            aria-disabled={uploads.busy || undefined}
            data-disabled={uploads.busy || undefined}
            aria-describedby={toggleHintId}
            title={uploads.busy ? t('editor.markdown.busy') : undefined}
            onClick={toggleMode}
          >
            {t('editor.markdown.toggle')}
          </Button>
          {mode === 'markdown' ? (
            <Button size="compact-sm" variant="default" onClick={discardMarkdown}>
              {t('editor.markdown.discard')}
            </Button>
          ) : null}
          {/* Always there, so a keyboard or screen-reader user hears why the toggle is unavailable (R5). */}
          <VisuallyHidden id={toggleHintId}>
            {t(uploads.busy ? 'editor.markdown.busy' : 'editor.markdown.toggleHint')}
          </VisuallyHidden>
        </Group>
        <input
          ref={fileInput}
          type="file"
          multiple
          hidden
          tabIndex={-1}
          aria-label={t('files.upload.inputLabel')}
          onChange={pickFiles}
        />
        {mode === 'rich' && uploadLimits.data ? (
          <Text size="sm">
            {t('files.upload.limitsHint', {
              maxFile: fileSize(uploadLimits.data.maxFileSizeBytes),
              remaining: fileSize(remainingQuotaBytes(uploadLimits.data)),
            })}
          </Text>
        ) : null}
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
        <div
          className="tf-wiki-editor-frame"
          style={mode === 'markdown' ? { display: 'none' } : undefined}
          onDragOver={allowFileDrop}
          onDrop={dropOutsideText}
        >
          <EditorContent editor={editor} />
        </div>
        {mode === 'markdown' ? (
          <Textarea
            ref={source}
            label={t('editor.markdown.sourceLabel')}
            description={t('editor.markdown.hint')}
            value={markdown}
            onChange={editMarkdown}
            onDragOver={refuseFileDrop}
            onDrop={refuseFileDrop}
            // The reason is the field's error, linked to it (aria-describedby) and announced once (role="alert") — R5.
            error={
              markdownError === null ? undefined : (
                <span role="alert">
                  {t(`editor.markdown.error.${markdownError}`, { max: MARKDOWN_ERROR_MAX[markdownError] })}
                </span>
              )
            }
            rows={20}
            spellCheck={false}
            autoCapitalize="off"
            autoComplete="off"
            classNames={{ input: 'tf-wiki-markdown-source' }}
          />
        ) : null}
        {refused > 0 ? (
          <Alert
            color="yellow"
            role="alert"
            withCloseButton
            onClose={() => setRefused(0)}
            closeButtonLabel={t('editor.markdown.dismiss')}
          >
            {t('editor.markdown.refused', { count: refused })}
          </Alert>
        ) : null}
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
        currentDoc={currentDoc}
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
        opened={flattenPrompt !== null}
        targetKey={`flatten-${page.id}`}
        title={t('editor.markdown.flatten.title')}
        confirmLabel={t('editor.markdown.flatten.confirm')}
        danger
        onConfirm={() => {
          // Rendered at once, so the dialog can hand the focus to the Markdown field.
          flushSync(() => {
            setFlattenPrompt(null);
            openMarkdown(true);
          });
          return Promise.resolve();
        }}
        onClose={() => setFlattenPrompt(null)}
        focusAfterSuccess={() => source.current}
      >
        <Stack gap="xs">
          <Text>{t('editor.markdown.flatten.body')}</Text>
          <List size="sm">
            {MARKDOWN_LOSS_KINDS.filter((kind) => (flattenPrompt?.[kind] ?? 0) > 0).map((kind) => (
              <List.Item key={kind}>{t(`editor.markdown.flatten.${kind}`, { count: flattenPrompt?.[kind] ?? 0 })}</List.Item>
            ))}
          </List>
        </Stack>
      </ConfirmDialog>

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
