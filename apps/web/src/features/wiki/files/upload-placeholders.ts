import { Extension } from '@tiptap/core';
import type { Node as PmNode, Schema, Slice } from '@tiptap/pm/model';
import { type EditorState, Plugin, PluginKey, type Transaction } from '@tiptap/pm/state';
import { insertPoint } from '@tiptap/pm/transform';
import { Decoration, DecorationSet, type EditorView } from '@tiptap/pm/view';

import { imageText } from '../editor/normalise';
import { isAllowedHref, isAllowedImageSrc } from '../url-policy';

import { type WikiFile, wikiFileDownloadUrl, wikiFilePreviewUrl } from './api';

/**
 * Where an upload of the wiki editor will land (card W12): a position kept in this plugin's state — one per upload
 * action — and mapped through every change while the files go up, so typing, deleting or replacing text around it
 * moves it and never loses it (W12 review R1: a widget decoration mapped on its own is dropped when the character
 * beside it is deleted). The placeholder the user sees is a widget drawn from that position. Neither is a node — the
 * document (`getJSON()`, the saved page) holds nothing of it. Each file that arrives is inserted at the position, which
 * then moves on to just after what was inserted, so the files keep their order. Only "load the latest" loses the
 * position — its transaction carries {@link UPLOAD_TARGETS_RESET} (W14, W12 review R11): the files still arriving are
 * not inserted, and the editor says so. Every other change is mapped, a whole-document one too (Ctrl+A, then Delete,
 * Backspace or a paste): the position collapses onto what is left there and the file still goes in.
 */

const placeholderKey = new PluginKey<PlaceholderState>('wikiUploadPlaceholders');

/**
 * The transaction meta (value `true`) of the one change that takes the uploads' positions away: "load the latest"
 * replaces the draft with another version, so a file meant for a place in the draft has no place there (W12 review R11).
 */
export const UPLOAD_TARGETS_RESET = 'wikiUploadTargetsReset';

interface Target {
  /** The position in the current document, or null once a whole-document replace took it away. */
  pos: number | null;
  element: HTMLElement;
}

interface PlaceholderState {
  targets: ReadonlyMap<string, Target>;
  decorations: DecorationSet;
}

type PlaceholderAction =
  | { add: { id: string; pos: number; element: HTMLElement } }
  | { move: { id: string; pos: number } }
  | { remove: string };

const EMPTY: PlaceholderState = { targets: new Map(), decorations: DecorationSet.empty };

function clamp(pos: number, doc: PmNode): number {
  return Math.max(0, Math.min(pos, doc.content.size));
}

/** The widgets of the targets that still have a position — one element each, kept by its key across redraws. */
function draw(doc: PmNode, targets: ReadonlyMap<string, Target>): DecorationSet {
  const widgets = [...targets]
    .filter((entry): entry is [string, Target & { pos: number }] => entry[1].pos !== null)
    .map(([id, { pos, element }]) => Decoration.widget(pos, element, { key: id, side: 1, ignoreSelection: true }));
  return widgets.length === 0 ? DecorationSet.empty : DecorationSet.create(doc, widgets);
}

function nextState(transaction: Transaction, state: PlaceholderState): PlaceholderState {
  let targets = state.targets;
  const action = transaction.getMeta(placeholderKey) as PlaceholderAction | undefined;
  if (transaction.docChanged && targets.size > 0) {
    const lost = transaction.getMeta(UPLOAD_TARGETS_RESET) === true;
    // The insert of a file moves its action's position on (`move`). Actions queued for the same spot go along with it
    // (W12 review R12): an image at a block's edge or a link out of a code block goes in beside the block, not at the
    // spot itself, so a later action left there would land before the earlier one.
    const moved = action && 'move' in action ? action.move : null;
    const movedFrom = moved === null ? null : (targets.get(moved.id)?.pos ?? null);
    const mapped = new Map<string, Target>();
    for (const [id, { pos, element }] of targets) {
      let next: number | null;
      if (lost || pos === null) {
        next = null;
      } else if (moved !== null && movedFrom !== null && id !== moved.id && pos === movedFrom) {
        next = clamp(moved.pos, transaction.doc);
      } else {
        // assoc 1: text typed at the position goes before it, so what arrives keeps its order. A deleted range around
        // the position — the whole document too — collapses onto it: mapping never loses a position (R11).
        next = clamp(transaction.mapping.map(pos, 1), transaction.doc);
      }
      mapped.set(id, { element, pos: next });
    }
    targets = mapped;
  }
  if (action) {
    const changed = new Map(targets);
    if ('add' in action) {
      changed.set(action.add.id, { pos: clamp(action.add.pos, transaction.doc), element: action.add.element });
    } else if ('move' in action) {
      const target = changed.get(action.move.id);
      if (target) {
        changed.set(action.move.id, { ...target, pos: clamp(action.move.pos, transaction.doc) });
      }
    } else {
      changed.delete(action.remove);
    }
    targets = changed;
  }
  return targets === state.targets ? state : { targets, decorations: draw(transaction.doc, targets) };
}

export const WikiUploadPlaceholders = Extension.create({
  name: 'wikiUploadPlaceholders',
  addProseMirrorPlugins() {
    return [
      new Plugin<PlaceholderState>({
        key: placeholderKey,
        state: {
          init: () => EMPTY,
          apply: (transaction, state) => nextState(transaction, state),
        },
        props: {
          decorations: (state) => placeholderKey.getState(state)?.decorations ?? DecorationSet.empty,
        },
      }),
    ];
  },
});

/** The upload's position now, or null when "load the latest" took it away (or it was never added). */
export function placeholderPosition(state: EditorState, id: string): number | null {
  return placeholderKey.getState(state)?.targets.get(id)?.pos ?? null;
}

/** Shows `element` at `pos` (clamped into the document). Not an edit: no undo step, the page stays unchanged. */
export function addPlaceholder(view: EditorView, id: string, pos: number, element: HTMLElement): void {
  view.dispatch(view.state.tr.setMeta(placeholderKey, { add: { id, pos, element } }).setMeta('addToHistory', false));
}

export function removePlaceholder(view: EditorView, id: string): void {
  if (placeholderKey.getState(view.state)?.targets.has(id)) {
    view.dispatch(view.state.tr.setMeta(placeholderKey, { remove: id }).setMeta('addToHistory', false));
  }
}

/**
 * What an uploaded file becomes in the page: a previewable (raster) image an image node — `src` the preview URL, `alt`
 * the file name cut to 500 code points (ADR-013 §3.5 R18) — anything else a link whose text is the file name and whose
 * `href` the download URL. Null when the URL would not pass the §3.7 rule (a file id the rule refuses): then nothing is
 * inserted.
 */
export function fileContent(schema: Schema, file: Pick<WikiFile, 'id' | 'fileName' | 'previewable'>): PmNode | null {
  if (file.previewable) {
    const src = wikiFilePreviewUrl(file.id);
    const image = schema.nodes['image'];
    return image && isAllowedImageSrc(src)
      ? image.create({ src, alt: imageText(file.fileName), title: null, width: null, height: null })
      : null;
  }
  const href = wikiFileDownloadUrl(file.id);
  const link = schema.marks['link'];
  return link && isAllowedHref(href) ? schema.text(file.fileName, [link.create({ href })]) : null;
}

/** True when a character that is not white space sits right at `side` of `pos` in its text block. */
function wordAt(doc: PmNode, pos: number, side: 'before' | 'after'): boolean {
  const $pos = doc.resolve(pos);
  const node = side === 'before' ? $pos.nodeBefore : $pos.nodeAfter;
  const text = node?.isText ? (node.text ?? '') : '';
  const char = side === 'before' ? text.slice(-1) : text.slice(0, 1);
  return char !== '' && !/\s/.test(char);
}

/** The position inside an empty text block (a paragraph) right before or after a position between blocks, or null. */
function emptyTextblockBeside($pos: ReturnType<PmNode['resolve']>): number | null {
  const before = $pos.nodeBefore;
  if (before?.isTextblock && before.content.size === 0) {
    return $pos.pos - 1;
  }
  const after = $pos.nodeAfter;
  return after?.isTextblock && after.content.size === 0 ? $pos.pos + 1 : null;
}

/**
 * Inserts the uploaded file's content at the upload's position in one transaction, which also moves the position to
 * just after what was inserted (where the next file of the action goes), and returns it with that position.
 * - An image is a block: at the start or end of a text block it goes before or after that block; inside text it splits
 *   the block there.
 * - A link is text: a space keeps it apart from a word right before or after it. In a block that keeps no link (a code
 *   block — W12 review R4) it goes in a paragraph of its own right after that block, not as plain text that lost its
 *   link.
 * If the content fits nowhere around the position, it goes at the end of the page rather than being lost.
 */
export function insertUploaded(state: EditorState, id: string, pos: number, content: PmNode): { transaction: Transaction; end: number } {
  const transaction = state.tr;
  const { schema } = state;
  const $pos = state.doc.resolve(pos);
  let nodes: PmNode[] = [content];
  let at = pos;
  /** How far the next file's position lies back from the end of what was inserted. */
  let back = 0;
  const paragraph = schema.nodes['paragraph'];
  if (content.isInline && $pos.parent.isTextblock && content.marks.some((mark) => !$pos.parent.type.allowsMarkType(mark.type))) {
    if (paragraph) {
      nodes = [paragraph.create(null, content)];
      at = $pos.after();
      back = 1; // inside the new paragraph, right after the link
    }
  } else if (content.isInline && !$pos.parent.isTextblock && emptyTextblockBeside($pos) !== null) {
    // Between blocks, right beside an empty paragraph — what Ctrl+A and Delete leave (R11): the link goes into it.
    at = emptyTextblockBeside($pos) ?? pos;
  } else if (content.isInline) {
    const spaceBefore = wordAt(state.doc, pos, 'before');
    const spaceAfter = wordAt(state.doc, pos, 'after');
    nodes = [...(spaceBefore ? [schema.text(' ')] : []), content, ...(spaceAfter ? [schema.text(' ')] : [])];
    back = spaceAfter ? 1 : 0; // after a trailing space the next file goes right after the link, before that space
  } else {
    at = insertPoint(state.doc, pos, content.type) ?? pos;
  }
  const before = transaction.steps.length;
  transaction.insert(at, nodes);
  if (transaction.steps.length === before) {
    at = transaction.doc.content.size;
    back = 0;
    transaction.insert(at, nodes);
  }
  const end = transaction.mapping.slice(before).map(at, 1) - back;
  transaction.setMeta(placeholderKey, { move: { id, pos: end } });
  return { transaction, end };
}

/** True when a pasted or dropped slice holds something besides empty paragraphs (text, a table, an image…). */
export function holdsContent(slice: Slice): boolean {
  let found = false;
  slice.content.descendants((node) => {
    if (found) {
      return false;
    }
    if (node.isText ? (node.text ?? '').trim() !== '' : node.isLeaf && node.type.name !== 'hardBreak') {
      found = true;
    }
    return !found;
  });
  return found;
}

/**
 * The files of a paste or a drop that the wiki uploads, or an empty list to leave the event to W11's paste handling
 * (and ProseMirror's own). Files are uploaded unless the transfer also carries HTML that holds content: a spreadsheet
 * or a word processor puts a picture of the copied cells beside their HTML (Excel does), and then the HTML is what was
 * meant. HTML that holds nothing the schema keeps (a web page's `<img>` of an outside address, which the schema drops)
 * does not stop the files.
 */
export function transferredFiles(transfer: DataTransfer | null | undefined, slice: Slice): File[] {
  const files = Array.from(transfer?.files ?? []);
  if (files.length === 0) {
    return [];
  }
  const html = transfer?.getData('text/html') ?? '';
  return html !== '' && holdsContent(slice) ? [] : files;
}
