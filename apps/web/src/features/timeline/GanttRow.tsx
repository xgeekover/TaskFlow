import { VisuallyHidden } from '@mantine/core';
import {
  type ComponentType,
  type KeyboardEvent,
  memo,
  type PointerEvent,
  type ReactNode,
  useEffect,
  useMemo,
  useRef,
  useState,
} from 'react';
import { useTranslation } from 'react-i18next';
import { Link } from 'react-router';

import { AlertIcon, CancelledIcon, ChevronDownIcon, DoneIcon, InProgressIcon, NotStartedIcon } from '@/components/icons';
import type { StatusCategory, TaskSummary } from '@/features/tasks/api';
import { taskPath } from '@/features/tasks/paths';
import { useStatusName } from '@/features/tasks/status';

import { fromDay, toDay } from './day';
import { useDayFormat } from './day-format';
import { warningElementId } from './ids';
import {
  barBox,
  DRAG_THRESHOLD_PX,
  type DragMode,
  dragSchedule,
  type GanttRow as GanttRowData,
  ROW_HEIGHT,
  type ScheduleWarning,
  summaryFillWidth,
} from './layout';

const CATEGORY_ICONS: Record<StatusCategory, ComponentType<{ size?: number }>> = {
  NOT_STARTED: NotStartedIcon,
  IN_PROGRESS: InProgressIcon,
  DONE: DoneIcon,
  CANCELLED: CancelledIcon,
};

export interface GanttRowProps {
  row: GanttRowData;
  index: number;
  rangeStart: number;
  rangeDays: number;
  dayWidth: number;
  /** The row whose bar is the chart's one tab stop (roving tabindex). */
  active: boolean;
  /** MEMBER or above in a project that is not archived: the bar can be dragged and opens the schedule dialog. */
  editable: boolean;
  /** A schedule change of this task is on its way: no new drag until it is answered (its `version` is not known yet). */
  pending: boolean;
  warnings: readonly ScheduleWarning[] | undefined;
  onFocusRow: (taskId: string) => void;
  /**
   * Arrow keys (→/← expand, collapse or move as in the list's tree grid — D-132), Page Up/Down, Home/End: returns
   * `true` when the chart handled the key.
   */
  onNavigate: (index: number, key: NavigationKey) => boolean;
  /** A summary row's collapse button (the keys do the same through `onNavigate`). */
  onToggle: (taskId: string, expand: boolean) => void;
  /** Opens the schedule dialog — or, for a summary, the read-only summary dialog. */
  onOpen: (task: TaskSummary) => void;
  /** A drag ended on new dates; `done` runs once the change is answered (the preview is dropped then). */
  onCommit: (row: GanttRowData, start: number, due: number, done: () => void) => void;
}

/** The key and its modifiers (a modified arrow is not a tree key — the list grid's rule). */
export type NavigationKey = Pick<KeyboardEvent, 'key' | 'altKey' | 'ctrlKey' | 'metaKey' | 'shiftKey'>;

/** Pixels each tree level indents the title (level 1 is not indented). */
const INDENT = 12;

/**
 * How long a press the browser cancelled (a touch it turned into a scroll) still counts as a press. A click right after
 * the cancel is a stray one and opens nothing (DEF-20261113-04); no click of the press's own follows a `pointercancel`,
 * so a click later than this has no press before it — an assistive technology's — and opens the dialog (WBS-13 R1).
 */
export const CANCEL_GRACE_MS = 500;

interface Drag {
  pointerId: number;
  mode: DragMode;
  originX: number;
  moved: boolean;
  start: number;
  due: number;
}

/**
 * A summary bar's text, "요약 · 진척 1/2" (D-132, NFR-235 — "요약" and the progress in words, not by shape or colour
 * alone). Its accessible name says it word for word (WCAG 2.5.3 label in name: a speech user says what the bar shows).
 * Nothing to count — every leaf cancelled (`{0, 0}`) or no progress at all — is "요약 · 진척 —" (D-129 "—"), never a
 * "0/0" or words that read as "nothing done yet".
 */
function useSummaryText(progress: TaskSummary['progress']): string {
  const { t } = useTranslation('timeline');
  return useMemo(
    () =>
      t('summary.barText', {
        progress: progress && progress.total > 0 ? t('summary.progress', progress) : t('summary.progressNone'),
      }),
    [progress, t],
  );
}

/**
 * "Title, 2026. 11. 3. ~ 2026. 11. 7. (5일), 상태: 진행 중" — computed once per row, not per scroll frame. A summary
 * says so with the bar's own text ("요약 · 진척 1/2") and whether its children are shown (NFR-235 — not by the bar's
 * shape alone).
 */
function useBarLabel(row: GanttRowData, summaryText: string): string {
  const { t } = useTranslation('timeline');
  const format = useDayFormat();
  const statusName = useStatusName();
  const status = statusName(row.task.status);
  const { kind, start, due, task, summary, expanded } = row;
  return useMemo(() => {
    const title = task.title;
    if (summary) {
      const period =
        kind === 'startOnly'
          ? t('range.startOnly', { date: format(start) })
          : kind === 'dueOnly'
            ? t('range.dueOnly', { date: format(due) })
            : t('range.both', { start: format(start), due: format(due) });
      const values = { title, summary: summaryText, period, status };
      return expanded === undefined
        ? t('bar.summary', values)
        : t('bar.summaryWithChildren', { ...values, state: t(expanded ? 'summary.expanded' : 'summary.collapsed') });
    }
    if (kind === 'startOnly') {
      return t('bar.startOnly', { title, date: format(start), status });
    }
    if (kind === 'dueOnly') {
      return t('bar.dueOnly', { title, date: format(due), status });
    }
    return t('bar.range', { title, start: format(start), due: format(due), count: due - start + 1, status });
  }, [kind, start, due, task.title, summary, summaryText, expanded, status, t, format]);
}

/**
 * One task of the gantt: its WBS code, title (indented by its level, with a collapse button on a parent — D-132) and
 * status in the sticky left column, its bar on the time axis. The bar is the row's focusable element — a button that
 * opens the schedule dialog for those who may change it, a link to the task for viewers. A summary's bar (D-129) is a
 * bracket with its progress, never dragged, and a button that opens a read-only dialog for everyone. Dragging uses
 * Pointer Events with pointer capture (D-067); the bar shows a preview while dragging and the chart sends the change
 * when the pointer is released. Memoised: scrolling re-renders only the rows that appear.
 */
export const GanttRow = memo(function GanttRow({
  row,
  index,
  rangeStart,
  rangeDays,
  dayWidth,
  active,
  editable,
  pending,
  warnings,
  onFocusRow,
  onNavigate,
  onToggle,
  onOpen,
  onCommit,
}: GanttRowProps) {
  const { t } = useTranslation('timeline');
  const format = useDayFormat();
  const statusName = useStatusName();
  const summaryText = useSummaryText(row.task.progress);
  const label = useBarLabel(row, summaryText);
  const drag = useRef<Drag | null>(null);
  const tap = useRef<number | null>(null);
  /** A tap ended on the bar: its click, which the browser sends after the pointer events, opens the dialog. */
  const tapArmed = useRef(false);
  /**
   * A primary press came since the last click, so the next click is that press's own: it opens the dialog only when a
   * tap armed it (a single mouse click opens nothing; the mouse opens by double click). A click without such a press —
   * the one an assistive technology sends, with no pointer events before it — opens the dialog, as Enter does.
   */
  const pressed = useRef(false);
  /** Stops watching for the release (or the cancel) of the last press (`watchRelease`). */
  const stopWatch = useRef<(() => void) | null>(null);
  /** Ends a cancelled press's grace ({@link CANCEL_GRACE_MS}): `pressed` is cleared when it fires. */
  const cancelGrace = useRef<number | null>(null);
  const clearGrace = () => {
    if (cancelGrace.current !== null) {
      window.clearTimeout(cancelGrace.current);
      cancelGrace.current = null;
    }
  };
  useEffect(
    () => () => {
      stopWatch.current?.();
      if (cancelGrace.current !== null) {
        window.clearTimeout(cancelGrace.current);
      }
    },
    [],
  );
  const [preview, setPreview] = useState<{ start: number; due: number; dragging: boolean } | null>(null);
  const { task } = row;
  const start = preview?.start ?? row.start;
  const due = preview?.due ?? row.due;
  const box = barBox(start, due, rangeStart, rangeDays, dayWidth);
  const category = task.status.category;
  const CategoryIcon = CATEGORY_ICONS[category];
  const warningId = warnings ? warningElementId(task.id) : undefined;
  // A summary's dates are derived from its children (D-129): nothing drags it (422 `SCHEDULE_DERIVED` otherwise).
  const canDrag = editable && !pending && !row.summary;

  const cancelDrag = () => {
    drag.current = null;
    setPreview(null);
  };

  /**
   * A press released off the bar is over without a click on the bar — a summary bar (and a mouse press that started no
   * drag) has no pointer capture, so the browser clicks their common ancestor instead. The next click on the bar is then
   * not that press's own: an assistive technology's click, with no press before it, opens the dialog (WBS-11 N1). So
   * is a press the browser cancelled (a touch it turned into a scroll), once its grace is over: a stray click right
   * after the cancel still opens nothing ({@link CANCEL_GRACE_MS} — WBS-13 R1). The next press ends the grace. Only
   * the press's own pointer counts: another finger's (or the pen's) release or cancel elsewhere leaves it be (WBS-14 R2).
   */
  const watchRelease = (bar: HTMLElement, pointerId: number) => {
    stopWatch.current?.();
    clearGrace();
    const onRelease = (event: globalThis.PointerEvent) => {
      if (event.pointerId !== pointerId) {
        return;
      }
      stop();
      if (!(event.target instanceof Node && bar.contains(event.target))) {
        pressed.current = false;
      }
    };
    const onCancel = (event: globalThis.PointerEvent) => {
      if (event.pointerId !== pointerId) {
        return;
      }
      stop();
      cancelGrace.current = window.setTimeout(() => {
        cancelGrace.current = null;
        pressed.current = false;
      }, CANCEL_GRACE_MS);
    };
    const stop = () => {
      document.removeEventListener('pointerup', onRelease, true);
      document.removeEventListener('pointercancel', onCancel, true);
      clearGrace();
      stopWatch.current = null;
    };
    document.addEventListener('pointerup', onRelease, true);
    document.addEventListener('pointercancel', onCancel, true);
    stopWatch.current = stop;
  };

  const onPointerDown = (event: PointerEvent<HTMLElement>) => {
    // A new press: a tap whose click never came (a long press, say) opens nothing later.
    tapArmed.current = false;
    // A summary's read-only dialog opens for viewers too, the same way (a summary never gets to the drag below).
    if (event.button !== 0 || !(editable || row.summary)) {
      return;
    }
    pressed.current = true;
    watchRelease(event.currentTarget, event.pointerId);
    if (event.pointerType !== 'mouse') {
      // Touch and pen scroll the chart; a tap opens the date dialog instead (NFR-103 — dates by dialog on mobile).
      tap.current = event.pointerId;
      return;
    }
    if (!canDrag) {
      return;
    }
    const handle = event.target instanceof Element ? event.target.closest('[data-handle]') : null;
    const mode: DragMode =
      row.kind === 'range' && handle?.getAttribute('data-handle') === 'start'
        ? 'start'
        : row.kind === 'range' && handle?.getAttribute('data-handle') === 'end'
          ? 'end'
          : 'move';
    // jsdom has no pointer capture; every browser does.
    event.currentTarget.setPointerCapture?.(event.pointerId);
    drag.current = { pointerId: event.pointerId, mode, originX: event.clientX, moved: false, start: row.start, due: row.due };
  };

  const onPointerMove = (event: PointerEvent<HTMLElement>) => {
    const current = drag.current;
    if (!current || current.pointerId !== event.pointerId) {
      return;
    }
    const dx = event.clientX - current.originX;
    if (!current.moved && Math.abs(dx) < DRAG_THRESHOLD_PX) {
      return;
    }
    current.moved = true;
    const next = dragSchedule(row, current.mode, Math.round(dx / dayWidth));
    if (next.start !== current.start || next.due !== current.due || preview === null) {
      current.start = next.start;
      current.due = next.due;
      setPreview({ ...next, dragging: true });
    }
  };

  const onPointerUp = (event: PointerEvent<HTMLElement>) => {
    if (tap.current === event.pointerId) {
      // Not opened here: the tap's compatibility mouse events and click follow the pointerup and would land on the
      // dialog's overlay just rendered, which closes it (DEF-20261113-04). The click opens it instead (`onClick`).
      tap.current = null;
      tapArmed.current = true;
      return;
    }
    const current = drag.current;
    if (!current || current.pointerId !== event.pointerId) {
      return;
    }
    drag.current = null;
    if (!current.moved || (current.start === row.start && current.due === row.due)) {
      setPreview(null);
      return;
    }
    // The preview stays until the server answers; by then the chart's data shows the bar saved or put back.
    setPreview({ start: current.start, due: current.due, dragging: false });
    onCommit(row, current.start, current.due, () => setPreview(null));
  };

  const onKeyDown = (event: KeyboardEvent<HTMLElement>) => {
    if (event.key === 'Escape' && drag.current) {
      event.preventDefault();
      cancelDrag();
      return;
    }
    if (onNavigate(index, event)) {
      event.preventDefault();
      return;
    }
    // A summary's read-only dialog is for everyone; the schedule dialog only for those who may change it.
    if ((editable || row.summary) && (event.key === 'Enter' || event.key === ' ')) {
      event.preventDefault();
      onOpen(task);
    }
  };

  const barClass = [
    'tf-gantt-bar',
    row.summary ? 'tf-gantt-bar--summary' : `tf-gantt-bar--${category}`,
    editable && !row.summary ? 'tf-gantt-bar--editable' : '',
    preview?.dragging ? 'tf-gantt-bar--dragging' : '',
  ]
    .filter(Boolean)
    .join(' ');
  const handles = editable && !row.summary && row.kind === 'range';
  const barContent = row.summary ? (
    <>
      {/* The progress as a strip along the bottom; the text says it too (NFR-235 — not by colour or length alone). */}
      <span
        className="tf-gantt-summary-fill"
        style={{ width: summaryFillWidth(task.progress, box.width) }}
        aria-hidden="true"
      />
      <span className="tf-gantt-bar-text" aria-hidden="true">
        {summaryText}
      </span>
    </>
  ) : (
    <>
      {handles ? <span className="tf-gantt-handle tf-gantt-handle--start" data-handle="start" aria-hidden="true" /> : null}
      <CategoryIcon size={12} />
      <span className="tf-gantt-bar-text" aria-hidden="true">
        {task.title}
      </span>
      {handles ? <span className="tf-gantt-handle tf-gantt-handle--end" data-handle="end" aria-hidden="true" /> : null}
    </>
  );
  const shared = {
    className: barClass,
    style: { left: box.left, width: box.width },
    'aria-label': label,
    'aria-describedby': warningId,
    'data-task-id': task.id,
    'data-start': fromDay(start),
    'data-due': fromDay(due),
    'data-summary': row.summary || undefined,
    onFocus: () => onFocusRow(task.id),
  };

  /**
   * How a bar that opens a dialog is opened (DEF-20261113-04): the mouse by double click, a tap or a click without a
   * press before it (an assistive technology's) by that click — never a mouse press's own click, whose double click's
   * second press would land on the dialog's overlay just rendered and close it again.
   */
  const opening = {
    onPointerDown,
    onPointerUp,
    onPointerCancel: () => {
      // The browser took the touch over (to scroll the chart): no tap.
      tap.current = null;
      tapArmed.current = false;
      cancelDrag();
    },
    onClick: () => {
      const fromPress = pressed.current;
      pressed.current = false;
      if (tapArmed.current || !fromPress) {
        tapArmed.current = false;
        onOpen(task);
      }
    },
    onDoubleClick: () => onOpen(task),
  };

  let bar: ReactNode;
  if (row.summary) {
    // Opened as a leaf bar is (`opening`), but never dragged or resized: no move handler, no capture, no handles.
    bar = (
      <div role="button" tabIndex={active ? 0 : -1} aria-haspopup="dialog" {...shared} onKeyDown={onKeyDown} {...opening}>
        {barContent}
      </div>
    );
  } else if (editable) {
    bar = (
      <div
        role="button"
        tabIndex={active ? 0 : -1}
        aria-haspopup="dialog"
        aria-busy={pending || undefined}
        {...shared}
        onKeyDown={onKeyDown}
        {...opening}
        onPointerMove={onPointerMove}
        onLostPointerCapture={() => {
          if (drag.current) {
            cancelDrag();
          }
        }}
      >
        {barContent}
      </div>
    );
  } else {
    bar = (
      <Link to={taskPath(task.id)} tabIndex={active ? 0 : -1} {...shared} onKeyDown={onKeyDown}>
        {barContent}
      </Link>
    );
  }

  return (
    <div
      role="row"
      aria-rowindex={index + 2}
      className={active ? 'tf-gantt-row tf-gantt-row--active' : 'tf-gantt-row'}
      style={{ top: index * ROW_HEIGHT }}
    >
      <div role="rowheader" className="tf-gantt-title" style={{ paddingLeft: 8 + (row.level - 1) * INDENT }}>
        {row.hasChildren ? (
          <button
            type="button"
            className="tf-gantt-toggle"
            // Not a tab stop (one per chart — the bars): → and ← on the bar do the same.
            tabIndex={-1}
            aria-expanded={row.expanded}
            aria-label={t(row.expanded ? 'tree.collapse' : 'tree.expand', { title: task.title })}
            // The focus stays where it is; the chart moves it to this row's bar.
            onMouseDown={(event) => event.preventDefault()}
            onClick={() => onToggle(task.id, !row.expanded)}
          >
            <ChevronDownIcon size={14} style={{ transform: row.expanded ? undefined : 'rotate(-90deg)' }} />
          </button>
        ) : (
          <span className="tf-gantt-toggle-space" aria-hidden="true" />
        )}
        {/* The space keeps the code a word of its own in the row's accessible name ("1.2 Title"). */}
        {task.wbsCode ? <span className="tf-gantt-code">{task.wbsCode}</span> : null}{' '}
        {/* Not a tab stop: the chart has one (the bars); the keyboard reaches the task from the schedule dialog. */}
        <Link to={taskPath(task.id)} tabIndex={-1} className="tf-gantt-title-text">
          {task.title}
        </Link>
        <span className="tf-gantt-status">
          <CategoryIcon size={12} />
          {statusName(task.status)}
        </span>
      </div>
      <div role="gridcell" className="tf-gantt-cell">
        {bar}
        {warnings ? (
          <span id={warningId} className="tf-gantt-warning" style={{ left: box.left + box.width + 4 }}>
            <AlertIcon size={12} />
            {t('warning.badge')}
            <VisuallyHidden>
              {`: ${warnings
                .map((warning) =>
                  t('warning.detail', {
                    predecessor: warning.predecessor.title,
                    due: warning.predecessor.dueDate ? format(toDay(warning.predecessor.dueDate)) : '',
                  }),
                )
                .join(' ')}`}
            </VisuallyHidden>
          </span>
        ) : null}
      </div>
    </div>
  );
});
