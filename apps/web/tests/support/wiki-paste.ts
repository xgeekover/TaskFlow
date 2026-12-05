import { readFileSync } from 'node:fs';
import { dirname, resolve } from 'node:path';
import { fileURLToPath } from 'node:url';

import { fireEvent } from '@testing-library/react';
import type { Editor } from '@tiptap/core';

/** What a clipboard holds for a paste: the text/html and text/plain flavours (either may be missing), and others. */
export interface ClipboardFlavours {
  html?: string;
  text?: string;
  /** Any other flavour by its type — VS Code's `vscode-editor-data`, for one. */
  other?: Record<string, string>;
  /** Files on the clipboard or dragged in (screenshots, files from the desktop — W12). */
  files?: File[];
}

function dataTransfer(clipboard: ClipboardFlavours) {
  const flavours: Record<string, string> = {
    'text/html': clipboard.html ?? '',
    'text/plain': clipboard.text ?? '',
    ...clipboard.other,
  };
  return {
    getData: (type: string) => flavours[type] ?? '',
    types: [
      ...Object.keys(flavours).filter((type) => flavours[type] !== ''),
      ...((clipboard.files ?? []).length > 0 ? ['Files'] : []),
    ],
    files: clipboard.files ?? [],
    items: [],
  };
}

const FIXTURES = resolve(dirname(fileURLToPath(import.meta.url)), '../features/wiki/editor/paste/fixtures');

/** A clipboard fixture of `tests/features/wiki/editor/paste/fixtures` (see its README), byte for byte. */
export function pasteFixture(name: string): string {
  return readFileSync(resolve(FIXTURES, name), 'utf8');
}

/** The Excel range fixture: Excel's text/html and its text/plain TSV of the same cells. */
export function excelClipboard(): ClipboardFlavours {
  return { html: pasteFixture('excel-range.html'), text: pasteFixture('excel-range.txt') };
}

/** The web page fixture: a paragraph with one link carrying `rel`, `target`, `class`, `title` and `style`. */
export function webPageClipboard(): ClipboardFlavours {
  return { html: pasteFixture('web-page-link.html'), text: pasteFixture('web-page-link.txt') };
}

/**
 * Pastes the way a browser does: a `paste` event with `clipboardData` on the editable element. ProseMirror's own paste
 * handler reads it — `transformPastedHTML`, the parse into the schema, then the `handlePaste` props — so the whole
 * path runs (jsdom has no `DataTransfer`, so `clipboardData` is a stand-in with `getData`). Returns whether the
 * event's default was prevented, i.e. whether the editor took the paste instead of the browser.
 */
export function paste(editor: Editor, clipboard: ClipboardFlavours): boolean {
  const event = new Event('paste', { bubbles: true, cancelable: true });
  Object.defineProperty(event, 'clipboardData', { value: dataTransfer(clipboard) });
  editor.view.dom.dispatchEvent(event);
  return event.defaultPrevented;
}

/**
 * Drops content from outside the editor (another page, another program) at document position `at`: a `drop` event with
 * `dataTransfer` on the editable element, read by ProseMirror's own drop handler — `transformPastedHTML`, the parse,
 * `transformPasted`, then the `handleDrop` props, and ProseMirror's insertion when none takes it. jsdom has no layout,
 * so the view's `posAtCoords` is pointed at `at` for the drop (the only stand-in). Returns whether the event's default
 * was prevented (the editor took the drop, inserting or refusing it).
 */
export function drop(editor: Editor, clipboard: ClipboardFlavours, at: number): boolean {
  const { view } = editor;
  const posAtCoords = view.posAtCoords.bind(view);
  view.posAtCoords = () => ({ pos: at, inside: -1, affinity: 1 });
  try {
    const event = new Event('drop', { bubbles: true, cancelable: true });
    Object.defineProperty(event, 'dataTransfer', { value: dataTransfer(clipboard) });
    Object.assign(event, { clientX: 1, clientY: 1 });
    view.dom.dispatchEvent(event);
    return event.defaultPrevented;
  } finally {
    view.posAtCoords = posAtCoords;
  }
}

/**
 * Mod+Shift+V: Shift and the shortcut go down, the paste event arrives while they are held, then the keys go up — the
 * key events ProseMirror (and the wiki paste plugin) read to decide that a paste is plain text.
 */
export function pasteWithShift(editor: Editor, clipboard: ClipboardFlavours): boolean {
  const dom = editor.view.dom;
  fireEvent.keyDown(dom, { key: 'Shift', code: 'ShiftLeft', keyCode: 16, shiftKey: true });
  fireEvent.keyDown(dom, { key: 'V', code: 'KeyV', keyCode: 86, shiftKey: true, ctrlKey: true });
  const prevented = paste(editor, clipboard);
  fireEvent.keyUp(dom, { key: 'V', code: 'KeyV', keyCode: 86, shiftKey: true, ctrlKey: true });
  fireEvent.keyUp(dom, { key: 'Shift', code: 'ShiftLeft', keyCode: 16 });
  return prevented;
}

/** Tab-separated text of `rows` × `columns` cells (`r1c1` …), each row ended by CRLF like Excel's. */
export function tsv(rows: number, columns: number): string {
  return Array.from(
    { length: rows },
    (_, row) => `${Array.from({ length: columns }, (__, column) => `r${row + 1}c${column + 1}`).join('\t')}\r\n`,
  ).join('');
}
