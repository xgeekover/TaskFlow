import { type PointerEvent as ReactPointerEvent, type RefObject, useEffect, useMemo, useRef, useState } from 'react';

import { dropTarget, type DropZone, type MoveNode, moveIndex, type MoveTarget, subtreeIds } from './tree-moves';

/** Pixels the pointer travels before a press on a row becomes a drag, so a click stays a click (the board's — D-068). */
export const DRAG_THRESHOLD = 5;
/** From this close to the top or bottom of the tree's scroll box (px) the box scrolls by itself while dragging … */
export const EDGE = 40;
/** … at most this many pixels per frame, at the very edge. */
export const MAX_SPEED = 20;
/**
 * A press on these never starts a drag (D-068): the row's link, its expand and menu buttons keep their clicks and
 * keys — the keyboard and screen reader way is Alt+Shift+arrows and the row menu (D-132).
 */
const INTERACTIVE = 'a, button, input, select, textarea, [role="menuitem"]';
/** The tree's rows carry their task ID here; the drop target is the row under the pointer. */
export const DROP_ROW_ATTRIBUTE = 'data-drop-task-id';
/** On the row of a summary whose children are shown right below it (expanded). */
export const DROP_OPEN_ATTRIBUTE = 'data-drop-open';
/**
 * The top and bottom quarter of a row put the task before or after it; the middle puts it inside, as the last child.
 * Below an expanded summary come its children, not its next sibling: there the bottom quarter puts the task above
 * them, as the first child.
 */
export const EDGE_ZONE = 0.25;

/** The zone of a point `offset` (0 at the row's top, 1 at its bottom) in a row; `open` — an expanded summary's row. */
export function zoneAt(offset: number, open: boolean): DropZone {
  if (offset < EDGE_ZONE) {
    return 'before';
  }
  if (offset > 1 - EDGE_ZONE) {
    return open ? 'first' : 'after';
  }
  return 'inside';
}

/**
 * Pixels per frame to scroll the box by for a pointer at `y` (the board's rule, vertically — D-067): towards the nearer
 * edge, faster the closer it is (and past it); 0 in between.
 */
export function edgeSpeed(y: number, top: number, bottom: number): number {
  if (y < top + EDGE) {
    return -Math.min(MAX_SPEED, Math.ceil(((top + EDGE - y) / EDGE) * MAX_SPEED));
  }
  if (y > bottom - EDGE) {
    return Math.min(MAX_SPEED, Math.ceil(((y - (bottom - EDGE)) / EDGE) * MAX_SPEED));
  }
  return 0;
}

/** A drag in progress: the task, the row under the pointer with the zone, and where the task would go (null — refused). */
export interface TreeDragState<T extends MoveNode> {
  node: T;
  /** The task and its descendants: they are never drop targets (and are drawn faded). */
  subtree: ReadonlySet<string>;
  overId: string | null;
  zone: DropZone | null;
  target: MoveTarget | null;
  /** The pointer when the drag started — the ghost's first place; it then follows the pointer on its own. */
  startX: number;
  startY: number;
}

/** What a row needs to be dragged; one object for the whole tree. */
export interface TreeDragControl<T extends MoveNode> {
  press: (event: ReactPointerEvent<HTMLElement>, node: T) => void;
  follow: (event: ReactPointerEvent<HTMLElement>) => void;
  release: (event: ReactPointerEvent<HTMLElement>) => void;
  /** `pointercancel`: the browser took the pointer (a scroll gesture, a system dialog). */
  cancel: () => void;
  /** `lostpointercapture` before the release (the window lost focus, the row left the page). */
  lose: () => void;
}

interface Press<T> {
  node: T;
  pointerId: number;
  startX: number;
  startY: number;
  /** The row pressed. Once it has left the page, its pointer capture went too: the drag is over. */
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
      return { overId, zone: zoneAt(offset, row.hasAttribute(DROP_OPEN_ATTRIBUTE)) };
    }
  }
  return { overId: null, zone: null };
}

interface TreeDragOptions<T extends MoveNode> {
  /** The tree's nodes now: read when the pointer moves and when the task is dropped (the tree may have been reloaded). */
  nodes: () => readonly T[];
  /**
   * The tree was asked with filters: a drop into a sibling group the response does not show in full is refused
   * (`dropTarget` — the top level of a filtered tree among them).
   */
  filtered?: boolean;
  /**
   * The tree was cut at its 2,000 nodes: a drop into a group the cut left out siblings of is refused too, and so is a
   * task from below dropped into its top level (`entersCutTopLevel` — WBS-14 review R3).
   */
  truncated?: boolean;
  /** No drag starts while this is false (a move on its way). */
  canStart: () => boolean;
  /** The same move the keys and the row menu make — the drag is only another way to ask for it. */
  onDrop: (node: T, target: MoveTarget) => void;
  /** The tree's scroll box: it scrolls by itself while the pointer is near its top or bottom edge. */
  scroller: RefObject<HTMLElement | null>;
}

/**
 * Dragging tasks in the list tree with pointer events (D-132 — no library, the board's way: D-067, D-068): a mouse press
 * on a row outside its link and buttons, a move of 5 px to start, the pointer captured by the row so the drag follows it
 * anywhere, the row under the pointer as the target — before, after or inside it by where the pointer is in the row
 * (above the first child at the bottom of an expanded summary) — with the task itself, its descendants, places past
 * level 5 and sibling groups a filtered tree does not show in full refused, the box scrolling by itself near its top and bottom edges, and Esc (or a lost capture) to cancel
 * without a request. Touch and pen keep scrolling; they, like the keyboard and screen readers, use the row menu and
 * Alt+Shift+arrows. Nothing is left listening or animating once the drag ends or the tree goes.
 *
 * The states: idle → pressed (a press, below the threshold) → dragging (past it) → idle, by a release (a drop when the
 * place is allowed), Esc, `pointercancel`, a lost capture or the pressed row leaving the page (no drop). Attach `ghost`
 * to the image that follows the pointer (rendered while `drag` is set, `position: fixed`, `pointer-events: none`,
 * hidden from assistive technology).
 */
export function useTreeDrag<T extends MoveNode>({
  nodes,
  filtered = false,
  truncated = false,
  canStart,
  onDrop,
  scroller,
}: TreeDragOptions<T>) {
  const [drag, setDrag] = useState<TreeDragState<T> | null>(null);
  const ghost = useRef<HTMLDivElement>(null);
  const press = useRef<Press<T> | null>(null);
  const dragging = useRef(false);
  const pointer = useRef({ x: 0, y: 0 });
  const frame = useRef<number | null>(null);
  const latest = useRef({ nodes, filtered, truncated, canStart, onDrop });
  useEffect(() => {
    latest.current = { nodes, filtered, truncated, canStart, onDrop };
  });

  const control = useMemo(() => {
    const stopScrolling = () => {
      if (frame.current !== null) {
        cancelAnimationFrame(frame.current);
        frame.current = null;
      }
    };

    const reset = () => {
      press.current = null;
      dragging.current = false;
      stopScrolling();
      setDrag(null);
    };

    const targetOf = (node: T, { overId, zone }: Over): MoveTarget | null => {
      if (overId === null || zone === null) {
        return null;
      }
      const index = moveIndex(latest.current.nodes(), {
        filtered: latest.current.filtered,
        truncated: latest.current.truncated,
      });
      return dropTarget(index, node.id, overId, zone);
    };

    /** Shows what is under the pointer now (the rows move under it while the box scrolls). */
    const point = (current: Press<T>, x: number, y: number) => {
      const over = overAt(x, y);
      const target = targetOf(current.node, over);
      setDrag((state) =>
        state?.node.id === current.node.id &&
        state.overId === over.overId &&
        state.zone === over.zone &&
        (state.target === null) === (target === null)
          ? state
          : {
              node: current.node,
              subtree: state?.subtree ?? subtreeIds(moveIndex(latest.current.nodes()), current.node.id),
              ...over,
              target,
              startX: state?.startX ?? x,
              startY: state?.startY ?? y,
            },
      );
    };

    /** One animation frame loop while dragging: scroll near an edge, and follow the row under the pointer. */
    const startScrolling = () => {
      const step = () => {
        const box = scroller.current;
        const current = press.current;
        if (box && current) {
          const { x, y } = pointer.current;
          const bounds = box.getBoundingClientRect();
          const speed = edgeSpeed(y, bounds.top, bounds.bottom);
          if (speed !== 0) {
            const before = box.scrollTop;
            box.scrollTop = before + speed;
            if (box.scrollTop !== before) {
              point(current, x, y);
            }
          }
        }
        frame.current = requestAnimationFrame(step);
      };
      frame.current = requestAnimationFrame(step);
    };

    /** The press of this pointer, if it is still on; a press whose row left the page ends here (no drop). */
    const pressOf = (pointerId: number): Press<T> | null => {
      const current = press.current;
      if (!current || current.pointerId !== pointerId) {
        return null;
      }
      if (!current.row.isConnected) {
        reset();
        return null;
      }
      return current;
    };

    const handlers: TreeDragControl<T> & {
      reset: () => void;
      stopScrolling: () => void;
      abandon: (pointerId: number) => void;
    } = {
      press: (event, node) => {
        const target = event.target instanceof Element ? event.target : null;
        // Whatever an earlier press left (its row went away before its release came) is over.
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
          node,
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
        pointer.current = { x: event.clientX, y: event.clientY };
        if (!dragging.current) {
          if (Math.hypot(event.clientX - current.startX, event.clientY - current.startY) < DRAG_THRESHOLD) {
            return;
          }
          dragging.current = true;
          startScrolling();
        }
        if (ghost.current) {
          ghost.current.style.transform = `translate(${event.clientX + 12}px, ${event.clientY + 12}px)`;
        }
        point(current, event.clientX, event.clientY);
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
        const target = targetOf(current.node, overAt(event.clientX, event.clientY));
        if (target) {
          latest.current.onDrop(current.node, target);
        }
      },
      cancel: reset,
      lose: () => {
        if (press.current) {
          reset();
        }
      },
      reset,
      stopScrolling,
      // A release no row took (over no row, or after the pressed row left the page): the drag ends without a drop.
      abandon: (pointerId: number) => {
        if (press.current?.pointerId === pointerId) {
          reset();
        }
      },
    };
    return handlers;
  }, [scroller]);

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
        event.stopPropagation();
        control.reset();
      }
    };
    const onLost = () => control.lose();
    const onRelease = (event: PointerEvent) => control.abandon(event.pointerId);
    // Capture phase: Esc ends the drag before anything else on the page (a dialog, the row's keys) takes it.
    window.addEventListener('keydown', onKeyDown, true);
    document.addEventListener('lostpointercapture', onLost);
    window.addEventListener('pointerup', onRelease);
    window.addEventListener('pointercancel', onRelease);
    return () => {
      window.removeEventListener('keydown', onKeyDown, true);
      document.removeEventListener('lostpointercapture', onLost);
      window.removeEventListener('pointerup', onRelease);
      window.removeEventListener('pointercancel', onRelease);
    };
  }, [active, control]);

  // Leaving the tree mid-drag leaves no animation frame behind.
  useEffect(() => control.stopScrolling, [control]);

  return { drag, control: control as TreeDragControl<T>, ghost };
}
