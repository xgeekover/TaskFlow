import { describe, expect, it } from 'vitest';

import {
  checkHref,
  checkImageSrc,
  codePointLength,
  isAllowedHref,
  MAX_URL_CODE_POINTS,
} from '@/features/wiki/url-policy';

/**
 * The client link rule (ADR-013 §3.7, AC-371) with the server's vectors — copied from `WikiLinkPolicyTest` (AC-363,
 * W6 review R2 and R17), so a vector the server refuses is refused here too and the accepted ones are accepted.
 */
const FILE_ID = '0192a3b4-c5d6-7e8f-9a0b-1c2d3e4f5a6b';
const DOWNLOAD = `/api/v1/wiki/files/${FILE_ID}/download`;
const PREVIEW = `/api/v1/wiki/files/${FILE_ID}/preview`;

const ACCEPTED = [
  'https://example.com',
  'http://example.com/a/b?q=1#x',
  'HTTPS://Example.com/Path',
  'mailto:someone@example.com',
  '/',
  '/api/v1/tasks/abc',
  '/wiki/a%20b',
  'https://ko.wikipedia.org/wiki/한국',
  'https://example.com/%252e%252e/x',
  '/api/v1/wiki/files',
  'https://example.com/api/v1/wiki/filesX/1',
  '/wiki/a;b',
  '/a//b',
  'https://example.com/a;v=1/b',
];

const DANGEROUS = [
  'javascript:alert(1)',
  ' JaVaScRiPt:x',
  'JAVASCRIPT:alert(1)',
  'java\tscript:x',
  'java\nscript:x',
  '\u0000javascript:x',
  'javascript\u0001:x',
  'data:text/html,x',
  'DATA:text/html;base64,PHNjcmlwdD4=',
  'vbscript:x',
  'file:///etc/passwd',
  'ftp://example.com',
  '//evil.example',
  '/\\evil',
  '\\\\evil',
  'https:\\\\evil',
  'https://evil.example\\@good',
  'https:evil.example',
  'https:/evil.example',
  'https://',
  'https:///x',
  'relative/path',
  '#anchor',
  '?q=1',
  'mailto:',
  'https://exa mple.com',
  'https://example.com ',
  'https://​example.com',
  '‮javascript:x',
  'https://example.com/ ',
  '\u007fjavascript:x',
  '\u0085https://example.com',
];

const DOT_SEGMENTS = [
  '/a/../b',
  '/a/./b',
  '/..',
  '/.',
  '/a/%2e%2e/b',
  '/a/%2E%2E/b',
  '/a/.%2e/b',
  '/a/%2e./b',
  '/a/%2e/b',
  `/api/v1/wiki/x/../files/${FILE_ID}/download`,
  `/api/v1/wiki/x/%2e%2e/files/${FILE_ID}/download`,
  `/api/v1/wiki/x/.%2e/files/${FILE_ID}/download`,
  `/api/v1/wiki/x/%2E./files/${FILE_ID}/preview`,
  `/api/v1/wiki/x/%2E%2E/files/${FILE_ID}/download`,
  '/docs/%2e/x',
  'https://example.com/a/../b',
  `https://example.com/api/v1/wiki/x/../files/${FILE_ID}/download`,
  `https://example.com/api/v1/wiki/x/%2e%2e/files/${FILE_ID}/download`,
  'http://example.com/%2E%2e',
  'https://example.com/a/.%2E?x=1',
  '/a/..;x/b',
  '/a/.;x/b',
  '/a/..%5Cb',
  '/a%5C..%5Cb',
  'https://example.com/a/..;x/b',
];

const NOT_EXACT_WIKI_FILE_PATHS = [
  `${DOWNLOAD}?x=1`,
  `${DOWNLOAD}#x`,
  `${DOWNLOAD}/`,
  `/api/v1/wiki/files/${FILE_ID}/raw`,
  `/api/v1/wiki/files/${FILE_ID}/other`,
  '/api/v1/wiki/files/0192A3B4-C5D6-7E8F-9A0B-1C2D3E4F5A6B/download',
  `/API/v1/wiki/files/${FILE_ID}/download`,
  `/API/V1/WIKI/FILES/${FILE_ID}/download`,
  `/api/v1/wiki/FILES/${FILE_ID}/download`,
  `/api/v1/wiki/%66iles/${FILE_ID}/download`,
  `/api/v1/wiki/%66iles/${FILE_ID}/preview`,
  `/api/v1/wiki/files/${FILE_ID}%2fdownload`,
  `/api/v1/wiki/files//${FILE_ID}/download`,
  '/api/v1/wiki/files/not-a-uuid/download',
  `/api/v1/wiki/files/${FILE_ID}/download;x`,
  `https://taskflow.example/api/v1/wiki/files/${FILE_ID}/download`,
  `http://localhost${PREVIEW}`,
  `HTTPS://evil.example/API/V1/WIKI/FILES/${FILE_ID}/download`,
  'https://evil.example/api/v1/wiki/%66iles/x',
  `/api/v1/wiki//files/${FILE_ID}/download`,
  `/api//v1/wiki/files/${FILE_ID}/preview`,
  `/api/v1;x/wiki/files/${FILE_ID}/download`,
  `/api/v1/wiki;x/files/${FILE_ID}/download`,
  `/api/v1/wiki/files;x/${FILE_ID}/download`,
  `/api/v1/wiki%5Cfiles/${FILE_ID}/download`,
  `/api/v1/wiki/files%5C${FILE_ID}%5Cdownload`,
  `/api%5Cv1%5Cwiki%5Cfiles%5C${FILE_ID}%5Cpreview`,
  `https://evil.example/api/v1/wiki//files/${FILE_ID}/download`,
  'https://evil.example/api/v1;x/wiki/files/x',
  'https://evil.example/api/v1/wiki%5Cfiles/x',
];

describe('wiki link rule (ADR-013 §3.7, AC-371 — the server vectors of AC-363)', () => {
  it.each(ACCEPTED)('accepts %j (http, https, mailto and / relative links)', (href) => {
    expect(checkHref(href)).toEqual({ ok: true, fileId: null });
  });

  it.each(DANGEROUS)('refuses the dangerous or malformed href %j', (href) => {
    expect(checkHref(href)).toEqual({ ok: false, violation: 'INVALID_VALUE' });
    expect(isAllowedHref(href)).toBe(false);
  });

  it.each(DOT_SEGMENTS)('refuses the dot segment in %j after one percent-decode (R17 for absolute URLs too)', (href) => {
    expect(checkHref(href)).toEqual({ ok: false, violation: 'INVALID_VALUE' });
  });

  it.each(['/a%2', '/a%zz', '/a%', 'https://example.com/%g0', '/a%００'])(
    'refuses the broken percent-encoding %j as a format error',
    (href) => {
      expect(checkHref(href)).toEqual({ ok: false, violation: 'INVALID_FORMAT' });
    },
  );

  it('takes both exact wiki file paths as file references', () => {
    expect(checkHref(DOWNLOAD)).toEqual({ ok: true, fileId: FILE_ID });
    expect(checkHref(PREVIEW)).toEqual({ ok: true, fileId: FILE_ID });
  });

  it.each(NOT_EXACT_WIKI_FILE_PATHS)('refuses the wiki file path %j that is not exact (W6 R2 — //, ;, %5C)', (href) => {
    expect(checkHref(href)).toEqual({ ok: false, violation: 'INVALID_VALUE' });
  });

  it('counts the length in code points (R16): 2,048 passes, 2,049 is too long, a lone surrogate is a format error', () => {
    const prefix = 'https://example.com/';
    const max = prefix + 'a'.repeat(MAX_URL_CODE_POINTS - prefix.length);
    expect(checkHref(max).ok).toBe(true);
    expect(checkHref(`${max}a`)).toEqual({ ok: false, violation: 'TOO_LONG' });
    const astral = prefix + '😀'.repeat(MAX_URL_CODE_POINTS - prefix.length);
    expect(astral.length).toBeGreaterThan(MAX_URL_CODE_POINTS);
    expect(codePointLength(astral)).toBe(MAX_URL_CODE_POINTS);
    expect(checkHref(astral).ok).toBe(true);
    expect(checkHref(`${astral}😀`)).toEqual({ ok: false, violation: 'TOO_LONG' });
    expect(checkHref(`${prefix}\ud800`)).toEqual({ ok: false, violation: 'INVALID_FORMAT' });
    expect(checkHref(`${prefix}\udc00x`)).toEqual({ ok: false, violation: 'INVALID_FORMAT' });
    expect(checkHref('')).toEqual({ ok: false, violation: 'REQUIRED' });
    expect(checkHref(null)).toEqual({ ok: false, violation: 'REQUIRED' });
  });

  it('takes an image src only as an exact wiki preview path', () => {
    expect(checkImageSrc(PREVIEW)).toEqual({ ok: true, fileId: FILE_ID });
    for (const src of [
      DOWNLOAD,
      `${PREVIEW}?x`,
      `${PREVIEW}/`,
      'https://example.com/a.png',
      `https://taskflow.example${PREVIEW}`,
      '//cdn.example/a.png',
      'data:image/png;base64,AAAA',
      'javascript:x',
      '/api/v1/wiki/files/0192A3B4-C5D6-7E8F-9A0B-1C2D3E4F5A6B/preview',
      `/api/v1/attachments/${FILE_ID}/preview`,
      `/api/v1/wiki/x/../files/${FILE_ID}/preview`,
      ` ${PREVIEW}`,
    ]) {
      expect(checkImageSrc(src), src).toEqual({ ok: false, violation: 'INVALID_VALUE' });
    }
    expect(checkImageSrc('')).toEqual({ ok: false, violation: 'REQUIRED' });
  });
});
