import type { Editor } from '@tiptap/core';
import { TextSelection } from '@tiptap/pm/state';

/**
 * jsdom has no layout: ProseMirror's scroll-into-view and coordinate lookups call `getClientRects`,
 * `getBoundingClientRect` and `elementFromPoint`, which jsdom leaves out. Empty rectangles are enough — no test here
 * measures positions. Installed once per test file (prototype patches only when missing).
 */
export function installProseMirrorDomStubs(): void {
  const emptyRect = () => ({ x: 0, y: 0, top: 0, left: 0, bottom: 0, right: 0, width: 0, height: 0, toJSON: () => ({}) });
  const emptyList = () => Object.assign([], { item: () => null });
  if (!('getClientRects' in Range.prototype)) {
    Object.defineProperty(Range.prototype, 'getClientRects', { configurable: true, value: emptyList });
  }
  if (!('getBoundingClientRect' in Range.prototype)) {
    Object.defineProperty(Range.prototype, 'getBoundingClientRect', { configurable: true, value: emptyRect });
  }
  if (!('elementFromPoint' in document)) {
    Object.defineProperty(document, 'elementFromPoint', { configurable: true, value: () => null });
  }
}

/**
 * Types `text` into the editor one character at a time the way a keyboard does: each character goes to the view's
 * `handleTextInput` props first (TipTap's input rules — `# `, `- `, `**b**` …) and is inserted as plain text when no
 * rule takes it.
 */
export function typeInto(editor: Editor, text: string): void {
  for (const char of text) {
    const { view } = editor;
    const { from, to } = view.state.selection;
    const insert = () => view.state.tr.insertText(char, from, to);
    const handled = view.someProp('handleTextInput', (handler) => handler(view, from, to, char, insert));
    if (!handled) {
      view.dispatch(insert());
    }
  }
}

/** Puts the cursor at the end of the document. */
export function cursorAtEnd(editor: Editor): void {
  const { state } = editor.view;
  editor.view.dispatch(state.tr.setSelection(TextSelection.atEnd(state.doc)));
}
