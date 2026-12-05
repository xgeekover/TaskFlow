import type { JSONContent } from '@tiptap/core';

import { checkHref, checkImageSrc } from '../url-policy';

/** The `href` of a text node's link mark, or null. */
function linkHref(node: JSONContent): string | null {
  const href: unknown = node.type === 'text' ? node.marks?.find((mark) => mark.type === 'link')?.attrs?.['href'] : null;
  return typeof href === 'string' ? href : null;
}

/**
 * How many places of a document point to the wiki file `fileId` (ADR-013 §3.7 "파일 참조" — both forms, `…/download`
 * and `…/preview`, in a link `href`; `…/preview` in an image `src`). Each image and each linked run of text counts once:
 * a run split into several text nodes by another mark (part of it bold) is one link (W12 review R8). The delete
 * confirmation names the number: those places become dead links when the file is deleted.
 */
export function countFileReferences(doc: JSONContent | null | undefined, fileId: string): number {
  if (!doc) {
    return 0;
  }
  let count = 0;
  const src: unknown = doc.type === 'image' ? doc.attrs?.['src'] : null;
  const image = typeof src === 'string' ? checkImageSrc(src) : null;
  if (image?.ok && image.fileId === fileId) {
    count += 1;
  }
  const href = linkHref(doc);
  const check = href === null ? null : checkHref(href);
  if (check?.ok && check.fileId === fileId) {
    count += 1;
  }
  let previous: string | null = null;
  for (const child of doc.content ?? []) {
    const childHref = linkHref(child);
    // The same link continued right after (another text node of the same run) was counted with its first part.
    if (childHref === null || childHref !== previous) {
      count += countFileReferences(child, fileId);
    }
    previous = childHref;
  }
  return count;
}
