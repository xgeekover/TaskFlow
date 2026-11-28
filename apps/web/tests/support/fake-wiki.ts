import type { components } from '@/api/generated/schema';

import { type FakeApi, json, noContent, problem } from './fake-api';
import { OTHER_MEMBER_ID, USER } from './fixtures';

type WikiPageSummary = components['schemas']['WikiPageSummary'];
type WikiPage = components['schemas']['WikiPage'];
type WikiTrashEntry = components['schemas']['WikiTrashEntry'];
type UserSummary = components['schemas']['UserSummary'];

export const ME: UserSummary = { id: USER.id, displayName: USER.displayName };
export const OTHER: UserSummary = { id: OTHER_MEMBER_ID, displayName: '김철수' };

/** A wiki page id of the form `0192f5d0-0000-7000-8000-000000009xxx`, from a short number. */
export function wikiPageId(n: number): string {
  return `0192f5d0-0000-7000-8000-${String(9000 + n).padStart(12, '0')}`;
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

/**
 * An in-memory wiki of one workspace behind the FakeApi: the tree, a page, create, rename, trash (with its subtree),
 * the trash list, restore and purge — with the contract's 404/409 answers where the screens rely on them.
 */
export function installWiki(
  api: FakeApi,
  workspaceId: string,
  initial: WikiPageSummary[],
  { trash = [] }: { trash?: FakeWiki['trash'] } = {},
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
  };
  let created = 100;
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
    doc: { type: 'doc', content: [{ type: 'paragraph' }] },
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
