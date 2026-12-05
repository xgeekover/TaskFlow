import type { components } from '@/api/generated/schema';

import { type FakeApi, json, noContent, problem } from './fake-api';
import { OTHER_MEMBER_ID, USER } from './fixtures';

type WikiPageSummary = components['schemas']['WikiPageSummary'];
type WikiPage = components['schemas']['WikiPage'];
type WikiTrashEntry = components['schemas']['WikiTrashEntry'];
type UserSummary = components['schemas']['UserSummary'];
type WikiFile = components['schemas']['WikiFile'];
type WorkspaceRole = components['schemas']['WorkspaceRole'];

export const ME: UserSummary = { id: USER.id, displayName: USER.displayName };
export const OTHER: UserSummary = { id: OTHER_MEMBER_ID, displayName: '김철수' };

/** A wiki page id of the form `0192f5d0-0000-7000-8000-000000009xxx`, from a short number. */
export function wikiPageId(n: number): string {
  return `0192f5d0-0000-7000-8000-${String(9000 + n).padStart(12, '0')}`;
}

/** A wiki file id of the form `0192f5d0-0000-7000-8000-000000007xxx` (lowercase — what the §3.7 rule takes). */
export function wikiFileId(n: number): string {
  return `0192f5d0-0000-7000-8000-${String(7000 + n).padStart(12, '0')}`;
}

/** `/api/v1/wiki/files/{id}/preview` — an image `src` (§3.7). */
export function wikiPreviewUrl(fileId: string): string {
  return `/api/v1/wiki/files/${fileId}/preview`;
}

/** `/api/v1/wiki/files/{id}/download` — a link `href` (§3.7). */
export function wikiDownloadUrl(fileId: string): string {
  return `/api/v1/wiki/files/${fileId}/download`;
}

const RASTER_TYPES = new Set(['image/png', 'image/jpeg', 'image/gif', 'image/webp']);

/** A page's file in the contract's shape (uploaded by me unless overridden). */
export function wikiFile(overrides: Partial<WikiFile> & Pick<WikiFile, 'id' | 'pageId' | 'fileName'>): WikiFile {
  return {
    contentType: 'application/pdf',
    sizeBytes: 2048,
    previewable: false,
    uploadedBy: ME,
    createdAt: '2026-11-20T04:00:00Z',
    ...overrides,
  };
}

/** A page of the tree in the contract's shape (created by me unless overridden). */
export function wikiPage(overrides: Partial<WikiPageSummary> & Pick<WikiPageSummary, 'id' | 'title'>): WikiPageSummary {
  return {
    parentId: null,
    position: 0,
    createdBy: ME,
    updatedAt: '2026-11-20T03:00:00Z',
    updatedBy: ME,
    version: 0,
    ...overrides,
  };
}

export interface FakeWiki {
  /** The live pages, as the server keeps them (positions dense per parent). */
  pages: WikiPageSummary[];
  trash: (WikiTrashEntry & { pageIds: string[]; parentId: string | null })[];
  byTitle(title: string): WikiPageSummary;
  /** Someone else renamed the page meanwhile: its `version` moves on. */
  bump(title: string): void;
  /** The stored documents by page id (the canonical empty document when absent). */
  docs: Map<string, unknown>;
  /** The live files of every page (`uploadWikiPageFile` adds, `deleteWikiFile` removes). */
  files: WikiFile[];
  /** Upload answers by file name — a refusal (415, 413, 422…) instead of storing the file. */
  refuseUpload: Map<string, Response>;
}

/** A trash entry as the contract has it (without the fake's own bookkeeping). */
function publicEntry({ id, title, deletedAt, deletedBy, pageCount }: FakeWiki['trash'][number]): WikiTrashEntry {
  return { id, title, deletedAt, deletedBy, pageCount };
}

function sorted(pages: readonly WikiPageSummary[]): WikiPageSummary[] {
  return [...pages].sort(
    (a, b) =>
      (a.parentId ?? '').localeCompare(b.parentId ?? '') || a.position - b.position || a.id.localeCompare(b.id),
  );
}

/** The deepest level of a page, a root page being 1 (FR-355 — `moveWikiPage` 422 `LIMIT_EXCEEDED` beyond). */
const DEPTH_MAX = 10;

/**
 * An in-memory wiki of one workspace behind the FakeApi: the tree, a page, create, rename, move, trash (with its
 * subtree), the trash list, restore and purge — with the contract's 404/409/422 answers where the screens rely on them.
 */
export function installWiki(
  api: FakeApi,
  workspaceId: string,
  initial: WikiPageSummary[],
  {
    trash = [],
    files = [],
    role = 'MEMBER',
  }: { trash?: FakeWiki['trash']; files?: WikiFile[]; role?: WorkspaceRole } = {},
): FakeWiki {
  const wiki: FakeWiki = {
    pages: initial.map((page) => ({ ...page })),
    trash: [...trash],
    byTitle(title) {
      const found = wiki.pages.find((page) => page.title === title);
      if (!found) {
        throw new Error(`no wiki page "${title}"`);
      }
      return found;
    },
    bump(title) {
      const page = wiki.byTitle(title);
      page.version += 1;
    },
    docs: new Map(),
    files: files.map((file) => ({ ...file })),
    refuseUpload: new Map(),
  };
  let created = 100;
  let uploaded = 100;
  const siblings = (parentId: string | null) =>
    sorted(wiki.pages.filter((page) => page.parentId === parentId));
  const renumber = (parentId: string | null) =>
    siblings(parentId).forEach((page, index) => {
      page.position = index;
    });
  const subtree = (pageId: string): string[] => [
    pageId,
    ...wiki.pages.filter((page) => page.parentId === pageId).flatMap((child) => subtree(child.id)),
  ];
  const full = (page: WikiPageSummary): WikiPage => ({
    ...page,
    workspaceId,
    doc: (wiki.docs.get(page.id) ?? { type: 'doc', content: [{ type: 'paragraph' }] }) as WikiPage['doc'],
    createdAt: '2026-11-20T03:00:00Z',
  });

  api.on('GET', `/workspaces/${workspaceId}/wiki/pages`, () => json({ items: sorted(wiki.pages) }));
  api.on('GET', '/wiki/pages/:pageId', (_call, { pageId }) => {
    const page = wiki.pages.find((candidate) => candidate.id === pageId);
    return page ? json(full(page)) : problem(404, 'RESOURCE_NOT_FOUND');
  });
  api.on('POST', `/workspaces/${workspaceId}/wiki/pages`, (call) => {
    const body = call.body as { title: string; parentId?: string | null; afterPageId?: string | null };
    const parentId = body.parentId ?? null;
    if (parentId !== null && !wiki.pages.some((page) => page.id === parentId)) {
      return problem(404, 'RESOURCE_NOT_FOUND');
    }
    created += 1;
    const page = wikiPage({ id: wikiPageId(created), title: body.title, parentId, position: siblings(parentId).length });
    wiki.pages.push(page);
    return json(full(page), 201);
  });
  api.on('PUT', '/wiki/pages/:pageId/content', (call, { pageId }) => {
    const page = wiki.pages.find((candidate) => candidate.id === pageId);
    const body = call.body as { version: number; doc: unknown };
    if (!page) {
      return problem(404, 'RESOURCE_NOT_FOUND');
    }
    if (body.version !== page.version) {
      return problem(409, 'VERSION_CONFLICT', { currentVersion: page.version });
    }
    wiki.docs.set(page.id, body.doc);
    page.version += 1;
    return json(page);
  });
  api.on('PATCH', '/wiki/pages/:pageId', (call, { pageId }) => {
    const page = wiki.pages.find((candidate) => candidate.id === pageId);
    const body = call.body as { version: number; title: string };
    if (!page) {
      return problem(404, 'RESOURCE_NOT_FOUND');
    }
    if (body.version !== page.version) {
      return problem(409, 'VERSION_CONFLICT', { currentVersion: page.version });
    }
    if (body.title !== page.title) {
      page.title = body.title;
      page.version += 1;
    }
    return json(page);
  });
  const level = (pageId: string | null): number => {
    let depth = 0;
    for (let id = pageId; id !== null; id = wiki.pages.find((page) => page.id === id)?.parentId ?? null) {
      depth += 1;
    }
    return depth;
  };
  const height = (pageId: string): number =>
    1 + Math.max(0, ...wiki.pages.filter((page) => page.parentId === pageId).map((child) => height(child.id)));
  // `moveWikiPage` in the contract's order (README §17.5): the page 404 → `parentId` 404 → `afterPageId` not a live
  // child of the target parent 409 → under itself or a descendant, or after itself 422 `WIKI_MOVE_INVALID` → deeper
  // than 10 with its subtree 422 `LIMIT_EXCEEDED`. Then the page goes right after `afterPageId` (null — first) and
  // both groups of siblings are numbered densely again; no `version` changes.
  api.on('POST', '/wiki/pages/:pageId/move', (call, { pageId }) => {
    const page = wiki.pages.find((candidate) => candidate.id === pageId);
    const { parentId, afterPageId } = call.body as { parentId: string | null; afterPageId: string | null };
    if (!page || (parentId !== null && !wiki.pages.some((candidate) => candidate.id === parentId))) {
      return problem(404, 'RESOURCE_NOT_FOUND');
    }
    if (afterPageId !== null && !siblings(parentId).some((candidate) => candidate.id === afterPageId)) {
      return problem(409, 'VERSION_CONFLICT', { currentVersion: page.version });
    }
    if ((parentId !== null && subtree(page.id).includes(parentId)) || afterPageId === page.id) {
      return problem(422, 'WIKI_MOVE_INVALID');
    }
    if (level(parentId) + height(page.id) > DEPTH_MAX) {
      return problem(422, 'LIMIT_EXCEEDED');
    }
    const from = page.parentId;
    const others = siblings(parentId).filter((candidate) => candidate.id !== page.id);
    const at = afterPageId === null ? 0 : others.findIndex((candidate) => candidate.id === afterPageId) + 1;
    page.parentId = parentId;
    [...others.slice(0, at), page, ...others.slice(at)].forEach((candidate, position) => {
      candidate.position = position;
    });
    renumber(from);
    return json(page);
  });
  api.on('POST', '/wiki/pages/:pageId/trash', (call, { pageId }) => {
    const page = wiki.pages.find((candidate) => candidate.id === pageId);
    if (!page) {
      return problem(404, 'RESOURCE_NOT_FOUND');
    }
    if ((call.body as { version: number }).version !== page.version) {
      return problem(409, 'VERSION_CONFLICT', { currentVersion: page.version });
    }
    const ids = subtree(page.id);
    const entry = {
      id: page.id,
      title: page.title,
      deletedAt: '2026-11-21T03:00:00Z',
      deletedBy: ME,
      pageCount: ids.length,
      pageIds: ids,
      parentId: page.parentId,
    };
    wiki.trash.unshift(entry);
    const removed = new Set(ids);
    wiki.pages = wiki.pages.filter((candidate) => !removed.has(candidate.id));
    renumber(page.parentId);
    return json(publicEntry(entry));
  });
  api.on('GET', `/workspaces/${workspaceId}/wiki/trash`, () =>
    json({ items: wiki.trash.map(publicEntry) }),
  );
  api.on('POST', '/wiki/trash/:pageId/restore', (_call, { pageId }) => {
    const index = wiki.trash.findIndex((entry) => entry.id === pageId);
    const entry = wiki.trash[index];
    if (!entry) {
      return problem(404, 'RESOURCE_NOT_FOUND');
    }
    wiki.trash.splice(index, 1);
    const root = wikiPage({ id: entry.id, title: entry.title, parentId: null, position: siblings(null).length });
    wiki.pages.push(root);
    return json(root);
  });
  api.on('DELETE', '/wiki/trash/:pageId', (_call, { pageId }) => {
    const index = wiki.trash.findIndex((entry) => entry.id === pageId);
    if (index < 0) {
      return problem(404, 'RESOURCE_NOT_FOUND');
    }
    wiki.trash.splice(index, 1);
    return noContent();
  });
  // The page's files (contract `listWikiPageFiles`, `uploadWikiPageFile`, `deleteWikiFile`): a live page only (404),
  // the newest first, at most 100 per page (422 `LIMIT_EXCEEDED`), previewable for raster types; deleting is for the
  // uploader or ADMIN/OWNER (403 `ACCESS_DENIED`), an unknown or deleted file is 404.
  const live = (pageId: string | undefined) => wiki.pages.some((page) => page.id === pageId);
  api.on('GET', '/wiki/pages/:pageId/files', (_call, { pageId }) =>
    live(pageId)
      ? json({
          items: wiki.files
            .filter((file) => file.pageId === pageId)
            .sort((a, b) => b.createdAt.localeCompare(a.createdAt) || b.id.localeCompare(a.id)),
        })
      : problem(404, 'RESOURCE_NOT_FOUND'),
  );
  api.on('POST', '/wiki/pages/:pageId/files', (call, { pageId }) => {
    const part = call.body instanceof FormData ? call.body.get('file') : null;
    if (!(part instanceof File)) {
      return problem(400, 'VALIDATION_FAILED', { fieldErrors: [{ field: 'file', code: 'REQUIRED', message: 'required' }] });
    }
    if (pageId === undefined || !live(pageId)) {
      return problem(404, 'RESOURCE_NOT_FOUND');
    }
    const refusal = wiki.refuseUpload.get(part.name);
    if (refusal) {
      return refusal.clone();
    }
    if (wiki.files.filter((file) => file.pageId === pageId).length >= 100) {
      return problem(422, 'LIMIT_EXCEEDED');
    }
    uploaded += 1;
    const contentType = part.type || 'application/octet-stream';
    const file = wikiFile({
      id: wikiFileId(uploaded),
      pageId,
      fileName: part.name,
      contentType,
      sizeBytes: Math.max(1, part.size),
      previewable: RASTER_TYPES.has(contentType),
      createdAt: new Date(Date.UTC(2026, 10, 21, 0, 0, uploaded)).toISOString(),
    });
    wiki.files.push(file);
    return json(file, 201);
  });
  api.on('DELETE', '/wiki/files/:fileId', (_call, { fileId }) => {
    const file = wiki.files.find((candidate) => candidate.id === fileId);
    if (!file || !live(file.pageId)) {
      return problem(404, 'RESOURCE_NOT_FOUND');
    }
    if (file.uploadedBy.id !== ME.id && role === 'MEMBER') {
      return problem(403, 'ACCESS_DENIED');
    }
    wiki.files = wiki.files.filter((candidate) => candidate.id !== fileId);
    return noContent();
  });
  return wiki;
}

/** A trash entry (a group's root) for {@link installWiki}'s `trash` option. */
export function trashEntry(
  overrides: Partial<WikiTrashEntry> & Pick<WikiTrashEntry, 'id' | 'title'>,
): FakeWiki['trash'][number] {
  return {
    deletedAt: '2026-11-21T03:00:00Z',
    deletedBy: ME,
    pageCount: 1,
    pageIds: [overrides.id],
    parentId: null,
    ...overrides,
  };
}
