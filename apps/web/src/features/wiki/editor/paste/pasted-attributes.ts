import { Fragment, type Mark, type Node as PmNode, Slice } from '@tiptap/pm/model';

import { type Attributes, markAttributes, nodeAttributes } from '../normalise';

/**
 * The `transformPasted` step of the wiki paste plugin (ADR-013 §3.10, W11 review R3): every node and mark of a pasted
 * or dropped slice goes through the §3.5 attribute rules again (`nodeAttributes`/`markAttributes` in `normalise.ts`,
 * the value rules of the schema's parse). The parse rules already normalise what they read, but ProseMirror builds
 * the context nodes of a `data-pm-slice` marker straight from the clipboard's JSON (`type.create(attrs)`), so HTML
 * written by any page could otherwise put, say, a code block with the language `"EVIL lang"` or a cell with a
 * `colwidth` into the document — values the server refuses (400) and the parse never makes. A link whose `href`, or
 * an image whose `src`, §3.7 refuses is dropped (the link's text stays). A slice that is already in range is returned
 * as it is, node for node.
 */

function sameAttributes(before: Attributes, after: Attributes): boolean {
  return Object.keys(after).every((key) => Object.is(before[key], after[key]));
}

function normalisedMarks(marks: readonly Mark[]): readonly Mark[] {
  let changed = false;
  const kept: Mark[] = [];
  for (const mark of marks) {
    const attrs = markAttributes(mark.type.name, mark.attrs);
    if (attrs === null) {
      changed = true;
    } else if (sameAttributes(mark.attrs, attrs)) {
      kept.push(mark);
    } else {
      kept.push(mark.type.create(attrs));
      changed = true;
    }
  }
  return changed ? kept : marks;
}

function normalisedNode(node: PmNode): PmNode | null {
  const marks = normalisedMarks(node.marks);
  if (node.isText) {
    return marks === node.marks ? node : node.mark(marks);
  }
  const attrs = nodeAttributes(node.type.name, node.attrs);
  if (attrs === null) {
    return null;
  }
  const { content, dropped } = normalisedFragment(node.content);
  if (marks === node.marks && content === node.content && sameAttributes(node.attrs, attrs)) {
    return node;
  }
  // A dropped child can leave a container without its required content (a cell that held only the image).
  return dropped && !node.type.validContent(content)
    ? node.type.createAndFill(attrs, content, marks)
    : node.type.create(attrs, content, marks);
}

function normalisedFragment(fragment: Fragment): { content: Fragment; dropped: boolean } {
  let changed = false;
  let dropped = false;
  const children: PmNode[] = [];
  fragment.forEach((child) => {
    const normalised = normalisedNode(child);
    if (normalised === null) {
      dropped = true;
    } else {
      children.push(normalised);
    }
    changed ||= normalised !== child;
  });
  // `fromArray` joins text nodes that are left side by side with the same marks (a dropped link between them).
  return { content: changed ? Fragment.fromArray(children) : fragment, dropped };
}

/** The slice with every node and mark attribute in the §3.5 ranges, or the same slice when all already are. */
export function normalisedSlice(slice: Slice): Slice {
  const { content } = normalisedFragment(slice.content);
  return content === slice.content ? slice : new Slice(content, slice.openStart, slice.openEnd);
}
