import { type PointerEvent as ReactPointerEvent, useEffect, useMemo, useRef, useState } from 'react';

import type { StatusRef, TaskSummary } from '@/features/tasks/api';

import type { Board } from './board-cache';

/** Pixels the pointer travels before a press on a card becomes a drag, so a click stays a click. */
const DRAG_THRESHOLD = 5;
/** From this close to the board's left or right edge (px) the board scrolls by itself while dragging … */
const EDGE = 48;
/** … at most this many pixels per frame, at the very edge (30 active statuses do not fit on a screen — FR-145). */
const MAX_SPEED = 24;
/**
 * A press on these never starts a drag: the card's link and its "change status" button keep their clicks and keys
 * (the keyboard and screen reader way stays the menu — FR-064).
 */
const INTERACTIVE = 'a, button, input, select, textarea, [role="menuitem"], [role="menuitemradio"]';
/** The status columns carry their status ID here; the drop target is the column under the pointer. */
export const COLUMN_ATTRIBUTE = 'data-column-id';

/** A drag in progress: the card, the column under the pointer (by status ID) and where the drag started. */
export interface DragState {
  task: TaskSummary;
  overStatusId: string | null;
  /** The pointer when the drag started — the ghost's first place; it then follows the pointer on its own. */
  startX: number;
  startY: number;
}

/** What a card needs to be dragged; one object for the whole board, so cards can skip re-rendering. */
export interface DragControl {
  press: (event: ReactPointerEvent<HTMLElement>, task: TaskSummary) => void;
  follow: (event: ReactPointerEvent<HTMLElement>) => void;
  release: (event: ReactPointerEvent<HTMLElement>) => void;
  /** `pointercancel`: the browser took the pointer (a scroll gesture, a system dialog). */
  cancel: () => void;
  /** `lostpointercapture` before the release (the window lost focus, the card left the page). */
  lose: () => void;
}

interface Press {
  task: TaskSummary;
  pointerId: number;
  startX: number;
  startY: number;
}

/** The status column under a point (`document.elementsFromPoint` — the ghost card lets the pointer through). */
function columnAt(x: number, y: number): string | null {
  const elements = typeof document.elementsFromPoint === 'function' ? document.elementsFromPoint(x, y) : [];
  for (const element of elements) {
    const statusId = element.closest(`[${COLUMN_ATTRIBUTE}]`)?.getAttribute(COLUMN_ATTRIBUTE);
    if (statusId) {
      return statusId;
    }
  }
  return null;
}

/** Pixels per frame to scroll the area by for a pointer at `x`: towards the nearer edge, faster the closer it is. */
function edgeSpeed(x: number, bounds: DOMRect): number {
  if (x < bounds.left + EDGE) {
    return -Math.ceil(((bounds.left + EDGE - x) / EDGE) * MAX_SPEED);
  }
  if (x > bounds.right - EDGE) {
    return Math.ceil(((x - (bounds.right - EDGE)) / EDGE) * MAX_SPEED);
  }
  return 0;
}

interface BoardDragOptions {
  board: Board;
  /** A card with a move on its way is not picked up again until it is done. */
  isPending: (taskId: string) => boolean;
  /** The same status change the menu makes (`useBoardMoves().move`) — the drag is only another way to ask for it. */
  onDrop: (task: TaskSummary, to: StatusRef) => void;
}

/**
 * Dragging cards between columns with pointer events (D-067 — no library): a mouse press on a card outside its link and
 * button, a move of a few pixels to start, the pointer captured by the card so the drag follows it anywhere, the column
 * under the pointer as the target, the board scrolling by itself near its edges, and Esc (or a lost capture) to cancel
 * without a request. Touch and pen keep scrolling the page; they — like the keyboard and screen readers — use the
 * card's "change status" menu (FR-064). Nothing is left listening or animating once the drag ends or the board goes.
 *
 * Attach `scrollArea` to the scrolling container of the columns and `ghost` to the card image that follows the pointer
 * (rendered while `drag` is set, `position: fixed`, `pointer-events: none`, hidden from assistive technology).
 */
export function useBoardDrag({ board, isPending, onDrop }: BoardDragOptions) {
  const [drag, setDrag] = useState<DragState | null>(null);
  const scrollArea = useRef<HTMLDivElement>(null);
  const ghost = useRef<HTMLDivElement>(null);
  const press = useRef<Press | null>(null);
  const dragging = useRef(false);
  const pointer = useRef({ x: 0, y: 0 });
  const frame = useRef<number | null>(null);
  // Read when the card is dropped, not when it was picked up: the board may have been reloaded meanwhile.
  const latest = useRef({ board, isPending, onDrop });
  useEffect(() => {
    latest.current = { board, isPending, onDrop };
  });

  const control = useMemo(() => {
    const stopScrolling = () => {
      if (frame.current !== null) {
        cancelAnimationFrame(frame.current);
        frame.current = null;
      }
    };

    /** One animation frame loop while dragging: scroll near an edge, and follow the column under the pointer. */
    const startScrolling = () => {
      const step = () => {
        const area = scrollArea.current;
        if (area) {
          const { x, y } = pointer.current;
          const speed = edgeSpeed(x, area.getBoundingClientRect());
          if (speed !== 0) {
            area.scrollLeft += speed;
            const over = columnAt(x, y);
            setDrag((current) => (current && current.overStatusId !== over ? { ...current, overStatusId: over } : current));
          }
        }
        frame.current = requestAnimationFrame(step);
      };
      frame.current = requestAnimationFrame(step);
    };

    const reset = () => {
      press.current = null;
      dragging.current = false;
      stopScrolling();
      setDrag(null);
    };

    const handlers: DragControl & { reset: () => void; stopScrolling: () => void } = {
      press: (event, task) => {
        const target = event.target instanceof Element ? event.target : null;
        if (
          event.pointerType !== 'mouse' ||
          event.button !== 0 ||
          target?.closest(INTERACTIVE) ||
          latest.current.isPending(task.id)
        ) {
          return;
        }
        try {
          event.currentTarget.setPointerCapture(event.pointerId);
        } catch {
          // Without capture (an environment that does not support it) the drag follows the card's own events.
        }
        press.current = { task, pointerId: event.pointerId, startX: event.clientX, startY: event.clientY };
      },
      follow: (event) => {
        const current = press.current;
        if (!current || current.pointerId !== event.pointerId) {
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
        const over = columnAt(event.clientX, event.clientY);
        setDrag((state) =>
          state?.task.id === current.task.id && state.overStatusId === over
            ? state
            : {
                task: current.task,
                overStatusId: over,
                startX: state?.startX ?? event.clientX,
                startY: state?.startY ?? event.clientY,
              },
        );
      },
      release: (event) => {
        const current = press.current;
        if (!current || current.pointerId !== event.pointerId) {
          return;
        }
        const wasDragging = dragging.current;
        reset();
        if (!wasDragging) {
          return;
        }
        const statusId = columnAt(event.clientX, event.clientY);
        const column = latest.current.board.columns.find((candidate) => candidate.status.id === statusId);
        if (column && column.status.id !== current.task.statusId) {
          latest.current.onDrop(current.task, column.status);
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
    };
    return handlers;
  }, []);

  // Esc drops nothing: a cancelled drag sends no request.
  const active = drag !== null;
  useEffect(() => {
    if (!active) {
      return undefined;
    }
    const onKeyDown = (event: KeyboardEvent) => {
      if (event.key === 'Escape') {
        event.preventDefault();
        control.reset();
      }
    };
    window.addEventListener('keydown', onKeyDown);
    return () => window.removeEventListener('keydown', onKeyDown);
  }, [active, control]);

  // Leaving the board mid-drag leaves no animation frame behind.
  useEffect(() => control.stopScrolling, [control]);

  return { drag, control: control as DragControl, scrollArea, ghost };
}
