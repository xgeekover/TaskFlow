import './wiki-tree.css';

import { ActionIcon, Button, Group, Menu, Paper, Stack, Text, TextInput, VisuallyHidden } from '@mantine/core';
import {
  type CSSProperties,
  type KeyboardEvent,
  type MouseEvent,
  type ReactNode,
  useCallback,
  useId,
  useLayoutEffect,
  useMemo,
  useRef,
  useState,
} from 'react';
import { useQueryClient } from '@tanstack/react-query';
import { createPortal } from 'react-dom';
import { useTranslation } from 'react-i18next';

import type { ErrorMessageOverrides } from '@/api/error-messages';
import { isApiError } from '@/api/errors';
import { ConfirmDialog } from '@/components/ConfirmDialog';
import { ChevronDownIcon, CollapseAllIcon, ExpandAllIcon, MoreIcon, PlusIcon, SearchIcon } from '@/components/icons';
import { useErrorText } from '@/components/use-error-text';
import { notifyError, notifySuccess } from '@/lib/notify';

import {
  useCreateWikiPage,
  useMoveWikiPage,
  useRenameWikiPage,
  useTrashWikiPage,
  type WikiPageSummary,
  wikiPagesQuery,
} from '../api';
import { useWikiUiPref } from '../ui-prefs';
import {
  ancestorIds,
  buildWikiTree,
  countNodes,
  filterWikiTree,
  rowsAround,
  subtreeIds,
  titleMatches,
  type VisibleTreeItem,
  visibleTreeItems,
  type WikiTreeNode,
} from './build-tree';
import {
  keyboardMove,
  type MoveDirection,
  type MoveTarget,
  placeOf,
  positionOf,
  samePlace,
  WIKI_DEPTH_MAX,
} from './tree-moves';
import { TREE_CONTROL_ATTRIBUTE, useTreeDrag } from './use-tree-drag';
import { WikiMoveDialog } from './WikiMoveDialog';
import { WikiTitleForm } from './WikiTitleForm';

interface WikiTreeProps {
  workspaceId: string;
  /** The workspace's live pages (`listWikiPages`). */
  pages: readonly WikiPageSummary[];
  /** The open page (`aria-current="page"`), if any. */
  currentPageId: string | null;
  /** Whether I may move this page to the trash (its creator or ADMIN/OWNER — FR-364). */
  canTrash: (page: WikiPageSummary) => boolean;
  /** Opens a page (Enter, or a click on its row). */
  onOpen: (pageId: string) => void;
  /**
   * After a page went to the trash from the tree, with the ids of its group (the page and its descendants). The trash
   * dialog stays open (busy) until it settles, then closes and puts the focus on the nearest row still there — the
   * screen of a trashed open page moves on first (WikiLayout).
   */
  onTrashed?: (page: WikiPageSummary, trashedIds: readonly string[]) => Promise<void> | void;
}

type Draft = { kind: 'create'; parentId: string | null } | { kind: 'rename'; pageId: string; version: number };

/** A rename's 409 says the tree was reloaded and asks for another save — in its form, or in a notification. */
const RENAME_ERRORS: ErrorMessageOverrides = { VERSION_CONFLICT: 'wiki:form.conflict' };

interface TrashTarget {
  page: WikiPageSummary;
  /** The page and its live descendants, also those the filter hides — the group the trash takes along (FR-354). */
  ids: string[];
  /** The rows that may take the focus once the page is gone, nearest first ({@link rowsAround}). */
  around: string[];
}

/** The trash dialog's messages for what others did meanwhile (trash is not idempotent — README §17.5). */
const TRASH_ERRORS = {
  VERSION_CONFLICT: 'wiki:trashConfirm.conflict',
  RESOURCE_NOT_FOUND: 'wiki:trashConfirm.gone',
} as const;

const NO_IDS: ReadonlySet<string> = new Set();

/** Alt+Shift+arrow → the keyboard move (FR-366). */
const MOVE_KEYS: Partial<Record<string, MoveDirection>> = {
  ArrowUp: 'up',
  ArrowDown: 'down',
  ArrowRight: 'indent',
  ArrowLeft: 'outdent',
};

/** What a refused move says (the tree goes back to where it was and is reloaded — `useMoveWikiPage`). */
const MOVE_ERRORS = {
  VERSION_CONFLICT: 'move.conflict',
  RESOURCE_NOT_FOUND: 'move.gone',
  WIKI_MOVE_INVALID: 'move.invalid',
  LIMIT_EXCEEDED: 'move.tooDeep',
} as const;

/** What a keyboard move that does nothing says. */
const MOVE_BLOCKED = {
  first: 'move.blocked.first',
  last: 'move.blocked.last',
  noPrevious: 'move.blocked.noPrevious',
  root: 'move.blocked.root',
  depth: 'move.blocked.depth',
} as const;

function treeItemId(prefix: string, pageId: string): string {
  return `${prefix}-item-${pageId}`;
}

function findItem(prefix: string, pageId: string): HTMLElement | null {
  return document.getElementById(treeItemId(prefix, pageId));
}

/**
 * The wiki's page tree — the WAI-ARIA APG tree view pattern (FR-366): `role="tree"` with a name, `treeitem`s with
 * `aria-level`, `aria-setsize`, `aria-posinset`, `aria-expanded` on parents, `aria-current="page"` on the open page and
 * children in `role="group"`. One item is in the Tab order (roving tabindex). Keys: Up/Down, Right (expand, then the
 * first child), Left (collapse, then the parent), Home/End and Enter (open). Shift+F10 (or the context-menu key) opens
 * the item's actions menu — add a child page, rename, move… and move to the trash; the same menu is behind each row's
 * "…" button for a pointer, next to its "+" (add a child page). New pages and renames are typed inline. A title filter
 * narrows the tree; it folds away behind its toggle (remembered in the browser — `ui-prefs`), and folding it clears it.
 * "Expand all" and "Collapse all" open or close every branch (under the filter, the filter's own). A click on a parent's
 * chevron folds or unfolds it without opening the page; the keys are described to assistive technology only (a
 * visually hidden description — the visible hint went in 2026-12-13).
 *
 * Pages move three ways, all with the same request (`useMoveWikiPage` — shown at once, undone when refused): Alt+Shift+
 * Up/Down among the siblings, Alt+Shift+Right under the previous sibling and Alt+Shift+Left after the parent; the move
 * dialog; and a mouse drag onto a row (before, after or inside it — `use-tree-drag`). A live region of its own (hidden,
 * polite — the filter's count stays on screen) says where the page went or why it did not, the branch it went into
 * opens, and the focus stays on the moved page until the user takes it elsewhere.
 */
export function WikiTree({
  workspaceId,
  pages,
  currentPageId,
  canTrash,
  onOpen,
  onTrashed,
}: WikiTreeProps) {
  const { t } = useTranslation('wiki');
  const errorText = useErrorText();
  const prefix = useId();
  const roots = useMemo(() => buildWikiTree(pages), [pages]);
  const queryClient = useQueryClient();
  const [expanded, setExpanded] = useState<ReadonlySet<string>>(() => new Set(ancestorIds(pages, currentPageId)));
  const [filter, setFilter] = useState({ query: '', collapsed: NO_IDS });
  const [activeId, setActiveId] = useState<string | null>(null);
  const [menuFor, setMenuFor] = useState<string | null>(null);
  const [draft, setDraft] = useState<Draft | null>(null);
  /** The open inline input as last rendered — for a save that settles after the user ended or replaced it. */
  const draftRef = useRef<Draft | null>(null);
  const [trashTarget, setTrashTarget] = useState<TrashTarget | null>(null);
  const [moving, setMoving] = useState<WikiPageSummary | null>(null);
  /** What the moves' live region says last: where a page went, or why it did not. */
  const [announcement, setAnnouncement] = useState('');
  const pendingFocus = useRef<string | null>(null);
  /**
   * The page just moved: its row takes the focus back each time a re-render (its new place, a rollback) took it — until
   * the move settles, or the user goes to another row (a key, a click, a press).
   */
  const keepFocus = useRef<string | null>(null);
  const actionChosen = useRef(false);
  const newPageButton = useRef<HTMLButtonElement>(null);
  const treeList = useRef<HTMLUListElement>(null);
  const [filterShown, setFilterShown] = useWikiUiPref('filterShown');
  const filterToggle = useRef<HTMLButtonElement>(null);
  const searchInput = useRef<HTMLInputElement>(null);
  /** The search box shown by its toggle takes the focus once it is rendered. */
  const focusSearch = useRef(false);
  const filterId = `${prefix}-filter`;
  const create = useCreateWikiPage(workspaceId);
  const rename = useRenameWikiPage(workspaceId);
  const trash = useTrashWikiPage(workspaceId);
  const move = useMoveWikiPage(workspaceId);

  // A folded filter never narrows the tree (folding clears it; this also covers a query left from before).
  const filtering = filterShown && filter.query.trim() !== '';
  const shown = useMemo(() => (filtering ? filterWikiTree(roots, filter.query) : roots), [filtering, roots, filter]);
  const isExpanded = useCallback(
    (pageId: string) => (filtering ? !filter.collapsed.has(pageId) : expanded.has(pageId)),
    [filtering, filter.collapsed, expanded],
  );
  const visible = useMemo(() => visibleTreeItems(shown, isExpanded), [shown, isExpanded]);
  const visibleIds = useMemo(() => new Set(visible.map((item) => item.node.page.id)), [visible]);
  const tabbableId =
    (activeId !== null && visibleIds.has(activeId) ? activeId : null) ??
    (currentPageId !== null && visibleIds.has(currentPageId) ? currentPageId : null) ??
    visible[0]?.node.page.id ??
    null;

  // Opening another page (a row, a breadcrumb, its address) shows it in the tree, which stays mounted from page to page
  // (the wiki layout route): its ancestors expand, also under the title filter, and it becomes the active row. Adjusted
  // while rendering, not in an effect, so the tree never paints the new page hidden first.
  const [shownPageId, setShownPageId] = useState(currentPageId);
  if (shownPageId !== currentPageId) {
    setShownPageId(currentPageId);
    if (currentPageId !== null) {
      setActiveId(currentPageId);
    }
    const ancestors = ancestorIds(pages, currentPageId);
    if (ancestors.some((id) => !expanded.has(id))) {
      setExpanded(new Set([...expanded, ...ancestors]));
    }
    if (ancestors.some((id) => filter.collapsed.has(id))) {
      setFilter({ ...filter, collapsed: new Set([...filter.collapsed].filter((id) => !ancestors.includes(id))) });
    }
  }

  // A focus asked for a row that was not rendered yet (just created) lands once it is — unless the focus has gone
  // somewhere else meanwhile: it may only come from the page itself (left there by a removed input) or the tree. A moved
  // row is a new element in another group (or loses the focus as its node moves): it takes it back the same way.
  useLayoutEffect(() => {
    const focused = document.activeElement;
    const mayTake = focused === null || focused === document.body || treeList.current?.contains(focused) === true;
    const pageId = pendingFocus.current;
    const element = pageId === null ? null : findItem(prefix, pageId);
    if (element) {
      pendingFocus.current = null;
      if (mayTake) {
        element.focus();
      }
    }
    // The moved row takes it back only from the page or another row — never from an inline title input or a row's
    // button the user went to meanwhile (W9 review N1).
    const now = document.activeElement;
    const mayTakeBack = now === null || now === document.body || (treeList.current?.contains(now) === true && now.getAttribute('role') === 'treeitem');
    const moved = keepFocus.current === null ? null : findItem(prefix, keepFocus.current);
    if (moved && now !== moved && mayTakeBack) {
      moved.focus();
    }
  });

  useLayoutEffect(() => {
    draftRef.current = draft;
  }, [draft]);

  useLayoutEffect(() => {
    if (focusSearch.current && searchInput.current) {
      focusSearch.current = false;
      searchInput.current.focus();
    }
  });

  /** The pages alive now: the tree as last loaded (a mutation settles after the reload it causes). */
  const livePageIds = () =>
    new Set((queryClient.getQueryData(wikiPagesQuery(workspaceId).queryKey) ?? pages).map((page) => page.id));

  /** The first row of `candidates` that is still alive, or null. */
  const firstLive = (candidates: readonly string[]): string | null => {
    const live = livePageIds();
    return candidates.find((id) => live.has(id)) ?? null;
  };

  /** Another row than the moved one took the focus or a press: the focus is the user's again. */
  const releaseFocus = (pageId: string) => {
    if (keepFocus.current !== pageId) {
      keepFocus.current = null;
    }
  };

  const focusItem = (pageId: string) => {
    releaseFocus(pageId);
    setActiveId(pageId);
    const element = findItem(prefix, pageId);
    if (element) {
      pendingFocus.current = null;
      element.focus();
    } else {
      pendingFocus.current = pageId;
    }
  };

  /**
   * The rows whose fold would hide the open inline input — a new page's parent and that parent's ancestors, a renamed
   * page's ancestors; none without an input or for one at the top level.
   */
  const draftBranch = (): readonly string[] => {
    if (draft === null) {
      return [];
    }
    if (draft.kind === 'create') {
      return draft.parentId === null ? [] : [...ancestorIds(pages, draft.parentId), draft.parentId];
    }
    return ancestorIds(pages, draft.pageId);
  };

  const setOpen = (pageId: string, open: boolean) => {
    if (!open && draftBranch().includes(pageId)) {
      // Folding the branch of the open inline input (its chevron, Left) ends the input as Esc does: hidden but still
      // open, it would keep its row's drag off and come back with the branch (UX-01 review R4). The focus goes to the
      // folded row (endDraft).
      endDraft(pageId);
    }
    if (filtering) {
      setFilter((current) => {
        const collapsed = new Set(current.collapsed);
        if (open) {
          collapsed.delete(pageId);
        } else {
          collapsed.add(pageId);
        }
        return { ...current, collapsed };
      });
    } else {
      setExpanded((current) => {
        const next = new Set(current);
        if (open) {
          next.add(pageId);
        } else {
          next.delete(pageId);
        }
        return next;
      });
    }
  };

  const openMenu = (pageId: string) => {
    actionChosen.current = false;
    setActiveId(pageId);
    setMenuFor(pageId);
  };

  const closeMenu = () => {
    const pageId = menuFor;
    setMenuFor(null);
    if (!actionChosen.current && pageId !== null) {
      focusItem(pageId);
    }
    actionChosen.current = false;
  };

  const runAction = (action: () => void) => {
    actionChosen.current = true;
    action();
  };

  /**
   * Shows a page's place: its ancestors (and itself) expand — also under the title filter, where only the rows collapsed
   * there are closed — so its row is rendered.
   */
  const reveal = (pageIds: readonly string[]) => {
    setExpanded((current) => (pageIds.every((id) => current.has(id)) ? current : new Set([...current, ...pageIds])));
    if (filtering) {
      setFilter((current) =>
        pageIds.some((id) => current.collapsed.has(id))
          ? { ...current, collapsed: new Set([...current.collapsed].filter((id) => !pageIds.includes(id))) }
          : current,
      );
    }
  };

  const startCreate = (parentId: string | null) => {
    keepFocus.current = null; // the focus goes to the inline input now, not back to a moved row (N1)
    if (parentId !== null) {
      setOpen(parentId, true);
    }
    setDraft({ kind: 'create', parentId });
  };

  /**
   * Expand all: every page with children opens. Under the title filter, every row the filter collapsed opens again
   * (the filter shows a match's ancestors open). The focus stays on the button.
   */
  const expandAll = () => {
    if (filtering) {
      setFilter((current) => (current.collapsed.size === 0 ? current : { ...current, collapsed: NO_IDS }));
    } else {
      setExpanded(new Set(pages.flatMap((page) => (page.parentId === null ? [] : [page.parentId]))));
    }
  };

  /**
   * Collapse all: every branch closes — under the filter, every parent it shows — so only the top level is left. An
   * open inline input below the top level ends as Esc does (R4 — see setOpen); the focus stays on the pressed button.
   */
  const collapseAll = (event: MouseEvent<HTMLButtonElement>) => {
    if (draftBranch().length > 0) {
      const button = event.currentTarget;
      setDraft(null);
      pendingFocus.current = null;
      button.focus();
    }
    if (filtering) {
      setFilter((current) => ({ ...current, collapsed: new Set(parentIdsOf(shown)) }));
    } else {
      setExpanded(NO_IDS);
    }
  };

  /**
   * Shows or hides the title filter (remembered in the browser). Shown, its search box takes the focus; hidden, its
   * query is cleared — every row is back — and the focus stays on the toggle.
   */
  const toggleFilter = () => {
    if (filterShown) {
      pendingFocus.current = null;
      setFilter({ query: '', collapsed: NO_IDS });
      setFilterShown(false);
      filterToggle.current?.focus();
    } else {
      focusSearch.current = true;
      setFilterShown(true);
    }
  };

  const startRename = (pageId: string, version: number) => {
    keepFocus.current = null; // as in startCreate (N1)
    setDraft({ kind: 'rename', pageId, version });
  };

  /** Ends the inline input and puts the focus on a row, or on the "New page" button when there is none (null). */
  const endDraft = (focusId: string | null) => {
    setDraft(null);
    if (focusId !== null) {
      focusItem(focusId);
    } else {
      pendingFocus.current = null;
      newPageButton.current?.focus();
    }
  };

  /**
   * A row went away under the user's action — trashed or gone meanwhile, with what the tree shows below it: the focus
   * goes to the nearest row still there (below, else above — `candidates`), else to the "New page" button.
   */
  const fallbackFocus = (candidates: readonly string[]): HTMLElement | null => {
    const next = firstLive(candidates);
    if (next === null) {
      return newPageButton.current;
    }
    setActiveId(next);
    return findItem(prefix, next) ?? newPageButton.current;
  };

  /**
   * Whether the focus is lost: on the page itself, or in the node (`data-tree-node-id` — its row and the group below
   * it) of a page the tree as last loaded no longer has. A mutation settles once its reload is in the cache but before
   * that is rendered (the query's observers hear of it on a later task), so such a row can still hold the focus it takes
   * away next (F-FU02-2). The page itself counts as lost whatever put the focus there — as for `pendingFocus` and a
   * refused move.
   */
  const focusLost = (): boolean => {
    const focused = document.activeElement;
    if (focused === null || focused === document.body) {
      return true;
    }
    const live = livePageIds();
    for (
      let node = focused.closest('[data-tree-node-id]');
      node !== null;
      node = node.parentElement?.closest('[data-tree-node-id]') ?? null
    ) {
      const pageId = node.getAttribute('data-tree-node-id');
      if (pageId !== null && !live.has(pageId)) {
        return true;
      }
    }
    return false;
  };

  /**
   * Whether an inline input stands in a page the tree as last loaded no longer has: the renamed page, or a new page's
   * parent. A live page's ancestors are live too (the trash takes the subtree), so that one page tells (F-FU02-2).
   */
  const inGonePage = (input: Draft): boolean => {
    const pageId = input.kind === 'rename' ? input.pageId : input.parentId;
    return pageId !== null && !livePageIds().has(pageId);
  };

  const startTrash = (item: VisibleTreeItem) => {
    focusItem(item.node.page.id);
    setTrashTarget({
      page: item.node.page,
      ids: subtreeIds(pages, item.node.page.id),
      around: rowsAround(visible, item.node.page.id),
    });
  };

  /** A new text each time, so the same message twice is announced twice. */
  const announce = (text: string) => setAnnouncement((previous) => (previous === text ? `${text}\u200b` : text));

  /** The pages as last loaded, or as the move on its way shows them. */
  const livePages = () => queryClient.getQueryData(wikiPagesQuery(workspaceId).queryKey) ?? pages;

  const movedMessage = (pageId: string, title: string): string => {
    const place = positionOf(livePages(), pageId);
    if (!place) {
      return '';
    }
    const values = { title, position: place.position, total: place.count };
    return place.parent
      ? t('move.movedUnder', { ...values, parent: place.parent.title })
      : t('move.movedRoot', values);
  };

  const moveError = (error: unknown, title: string): string => {
    const code = isApiError(error) ? error.code : null;
    const key = code !== null && code in MOVE_ERRORS ? MOVE_ERRORS[code as keyof typeof MOVE_ERRORS] : 'move.failed';
    return t(key, { title, max: WIKI_DEPTH_MAX });
  };

  /**
   * Moves a page — the one way of the shortcuts, the drag and the dialog. The page shows in its new place at once (its
   * new parent and all that parent's ancestors expand, so its row is there — a dialog move can go into any closed
   * branch) and keeps the focus; the live region then says where it is, or why it went back. One move at a time: the
   * next waits until the tree has the server's answer.
   */
  const movePage = (page: WikiPageSummary, target: MoveTarget) => {
    const place = placeOf(livePages(), page.id);
    if (place === null || samePlace(place, target)) {
      // Nothing would change (a drop on its own place, the dialog confirmed as it opened): no request.
      focusItem(page.id);
      return;
    }
    if (move.isPending) {
      focusItem(page.id);
      announce(t('move.busy'));
      return;
    }
    if (target.parentId !== null) {
      // The new parent is not inside the moved subtree (refused before), so its ancestors stay as they are now.
      reveal([...ancestorIds(livePages(), target.parentId), target.parentId]);
    }
    const around = rowsAround(visible, page.id);
    keepFocus.current = page.id;
    setActiveId(page.id);
    move.mutate(
      { pageId: page.id, ...target },
      {
        onSuccess: (saved) => announce(movedMessage(saved.id, page.title)),
        onError: (error) => {
          announce(moveError(error, page.title));
          if (!livePageIds().has(page.id)) {
            // The page itself went to the trash meanwhile (404): the reloaded tree has no row for it. The nearest row
            // takes the focus only while it is still the moved page's — not after the user went on (W9 review N2).
            const focused = document.activeElement;
            const stillOurs =
              keepFocus.current === page.id &&
              (focused === null || focused === document.body || treeList.current?.contains(focused) === true);
            keepFocus.current = null;
            if (stillOurs) {
              fallbackFocus(around)?.focus();
            }
          }
        },
        onSettled: () => {
          // After the reload's render the row stays where it is: the focus is the user's again.
          setTimeout(() => {
            if (keepFocus.current === page.id) {
              keepFocus.current = null;
            }
          }, 0);
        },
      },
    );
  };

  const moveByKey = (page: WikiPageSummary, direction: MoveDirection) => {
    const result = keyboardMove(livePages(), page.id, direction);
    if (result === null) {
      return;
    }
    if ('blocked' in result) {
      announce(t(MOVE_BLOCKED[result.blocked], { title: page.title, max: WIKI_DEPTH_MAX }));
      return;
    }
    movePage(page, result.target);
  };

  const {
    drag,
    control: dragControl,
    ghost,
  } = useTreeDrag({ pages: livePages, canStart: () => draft === null && !move.isPending, onDrop: movePage });

  const onKeyDown = (event: KeyboardEvent<HTMLElement>) => {
    const target = event.target as HTMLElement;
    const pageId = target.getAttribute('role') === 'treeitem' ? target.dataset['pageId'] : undefined;
    const index = pageId === undefined ? -1 : visible.findIndex((item) => item.node.page.id === pageId);
    const item = visible[index];
    if (!item || pageId === undefined) {
      return;
    }
    const hasChildren = item.node.children.length > 0;
    const open = hasChildren && isExpanded(pageId);
    const modified = event.altKey || event.ctrlKey || event.metaKey;
    const moveDirection =
      event.altKey && event.shiftKey && !event.ctrlKey && !event.metaKey ? MOVE_KEYS[event.key] : undefined;
    const go = (to: VisibleTreeItem | undefined) => {
      if (to) {
        focusItem(to.node.page.id);
      }
    };
    if ((event.key === 'F10' && event.shiftKey && !modified) || event.key === 'ContextMenu') {
      openMenu(pageId);
    } else if (moveDirection) {
      moveByKey(item.node.page, moveDirection);
    } else if (modified || event.shiftKey) {
      // Other combinations are the browser's.
      return;
    } else if (event.key === 'ArrowDown') {
      go(visible[index + 1]);
    } else if (event.key === 'ArrowUp') {
      go(visible[index - 1]);
    } else if (event.key === 'ArrowRight') {
      if (hasChildren && !open) {
        setOpen(pageId, true);
      } else if (open) {
        go(visible[index + 1]);
      }
    } else if (event.key === 'ArrowLeft') {
      if (open) {
        setOpen(pageId, false);
      } else if (item.parentId !== null) {
        focusItem(item.parentId);
      }
    } else if (event.key === 'Home') {
      go(visible[0]);
    } else if (event.key === 'End') {
      go(visible[visible.length - 1]);
    } else if (event.key === 'Enter') {
      onOpen(pageId);
    } else {
      return;
    }
    event.preventDefault();
  };

  const visibleByPage = new Map(visible.map((item) => [item.node.page.id, item]));
  /** Where a new page is being typed: its parent (null — at the root), or undefined without such a draft. */
  const draftParentId = draft?.kind === 'create' ? draft.parentId : undefined;

  const createDraft = (parentId: string | null, level: number, siblings: number) =>
    draftParentId === parentId ? (
      <li
        // ARIA 1.2 requires no aria-selected on a treeitem, but the linter's aria-query 5.3 still has the ARIA 1.1
        // rule; only the open page is the selected item (APG single selection), and a draft never is.
        // eslint-disable-next-line jsx-a11y/role-has-required-aria-props
        role="treeitem"
        aria-label={t('form.newTitle')}
        aria-level={level}
        aria-setsize={siblings + 1}
        aria-posinset={siblings + 1}
        tabIndex={-1}
        className="tf-wiki-tree-item"
        onContextMenu={(event) => {
          // The draft is no page yet: it has no actions menu, and a right-click on its buttons must not open the parent
          // row's (the event would bubble up to it). The browser's own menu stays.
          event.stopPropagation();
        }}
      >
        <div className="tf-wiki-tree-row" style={{ paddingInlineStart: indent(level) }}>
          <span className="tf-wiki-tree-toggle" aria-hidden="true" />
          <WikiTitleForm
            label={t('form.newTitle')}
            initialTitle=""
            onCancel={() => endDraft(parentId)}
            onSubmit={async (title) => {
              let page: WikiPageSummary;
              try {
                page = await create.mutateAsync({ title, ...(parentId === null ? {} : { parentId }) });
              } catch (error) {
                if (parentId !== null && isApiError(error, 'RESOURCE_NOT_FOUND')) {
                  // The parent went to the trash meanwhile. The tree was reloaded before this answer arrived (the
                  // mutation settles after it), so the parent's row and this draft inside it are gone: say so, and
                  // move the focus to the nearest row still there.
                  notifyError(t('form.parentGone'));
                  endDraft(firstLive(rowsAround(visible, parentId)));
                  return;
                }
                throw error;
              }
              notifySuccess(t('form.created', { title: page.title }));
              // A title the filter hides would never show its row: the focus stays near the draft instead.
              endDraft(!filtering || titleMatches(page.title, filter.query) ? page.id : parentId);
            }}
          />
        </div>
      </li>
    ) : null;

  const renderNodes = (nodes: readonly WikiTreeNode[]): ReactNode =>
    nodes.map((node) => {
      const item = visibleByPage.get(node.page.id);
      if (!item) {
        return null;
      }
      const { page } = node;
      const hasChildren = node.children.length > 0;
      const open = hasChildren && isExpanded(page.id);
      const renameDraft = draft?.kind === 'rename' && draft.pageId === page.id ? draft : null;
      const renaming = renameDraft !== null;
      const showGroup = open || draftParentId === page.id;
      const titleId = `${treeItemId(prefix, page.id)}-title`;
      const dropZone = drag?.overId === page.id ? (drag.target ? (drag.zone ?? undefined) : 'none') : undefined;
      return (
        // The treeitem is the row only; its group of children is a sibling inside an `li` without a role (as in the
        // APG navigation tree view): a treeitem named by its title must not hold its children's titles as visible
        // text (axe label-content-name-mismatch, serious — found by the W14 E2E). The hierarchy is in `aria-level`,
        // `aria-setsize` and `aria-posinset`; the group belongs to the tree or the group around it.
        // `data-tree-node-id` marks the page's whole node — its row and its group (`focusLost`).
        <li key={page.id} role="none" className="tf-wiki-tree-node" data-tree-node-id={page.id}>
          <div
            id={treeItemId(prefix, page.id)}
            role="treeitem"
            aria-labelledby={titleId}
            aria-level={item.level}
            // A new page being typed among its siblings counts as one of them.
            aria-setsize={item.setSize + (draftParentId === item.parentId ? 1 : 0)}
            aria-posinset={item.posInSet}
            // Expanded while its group is shown — also a page without children yet that shows a new page's draft.
            aria-expanded={showGroup ? true : hasChildren ? false : undefined}
            aria-current={page.id === currentPageId ? 'page' : undefined}
            // The open page is the selected item (APG single selection that does not follow the focus); the others carry
            // no aria-selected at all, so screen readers do not say "not selected" on every row next to aria-current.
            aria-selected={page.id === currentPageId ? true : undefined}
            tabIndex={page.id === tabbableId ? 0 : -1}
            data-page-id={page.id}
            className="tf-wiki-tree-item"
            onFocus={(event) => {
              if (event.target === event.currentTarget) {
                releaseFocus(page.id);
                setActiveId(page.id);
              }
            }}
            onContextMenu={(event) => {
              // A right-click (or the browser's own event for Shift+F10 and the context-menu key) opens the row's actions
              // menu, not the browser's. In the rename input the browser's menu stays (paste …). Only the innermost
              // treeitem handles it.
              if ((event.target as HTMLElement).closest('input, textarea')) {
                return;
              }
              event.preventDefault();
              event.stopPropagation();
              if (!renaming) {
                openMenu(page.id);
              }
            }}
          >
            <div
              // The keys are the treeitem's (the tree handles them); a click on the row is the pointer's Enter, and a
              // mouse drag from it moves the page (`use-tree-drag` finds the drop row by `data-drop-page-id`).
              role="presentation"
              className="tf-wiki-tree-row"
              data-current={page.id === currentPageId || undefined}
              data-drop-page-id={page.id}
              // Its children are shown right below it: the bottom of the row is above the first of them (a drop there).
              data-drop-open={open || undefined}
              data-drop={dropZone}
              data-drag-source={drag?.subtree.has(page.id) || undefined}
              style={{
                paddingInlineStart: indent(item.level),
                // Above the first child: the line starts where the children's rows do.
                ...(dropZone === 'first' ? { '--tf-wiki-tree-drop-indent': indent(item.level + 1) } : {}),
              }}
              onPointerDown={(event) => {
                releaseFocus(page.id);
                if (!renaming) {
                  dragControl.press(event, page);
                }
              }}
              onPointerMove={dragControl.follow}
              onPointerUp={dragControl.release}
              onPointerCancel={dragControl.cancel}
              onLostPointerCapture={dragControl.lose}
              onClick={() => {
                if (dragControl.takeClick()) {
                  return;
                }
                if (!renaming) {
                  setActiveId(page.id);
                  onOpen(page.id);
                }
              }}
            >
              <span
                className="tf-wiki-tree-toggle"
                aria-hidden="true"
                data-open={open || undefined}
                // A parent's chevron folds it with a click: the row must not capture its press (`use-tree-drag`).
                {...(hasChildren ? { [TREE_CONTROL_ATTRIBUTE]: '' } : {})}
                onClick={(event) => {
                  if (hasChildren) {
                    event.stopPropagation();
                    setOpen(page.id, !open);
                    focusItem(page.id);
                  }
                }}
              >
                {hasChildren ? <ChevronDownIcon size={14} /> : null}
              </span>
              <span id={titleId} className="tf-wiki-tree-title" hidden={renaming || undefined}>
                {page.title}
              </span>
              {renameDraft ? (
                <WikiTitleForm
                  label={t('form.rename', { title: page.title })}
                  initialTitle={page.title}
                  errorOverrides={RENAME_ERRORS}
                  onCancel={() => endDraft(page.id)}
                  onSubmit={async (title) => {
                    if (title === page.title) {
                      endDraft(page.id);
                      return;
                    }
                    // Whether this input is still the open one when the answer comes. The user may have ended it (its
                    // branch folded, Esc) or replaced it (another input) while the save was out: then the answer is
                    // told in a notification and no input is ended or reopened — not on a row the user folded away, and
                    // a newer input keeps its text and the focus (FU-02 — F-UX01-3 for the errors; F-FU02-2 — D-140
                    // for the success and the 404).
                    const stillOpen = () => draftRef.current === renameDraft;
                    try {
                      const renamed = await rename.mutateAsync({ pageId: page.id, version: renameDraft.version, title });
                      notifySuccess(t('form.renamed', { title: renamed.title }));
                      if (stillOpen()) {
                        endDraft(page.id);
                      }
                    } catch (error) {
                      if (isApiError(error, 'RESOURCE_NOT_FOUND')) {
                        // The page went to the trash meanwhile; the reloaded tree no longer has its row and this input.
                        notifyError(t('form.pageGone'));
                        // The rows that may take the focus, nearest first: those still shown — not one in a branch
                        // folded while the save was out (F-FU02-2 review R4).
                        const around = rowsAround(visible, page.id).filter((id) => findItem(prefix, id) !== null);
                        if (stillOpen()) {
                          endDraft(firstLive(around));
                          return;
                        }
                        const current = draftRef.current;
                        if (current !== null && inGonePage(current)) {
                          // A newer input inside the gone pages (the same page's rename opened again, a descendant's, a
                          // new page under one) goes with its row: it is ended — left open without a row, it would keep
                          // the drag off (F-FU02-2 review R1).
                          setDraft(null);
                        }
                        if (focusLost()) {
                          // The focus was left on a gone row (Esc) or input, or on the page: the nearest row still
                          // there takes it, else "New page". A newer input in a live place, or wherever else the user
                          // went, keeps it.
                          fallbackFocus(around)?.focus();
                        }
                        return;
                      }
                      if (!stillOpen()) {
                        // No form shows the error, so a notification does; the input stays closed.
                        notifyError(errorText(error, RENAME_ERRORS).message);
                        return;
                      }
                      // After a 409 the tree was reloaded (the mutation settles after the refetch): the next save is a
                      // deliberate one over the version now on screen.
                      const latest = queryClient
                        .getQueryData(wikiPagesQuery(workspaceId).queryKey)
                        ?.find((candidate) => candidate.id === page.id);
                      if (latest) {
                        startRename(page.id, latest.version);
                      }
                      throw error;
                    }
                  }}
                />
              ) : (
                // "+" and "…" show on hover, focus, the open page and an open menu (wiki-tree.css); both stay out of
                // the Tab order — the keys are Shift+F10 and the menu's "Add child page".
                <span className="tf-wiki-tree-row-actions">
                  <ActionIcon
                    variant="subtle"
                    color="gray"
                    size={24}
                    tabIndex={-1}
                    aria-label={t('actions.addChildFor', { title: page.title })}
                    className="tf-wiki-tree-row-action"
                    onClick={(event) => {
                      event.stopPropagation();
                      startCreate(page.id);
                    }}
                  >
                    <PlusIcon size={14} />
                  </ActionIcon>
                  <ItemActions
                    page={page}
                    opened={menuFor === page.id}
                    onOpenRequest={() => openMenu(page.id)}
                    onClose={closeMenu}
                  >
                    <Menu.Item data-autofocus onClick={() => runAction(() => startCreate(page.id))}>
                      {t('actions.addChild')}
                    </Menu.Item>
                    <Menu.Item
                      onClick={() => runAction(() => startRename(page.id, page.version))}
                    >
                      {t('actions.rename')}
                    </Menu.Item>
                    <Menu.Item onClick={() => runAction(() => setMoving(page))}>{t('actions.move')}</Menu.Item>
                    {canTrash(page) ? (
                      <Menu.Item onClick={() => runAction(() => startTrash(item))}>
                        {t('actions.trash')}
                      </Menu.Item>
                    ) : null}
                  </ItemActions>
                </span>
              )}
            </div>
          </div>
          {showGroup ? (
            // The dotted guide of this group runs below the parent's chevron (wiki-tree.css).
            <ul role="group" className="tf-wiki-tree-group" style={{ '--tf-wiki-tree-guide': guide(item.level) } as CSSProperties}>
              {open ? renderNodes(node.children) : null}
              {createDraft(page.id, item.level + 1, open ? node.children.length : 0)}
            </ul>
          ) : null}
        </li>
      );
    });

  const shownCount = countNodes(shown);

  return (
    <Stack gap="xs" className="tf-wiki-tree-panel">
      {/* The tree's header: "New page" (the root create control) and the icon buttons — the filter's toggle, expand all
          and collapse all (named by aria-label; no per-button floating tooltip). */}
      <Group gap={4} justify="space-between" wrap="nowrap" className="tf-wiki-tree-header">
        <Button
          ref={newPageButton}
          size="compact-sm"
          leftSection={<PlusIcon size={14} />}
          onClick={() => startCreate(null)}
        >
          {t('tree.newPage')}
        </Button>
        <Group gap={2} wrap="nowrap">
          <ActionIcon
            ref={filterToggle}
            {...HEADER_BUTTON}
            aria-label={t('tree.filterToggle')}
            aria-expanded={filterShown}
            aria-controls={filterId}
            onClick={toggleFilter}
          >
            <SearchIcon size={16} />
          </ActionIcon>
          <ActionIcon {...HEADER_BUTTON} aria-label={t('tree.expandAll')} onClick={expandAll}>
            <ExpandAllIcon size={16} />
          </ActionIcon>
          <ActionIcon {...HEADER_BUTTON} aria-label={t('tree.collapseAll')} onClick={collapseAll}>
            <CollapseAllIcon size={16} />
          </ActionIcon>
        </Group>
      </Group>
      {/* Always mounted (the toggle's aria-controls); the search box only while the filter is shown. */}
      <div id={filterId} className="tf-wiki-tree-filter">
        {filterShown ? (
          <TextInput
            ref={searchInput}
            size="xs"
            type="search"
            label={t('tree.filterLabel')}
            placeholder={t('tree.filterPlaceholder')}
            value={filter.query}
            onChange={(event) => {
              // A focus still waiting for a row must not jump out of the search box when that row shows up.
              pendingFocus.current = null;
              keepFocus.current = null;
              setFilter({ query: event.currentTarget.value, collapsed: NO_IDS });
            }}
          />
        ) : null}
      </div>
      <Stack gap={4}>
        {/* The keys, for assistive technology only: the tree's description (aria-describedby). */}
        <VisuallyHidden id={`${prefix}-hint`}>{t('tree.hint')}</VisuallyHidden>
        {/* Always mounted, so a screen reader announces the first count too (a live region inserted together with its
            text often is not): the filter's count; empty without a filter. */}
        <Text size="xs" role="status">
          {filtering
            ? shownCount === 0
              ? t('tree.noMatches')
              : t('tree.matches', { count: countMatches(shown, filter.query) })
            : null}
        </Text>
        {/* The moves' own live region, always mounted too: where the last move put a page, or why it did not. Hidden —
            the row itself shows the move — so it never covers the filter's count. */}
        <VisuallyHidden aria-live="polite" aria-atomic="true" className="tf-wiki-tree-moves">
          {announcement}
        </VisuallyHidden>
      </Stack>
      {pages.length === 0 && draft === null ? <Text size="sm">{t('tree.empty')}</Text> : null}
      {shownCount > 0 || draftParentId !== undefined ? (
        // Scrolls on its own inside the sticky side panel (wiki-layout.css), the header above staying in place.
        <div className="tf-wiki-tree-scroll">
          <ul
            ref={treeList}
            role="tree"
            aria-label={t('tree.label')}
            aria-describedby={`${prefix}-hint`}
            className="tf-wiki-tree"
            onKeyDown={onKeyDown}
          >
            {renderNodes(shown)}
            {createDraft(null, 1, shown.length)}
          </ul>
        </div>
      ) : null}
      <ConfirmDialog
        opened={trashTarget !== null}
        targetKey={trashTarget?.page.id ?? 'none'}
        title={t('trashConfirm.title')}
        confirmLabel={t('trashConfirm.confirm')}
        danger
        errorOverrides={TRASH_ERRORS}
        onClose={() => {
          const target = trashTarget;
          setTrashTarget(null);
          // The row that opened the dialog may have left a reloaded tree meanwhile (the dialog would give the focus
          // back to it): the nearest row still there takes it instead.
          if (target && !findItem(prefix, target.page.id)) {
            fallbackFocus(target.around)?.focus();
          }
        }}
        focusAfterSuccess={() => fallbackFocus(trashTarget?.around ?? [])}
        onConfirm={async () => {
          if (!trashTarget) {
            return;
          }
          const { page, ids } = trashTarget;
          try {
            await trash.mutateAsync({ pageId: page.id, version: page.version });
          } catch (error) {
            if (isApiError(error, 'RESOURCE_NOT_FOUND')) {
              // Someone else trashed it first (a second trash is 404 — README §17.5); the tree was reloaded. Nothing
              // is left to confirm: the dialog closes, says so, and the focus goes to the nearest row still there.
              notifyError(t('trashConfirm.gone'));
              setTrashTarget(null);
              return;
            }
            if (isApiError(error, 'VERSION_CONFLICT')) {
              // Changed meanwhile (renamed, moved): the reloaded tree has its new version and group, so the next
              // confirmation is a deliberate one over what the dialog now says.
              const latestPages = queryClient.getQueryData(wikiPagesQuery(workspaceId).queryKey) ?? [];
              const latest = latestPages.find((candidate) => candidate.id === page.id);
              if (latest) {
                setTrashTarget({ ...trashTarget, page: latest, ids: subtreeIds(latestPages, latest.id) });
              }
            }
            throw error;
          }
          notifySuccess(t('trashConfirm.done', { title: page.title }));
          await onTrashed?.(page, ids);
          setTrashTarget(null);
        }}
      >
        <Text>
          {trashTarget && trashTarget.ids.length > 1
            ? t('trashConfirm.bodyWithChildren', { title: trashTarget.page.title, count: trashTarget.ids.length - 1 })
            : t('trashConfirm.body', { title: trashTarget?.page.title ?? '' })}
        </Text>
        <Text size="sm">{t('trashConfirm.restorable')}</Text>
      </ConfirmDialog>
      <WikiMoveDialog
        page={moving}
        pages={pages}
        onCancel={() => {
          const page = moving;
          setMoving(null);
          if (page && findItem(prefix, page.id)) {
            focusItem(page.id);
          } else if (page) {
            fallbackFocus([])?.focus();
          }
        }}
        onMove={(page, target) => {
          setMoving(null);
          focusItem(page.id);
          movePage(page, target);
        }}
      />
      {drag
        ? // The page under the pointer; the pointer goes through it to the row below (the drop target). Rendered in the
          // document's body: inside the sticky side panel (a stacking context) it would pass under the app header and
          // the navigation (UX-01 review R3).
          createPortal(
            <Paper
              ref={ghost}
              withBorder
              shadow="md"
              px="xs"
              py={4}
              radius="sm"
              aria-hidden="true"
              className="tf-wiki-tree-ghost"
              style={{ transform: `translate(${drag.startX + 12}px, ${drag.startY + 12}px)` }}
            >
              <Text size="sm" fw={600} lineClamp={1}>
                {drag.page.title}
              </Text>
            </Paper>,
            document.body,
          )
        : null}
    </Stack>
  );
}

function indent(level: number): string {
  return `calc(var(--mantine-spacing-md) * ${level - 1})`;
}

/**
 * Where the dotted guide of a parent's children runs: below the middle of the parent's chevron — its row's inline-start
 * bar (3 px), its indent and half the 24 px chevron.
 */
function guide(parentLevel: number): string {
  return `calc(${indent(parentLevel)} + 15px)`;
}

/** The tree header's icon buttons: quiet, and 28 px — above the 24 px minimum target (WCAG 2.5.8). */
const HEADER_BUTTON = { variant: 'subtle', color: 'gray', size: 28 } as const;

/** The pages of a (filtered) tree that show children — what "Collapse all" closes under the filter. */
function parentIdsOf(nodes: readonly WikiTreeNode[]): string[] {
  return nodes.flatMap((node) =>
    node.children.length > 0 ? [node.page.id, ...parentIdsOf(node.children)] : [],
  );
}

/** Pages of the filtered tree whose own title matches (their ancestors are shown only for context). */
function countMatches(nodes: readonly WikiTreeNode[], query: string): number {
  const needle = query.trim().toLocaleLowerCase();
  return nodes.reduce(
    (sum, node) =>
      sum + (node.page.title.toLocaleLowerCase().includes(needle) ? 1 : 0) + countMatches(node.children, query),
    0,
  );
}

interface ItemActionsProps {
  page: WikiPageSummary;
  opened: boolean;
  onOpenRequest: () => void;
  onClose: () => void;
  children: ReactNode;
}

/**
 * A row's "…" button and its actions menu. The button is out of the Tab order (the tree is one Tab stop; Shift+F10
 * opens the menu from the row). The Mantine menu exists only while it is open — a menu per row would cost every row of
 * a 2,000-page tree its listeners and floating position (as the board's status menu found, P8-T10). Mounted open, the
 * menu does not return the focus itself; the tree puts it back on the row unless an action took it elsewhere.
 */
function ItemActions({ page, opened, onOpenRequest, onClose, children }: ItemActionsProps) {
  const { t } = useTranslation('wiki');
  const buttonProps = {
    variant: 'subtle',
    color: 'gray',
    size: 24,
    tabIndex: -1,
    'aria-label': t('actions.menuFor', { title: page.title }),
    'aria-haspopup': 'menu',
    className: 'tf-wiki-tree-actions tf-wiki-tree-row-action',
  } as const;

  if (!opened) {
    return (
      <ActionIcon
        {...buttonProps}
        aria-expanded={false}
        onClick={(event) => {
          event.stopPropagation();
          onOpenRequest();
        }}
      >
        <MoreIcon size={16} />
      </ActionIcon>
    );
  }
  return (
    <Menu
      opened
      onChange={(next) => {
        if (!next) {
          onClose();
        }
      }}
      position="bottom-end"
      withinPortal
      withInitialFocusPlaceholder={false}
    >
      <Menu.Target>
        <ActionIcon {...buttonProps} onClick={(event) => event.stopPropagation()}>
          <MoreIcon size={16} />
        </ActionIcon>
      </Menu.Target>
      <Menu.Dropdown onClick={(event) => event.stopPropagation()}>{children}</Menu.Dropdown>
    </Menu>
  );
}
