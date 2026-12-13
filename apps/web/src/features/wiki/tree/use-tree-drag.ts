import { type PointerEvent as ReactPointerEvent, useEffect, useMemo, useRef, useState } from 'react';

import type { WikiPageSummary } from '../api';
import { subtreeIds } from './build-tree';
import { dropTarget, type DropZone, type MoveTarget } from './tree-moves';

/** Pixels the pointer travels before a press on a row becomes a drag, so a click stays a click (as on the board). */
const DRAG_THRESHOLD = 5;
/**
 * On a row's own pointer controls that are no buttons: the chevron of a parent (an `aria-hidden` span — the keys and
 * `aria-expanded` are the treeitem's). A press on it must not be captured by the row, or its click would be retargeted
 * to the row and open the page instead of folding it (2026-12-13).
 */
export const TREE_CONTROL_ATTRIBUTE = 'data-tree-control';
/**
 * A press on these never starts a drag and is never captured by the row: the row's "+" and "…" buttons, a parent's
 * chevron, the inline title input and its buttons keep their clicks and keys (the keyboard and screen reader way stays
 * Alt+Shift+arrows and the move dialog — FR-366).
 */
const INTERACTIVE = `a, button, input, select, textarea, [role="menuitem"], [${TREE_CONTROL_ATTRIBUTE}]`;
/** The tree's rows carry their page ID here; the drop target is the row under the pointer. */
export const DROP_ROW_ATTRIBUTE = 'data-drop-page-id';
/** On the row of a parent whose children are shown right below it (expanded, with children on screen). */
export const DROP_OPEN_ATTRIBUTE = 'data-drop-open';
/**
 * The top and bottom quarter of a row put the page before or after it; the middle puts it inside, as the last child.
 * Below an expanded parent come its children, not its next sibling: there the bottom quarter puts the page above them,
 * as the first child — where the line at the row's bottom edge is drawn.
 */
const EDGE_ZONE = 0.25;

/** A drag in progress: the page, the row under the pointer with the zone, and where the page would go (null — refused). */
export interface TreeDragState {
  page: WikiPageSummary;
  /** The page and its descendants: they are never drop targets. */
  subtree: ReadonlySet<string>;
  overId: string | null;
  zone: DropZone | null;
  target: MoveTarget | null;
  /** The pointer when the drag started — the ghost's first place; it then follows the pointer on its own. */
  startX: number;
  startY: number;
}

/** What a row needs to be dragged; one object for the whole tree. */
export interface TreeDragControl {
  press: (event: ReactPointerEvent<HTMLElement>, page: WikiPageSummary) => void;
  follow: (event: ReactPointerEvent<HTMLElement>) => void;
  release: (event: ReactPointerEvent<HTMLElement>) => void;
  /** `pointercancel`: the browser took the pointer (a scroll gesture, a system dialog). */
  cancel: () => void;
  /** `lostpointercapture` before the release (the window lost focus, the row left the page). */
  lose: () => void;
  /** Whether the click that follows a release ended a drag — it must not open the page; true once. */
  takeClick: () => boolean;
}

interface Press {
  page: WikiPageSummary;
  pointerId: number;
  startX: number;
  startY: number;
  /** The row pressed. Once it has left the page (a reload without it), its pointer capture went too: the drag is over. */
  row: HTMLElement;
}

interface Over {
  overId: string | null;
  zone: DropZone | null;
}

/** The row under a point (`document.elementsFromPoint` — the ghost lets the pointer through) and the zone in it. */
function overAt(x: number, y: number): Over {
  const elements = typeof document.elementsFromPoint === 'function' ? document.elementsFromPoint(x, y) : [];
  for (const element of elements) {
    const row = element.closest(`[${DROP_ROW_ATTRIBUTE}]`);
    const overId = row?.getAttribute(DROP_ROW_ATTRIBUTE);
    if (row && overId) {
      const bounds = row.getBoundingClientRect();
      const offset = bounds.height > 0 ? (y - bounds.top) / bounds.height : 0.5;
      const bottom = row.hasAttribute(DROP_OPEN_ATTRIBUTE) ? 'first' : 'after';
      return { overId, zone: offset < EDGE_ZONE ? 'before' : offset > 1 - EDGE_ZONE ? bottom : 'inside' };
    }
  }
  return { overId: null, zone: null };
}

interface TreeDragOptions {
  /** The live pages: read when the pointer moves and when the page is dropped (the tree may have been reloaded). */
  pages: () => readonly WikiPageSummary[];
  /** No drag starts while this is false (a move on its way, an inline input open). */
  canStart: () => boolean;
  /** The same move the shortcuts and the dialog make — the drag is only another way to ask for it. */
  onDrop: (page: WikiPageSummary, target: MoveTarget) => void;
}

/**
 * Dragging pages in the tree with pointer events (D-067 — no library, as `features/board/use-board-drag.ts`): a mouse
 * press on a row outside its buttons, chevron and input, a move of a few pixels to start, the pointer captured by the row so the
 * drag follows it anywhere, the row under the pointer as the target — before, after or inside it by where the pointer
 * is in the row (above the first child at the bottom of an expanded parent) — with the page itself, its descendants
 * and places past the depth limit refused, and Esc (or a lost capture) to cancel without a request. A drag whose row
 * left the page meanwhile (the tree was reloaded without it) ends with the next pointer event — the browser reports the
 * lost capture to the document — and every press starts afresh. Touch and pen keep scrolling; they, like the keyboard
 * and screen readers, use the shortcuts and the move dialog (FR-366). Nothing is left listening once the drag ends or
 * the tree goes.
 *
 * Attach `ghost` to the page image that follows the pointer (rendered while `drag` is set, `position: fixed`,
 * `pointer-events: none`, hidden from assistive technology).
 */
export function useTreeDrag({ pages, canStart, onDrop }: TreeDragOptions) {
  const [drag, setDrag] = useState<TreeDragState | null>(null);
  const ghost = useRef<HTMLDivElement>(null);
  const press = useRef<Press | null>(null);
  const dragging = useRef(false);
  const clickAfterDrag = useRef(false);
  const latest = useRef({ pages, canStart, onDrop });
  useEffect(() => {
    latest.current = { pages, canStart, onDrop };
  });

  const control = useMemo(() => {
    const reset = () => {
      press.current = null;
      dragging.current = false;
      setDrag(null);
    };

    const targetOf = (page: WikiPageSummary, { overId, zone }: Over): MoveTarget | null =>
      overId === null || zone === null ? null : dropTarget(latest.current.pages(), page.id, overId, zone);

    /** The press of this pointer, if it is still on; a press whose row left the page ends here (no drop). */
    const pressOf = (pointerId: number): Press | null => {
      const current = press.current;
      if (!current || current.pointerId !== pointerId) {
        return null;
      }
      if (!current.row.isConnected) {
        clickAfterDrag.current = dragging.current;
        reset();
        return null;
      }
      return current;
    };

    const handlers: TreeDragControl & { escape: () => void; abandon: (pointerId: number) => void } = {
      press: (event, page) => {
        const target = event.target instanceof Element ? event.target : null;
        clickAfterDrag.current = false;
        // Whatever an earlier press left (its row went away before its release came) is over: a click stays a click.
        reset();
        if (
          event.pointerType !== 'mouse' ||
          event.button !== 0 ||
          target?.closest(INTERACTIVE) ||
          !latest.current.canStart()
        ) {
          return;
        }
        try {
          event.currentTarget.setPointerCapture(event.pointerId);
        } catch {
          // Without capture (an environment that does not support it) the drag follows the row's own events.
        }
        press.current = {
          page,
          pointerId: event.pointerId,
          startX: event.clientX,
          startY: event.clientY,
          row: event.currentTarget,
        };
      },
      follow: (event) => {
        const current = pressOf(event.pointerId);
        if (!current) {
          return;
        }
        if (!dragging.current) {
          if (Math.hypot(event.clientX - current.startX, event.clientY - current.startY) < DRAG_THRESHOLD) {
            return;
          }
          dragging.current = true;
        }
        if (ghost.current) {
          ghost.current.style.transform = `translate(${event.clientX + 12}px, ${event.clientY + 12}px)`;
        }
        const over = overAt(event.clientX, event.clientY);
        const target = targetOf(current.page, over);
        setDrag((state) =>
          state?.page.id === current.page.id &&
          state.overId === over.overId &&
          state.zone === over.zone &&
          (state.target === null) === (target === null)
            ? state
            : {
                page: current.page,
                subtree: state?.subtree ?? new Set(subtreeIds(latest.current.pages(), current.page.id)),
                ...over,
                target,
                startX: state?.startX ?? event.clientX,
                startY: state?.startY ?? event.clientY,
              },
        );
      },
      release: (event) => {
        const current = pressOf(event.pointerId);
        if (!current) {
          return;
        }
        const wasDragging = dragging.current;
        reset();
        if (!wasDragging) {
          return;
        }
        clickAfterDrag.current = true;
        const target = targetOf(current.page, overAt(event.clientX, event.clientY));
        if (target) {
          latest.current.onDrop(current.page, target);
        }
      },
      cancel: reset,
      lose: () => {
        if (press.current) {
          reset();
        }
      },
      takeClick: () => {
        const wasDrag = clickAfterDrag.current;
        clickAfterDrag.current = false;
        return wasDrag;
      },
      // The mouse button is still down: the click its release makes must not open the row either.
      escape: () => {
        clickAfterDrag.current = dragging.current;
        reset();
      },
      // A release no row took (over no row, or after the pressed row left the page): the drag ends without a drop.
      abandon: (pointerId: number) => {
        if (press.current?.pointerId === pointerId) {
          clickAfterDrag.current = dragging.current;
          reset();
        }
      },
    };
    return handlers;
  }, []);

  // Esc drops nothing: a cancelled drag sends no request. A capture lost with the row (the browser reports it to the
  // document when the captured row leaves the page) and a release no row handled end the drag the same way. The rows'
  // own handlers run first (React listens at its root), so these only catch what they missed.
  const active = drag !== null;
  useEffect(() => {
    if (!active) {
      return undefined;
    }
    const onKeyDown = (event: KeyboardEvent) => {
      if (event.key === 'Escape') {
        event.preventDefault();
        control.escape();
      }
    };
    const onLost = () => control.lose();
    const onRelease = (event: PointerEvent) => control.abandon(event.pointerId);
    window.addEventListener('keydown', onKeyDown);
    document.addEventListener('lostpointercapture', onLost);
    window.addEventListener('pointerup', onRelease);
    window.addEventListener('pointercancel', onRelease);
    return () => {
      window.removeEventListener('keydown', onKeyDown);
      document.removeEventListener('lostpointercapture', onLost);
      window.removeEventListener('pointerup', onRelease);
      window.removeEventListener('pointercancel', onRelease);
    };
  }, [active, control]);

  return { drag, control: control as TreeDragControl, ghost };
}
