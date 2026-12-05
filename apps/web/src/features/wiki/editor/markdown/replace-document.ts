import type { Editor, JSONContent } from '@tiptap/core';
import { closeHistory } from '@tiptap/pm/history';

/**
 * Puts a document made from the Markdown view into the editor as **one undo step of its own** (card W13, ADR-013
 * §3.10a): the step is closed on both sides, so it never joins the rich-text typing before it nor the typing after it
 * — one undo after coming back from Markdown reverts everything that was changed there (and the flattening), the next
 * one goes on with the rich-text history from before. A document equal to the editor's makes no step at all.
 *
 * Returns false when the editor refused the change (a transaction filter — the schema's no-table-in-a-table rule).
 * TipTap's trailing-node rule may add an empty paragraph after a last block that is not one (a table, an image).
 */
export function replaceDocument(editor: Editor, doc: JSONContent): boolean {
  const next = editor.schema.nodeFromJSON(doc);
  const { state } = editor;
  if (next.eq(state.doc)) {
    return true;
  }
  const transaction = closeHistory(state.tr.replaceWith(0, state.doc.content.size, next.content));
  editor.view.dispatch(transaction);
  // A refused transaction leaves the state as it was. (An accepted one may be followed by an appended one — TipTap's
  // trailing paragraph after a table, a list or an image at the end — so the result is not compared with `doc`.)
  if (editor.state.doc === state.doc) {
    return false;
  }
  // An empty step that only closes the event: the next keystroke starts a new undo step.
  editor.view.dispatch(closeHistory(editor.state.tr));
  return true;
}
