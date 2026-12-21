import type { JSONContent } from '@tiptap/core';
import { Slice } from '@tiptap/pm/model';
import { describe, expect, it } from 'vitest';

import { ERROR_CODE_MESSAGES } from '@/api/error-messages';
import { ApiError, type ErrorCode } from '@/api/errors';
import { uploadReasonKey } from '@/features/attachments/upload-errors';
import { wikiFileDownloadUrl, wikiFilePreviewUrl } from '@/features/wiki/files/api';
import { countFileReferences } from '@/features/wiki/files/file-references';
import { transferredFiles } from '@/features/wiki/files/upload-placeholders';
import { wikiUploadReason } from '@/features/wiki/files/upload-errors';
import { isAllowedHref, isAllowedImageSrc } from '@/features/wiki/url-policy';

const FILE = '0192f5d0-0000-7000-8000-000000007001';
const OTHER = '0192f5d0-0000-7000-8000-000000007002';

function link(href: string, text = 'x'): JSONContent {
  return { type: 'text', marks: [{ type: 'link', attrs: { href } }], text };
}

function image(src: string): JSONContent {
  return { type: 'image', attrs: { src, alt: 'a', title: null, width: null, height: null } };
}

function apiError(status: number, code: ApiError['code'], fieldErrors: ApiError['fieldErrors'] = []): ApiError {
  return new ApiError({ status, code, title: code, detail: null, fieldErrors, traceId: null });
}

describe('wiki file URLs (W12)', () => {
  it('builds exactly the forms the §3.7 rule takes: preview for an image src, download for a link', () => {
    expect(wikiFilePreviewUrl(FILE)).toBe(`/api/v1/wiki/files/${FILE}/preview`);
    expect(wikiFileDownloadUrl(FILE)).toBe(`/api/v1/wiki/files/${FILE}/download`);
    expect(isAllowedImageSrc(wikiFilePreviewUrl(FILE))).toBe(true);
    expect(isAllowedHref(wikiFileDownloadUrl(FILE))).toBe(true);
    expect(isAllowedImageSrc(wikiFileDownloadUrl(FILE))).toBe(false);
  });
});

describe('countFileReferences (W12 — the delete confirmation)', () => {
  it('counts images and links of both forms that point to the file, at any depth', () => {
    const doc: JSONContent = {
      type: 'doc',
      content: [
        image(wikiFilePreviewUrl(FILE)),
        { type: 'paragraph', content: [link(wikiFileDownloadUrl(FILE)), link(wikiFilePreviewUrl(FILE))] },
        { type: 'bulletList', content: [{ type: 'listItem', content: [{ type: 'paragraph', content: [link(wikiFileDownloadUrl(FILE))] }] }] },
      ],
    };
    expect(countFileReferences(doc, FILE)).toBe(4);
  });

  it('counts a linked run once when another mark splits it into several text nodes (W12 review R8)', () => {
    const href = wikiFileDownloadUrl(FILE);
    const run = (text: string, bold = false): JSONContent => ({
      type: 'text',
      marks: [{ type: 'link', attrs: { href } }, ...(bold ? [{ type: 'bold' }] : [])],
      text,
    });
    const doc: JSONContent = {
      type: 'doc',
      content: [
        // One link "보고서 최종본.pdf" with "최종본" in bold: three text nodes, one place.
        { type: 'paragraph', content: [run('보고서 '), run('최종본', true), run('.pdf')] },
        // Two links to the file with text between them: two places.
        { type: 'paragraph', content: [run('하나'), { type: 'text', text: ' 와 ' }, run('둘', true)] },
        // A line break between two runs ends the first: two places.
        { type: 'paragraph', content: [run('위'), { type: 'hardBreak' }, run('아래')] },
      ],
    };
    expect(countFileReferences(doc, FILE)).toBe(5);
    // A run of another link right after one to the file does not hide it, nor is it counted.
    expect(
      countFileReferences(
        { type: 'paragraph', content: [link(wikiFileDownloadUrl(OTHER)), run('x'), link(wikiFilePreviewUrl(FILE))] },
        FILE,
      ),
    ).toBe(2);
  });

  it('ignores other files, outside links and forms the rule refuses', () => {
    const doc: JSONContent = {
      type: 'doc',
      content: [
        image(wikiFilePreviewUrl(OTHER)),
        // An image src of the download form is not a reference the server keeps (§3.7 — src is `/preview` only).
        image(wikiFileDownloadUrl(FILE)),
        {
          type: 'paragraph',
          content: [
            link('https://example.com/a'),
            link(`/api/v1/wiki/files/${FILE.toUpperCase()}/download`),
            link(`${wikiFileDownloadUrl(FILE)}?x=1`),
            { type: 'text', text: wikiFileDownloadUrl(FILE) },
          ],
        },
      ],
    };
    expect(countFileReferences(doc, FILE)).toBe(0);
    expect(countFileReferences(null, FILE)).toBe(0);
  });
});

describe('wikiUploadReason (W12 — the attachments mapping, the wiki words for the limit and a trashed page)', () => {
  it.each([
    // A 413 — with or without a problem body (a proxy may answer before the application) — has no key of its own:
    // its text names the per-file limit, so useSizeFailureReason handles it before this mapping is asked (D-149).
    [new ApiError({ status: 413 }), null],
    [apiError(413, 'PAYLOAD_TOO_LARGE'), null],
    [apiError(415, 'FILE_TYPE_NOT_ALLOWED'), { ns: 'attachment', key: 'upload.errors.typeNotAllowed' }],
    [apiError(400, 'VALIDATION_FAILED', [{ field: 'file', code: 'REQUIRED', message: '' }]), { ns: 'attachment', key: 'upload.errors.empty' }],
    [apiError(422, 'LIMIT_EXCEEDED'), { ns: 'wiki', key: 'files.errors.limit' }],
    [apiError(404, 'RESOURCE_NOT_FOUND'), { ns: 'wiki', key: 'files.errors.pageGone' }],
  ])('%o → %o', (error, reason) => {
    expect(wikiUploadReason(error)).toEqual(reason);
  });

  it('gives a 413 no attachments key for either target: the size text needs the limit (D-149)', () => {
    for (const error of [new ApiError({ status: 413 }), apiError(413, 'PAYLOAD_TOO_LARGE')]) {
      expect(uploadReasonKey(error, 'task')).toBeNull();
      expect(uploadReasonKey(error, 'comment')).toBeNull();
    }
  });

  it('intercepts exactly LIMIT_EXCEEDED and RESOURCE_NOT_FOUND, and every code it leaves to the attachments mapping reads the same for any target (W12 review R10)', () => {
    const codes = Object.keys(ERROR_CODE_MESSAGES) as ErrorCode[];
    const intercepted = codes.filter((code) => wikiUploadReason(apiError(400, code))?.ns === 'wiki');
    expect(intercepted.sort()).toEqual(['LIMIT_EXCEEDED', 'RESOURCE_NOT_FOUND']);
    // The fixed 'task' target is harmless only while no delegated code depends on the target: a new target-dependent
    // code in the attachments mapping makes this fail until the wiki intercepts it too.
    const targetDependent = codes.filter(
      (code) => uploadReasonKey(apiError(400, code), 'task') !== uploadReasonKey(apiError(400, code), 'comment'),
    );
    expect(targetDependent.filter((code) => !intercepted.includes(code))).toEqual([]);
    // What the wiki does delegate, pinned (a wiki upload never gets COMMENT_DELETED; the server does not send it there).
    const delegated: Partial<Record<ErrorCode, string>> = {};
    for (const code of codes.filter((candidate) => !intercepted.includes(candidate))) {
      const key = wikiUploadReason(apiError(400, code))?.key;
      if (key) {
        delegated[code] = key;
      }
    }
    expect(delegated).toEqual({
      FILE_TYPE_NOT_ALLOWED: 'upload.errors.typeNotAllowed',
      MALFORMED_REQUEST: 'upload.errors.malformed',
      COMMENT_DELETED: 'upload.errors.commentDeleted',
      ACCESS_DENIED: 'upload.errors.accessDenied',
    });
  });

  it('leaves other answers and network failures to the shared error text', () => {
    expect(wikiUploadReason(apiError(429, 'RATE_LIMITED'))).toBeNull();
    expect(wikiUploadReason(new TypeError('Failed to upload (network error)'))).toBeNull();
  });
});

describe('transferredFiles (W12 — which pastes and drops upload)', () => {
  const png = new File(['x'], 'a.png', { type: 'image/png' });
  const transfer = (html: string, files: File[]) =>
    ({ files, getData: (type: string) => (type === 'text/html' ? html : '') }) as unknown as DataTransfer;

  it('uploads files without HTML, and none when there are no files', () => {
    expect(transferredFiles(transfer('', [png]), Slice.empty)).toEqual([png]);
    expect(transferredFiles(transfer('<p>x</p>', []), Slice.empty)).toEqual([]);
    expect(transferredFiles(null, Slice.empty)).toEqual([]);
  });

  it('uploads files beside HTML that holds nothing the schema keeps (a web page image of an outside address)', () => {
    expect(transferredFiles(transfer('<img src="https://example.com/a.png">', [png]), Slice.empty)).toEqual([png]);
  });
});
