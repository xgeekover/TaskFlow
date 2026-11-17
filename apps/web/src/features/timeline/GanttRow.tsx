import { VisuallyHidden } from '@mantine/core';
import {
  type ComponentType,
  type KeyboardEvent,
  memo,
  type PointerEvent,
  useMemo,
  useRef,
  useState,
} from 'react';
import { useTranslation } from 'react-i18next';
import { Link } from 'react-router';

import { AlertIcon, CancelledIcon, DoneIcon, InProgressIcon, NotStartedIcon } from '@/components/icons';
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
  /** Arrow keys, Page Up/Down, Home/End: returns `true` when the key moved the focus. */
  onNavigate: (index: number, key: string) => boolean;
  onOpen: (task: TaskSummary) => void;
  /** A drag ended on new dates; `done` runs once the change is answered (the preview is dropped then). */
  onCommit: (row: GanttRowData, start: number, due: number, done: () => void) => void;
}

interface Drag {
  pointerId: number;
  mode: DragMode;
  originX: number;
  moved: boolean;
  start: number;
  due: number;
}

/** "Title, 2026. 11. 3. ~ 2026. 11. 7. (5일), 상태: 진행 중" — computed once per row, not per scroll frame. */
function useBarLabel(row: GanttRowData): string {
  const { t } = useTranslation('timeline');
  const format = useDayFormat();
  const statusName = useStatusName();
  const status = statusName(row.task.status);
  const { kind, start, due, task } = row;
  return useMemo(() => {
    const title = task.title;
    if (kind === 'startOnly') {
      return t('bar.startOnly', { title, date: format(start), status });
    }
    if (kind === 'dueOnly') {
      return t('bar.dueOnly', { title, date: format(due), status });
    }
    return t('bar.range', { title, start: format(start), due: format(due), count: due - start + 1, status });
  }, [kind, start, due, task.title, status, t, format]);
}

/**
 * One task of the gantt: its title and status in the sticky left column, its bar on the time axis. The bar is the
 * row's focusable element — a button that opens the schedule dialog for those who may change it, a link to the task
 * for viewers. Dragging uses Pointer Events with pointer capture (D-067); the bar shows a preview while dragging and
 * the chart sends the change when the pointer is released. Memoised: scrolling re-renders only the rows that appear.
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
  onOpen,
  onCommit,
}: GanttRowProps) {
  const { t } = useTranslation('timeline');
  const format = useDayFormat();
  const statusName = useStatusName();
  const label = useBarLabel(row);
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
  const [preview, setPreview] = useState<{ start: number; due: number; dragging: boolean } | null>(null);
  const { task } = row;
  const start = preview?.start ?? row.start;
  const due = preview?.due ?? row.due;
  const box = barBox(start, due, rangeStart, rangeDays, dayWidth);
  const category = task.status.category;
  const CategoryIcon = CATEGORY_ICONS[category];
  const warningId = warnings ? warningElementId(task.id) : undefined;
  const canDrag = editable && !pending;

  const cancelDrag = () => {
    drag.current = null;
    setPreview(null);
  };

  const onPointerDown = (event: PointerEvent<HTMLElement>) => {
    // A new press: a tap whose click never came (a long press, say) opens nothing later.
    tapArmed.current = false;
    if (event.button !== 0 || !editable) {
      return;
    }
    pressed.current = true;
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
    if (onNavigate(index, event.key)) {
      event.preventDefault();
      return;
    }
    if (editable && (event.key === 'Enter' || event.key === ' ')) {
      event.preventDefault();
      onOpen(task);
    }
  };

  const barClass = [
    'tf-gantt-bar',
    `tf-gantt-bar--${category}`,
    editable ? 'tf-gantt-bar--editable' : '',
    preview?.dragging ? 'tf-gantt-bar--dragging' : '',
  ]
    .filter(Boolean)
    .join(' ');
  const barContent = (
    <>
      {editable && row.kind === 'range' ? (
        <span className="tf-gantt-handle tf-gantt-handle--start" data-handle="start" aria-hidden="true" />
      ) : null}
      <CategoryIcon size={12} />
      <span className="tf-gantt-bar-text" aria-hidden="true">
        {task.title}
      </span>
      {editable && row.kind === 'range' ? (
        <span className="tf-gantt-handle tf-gantt-handle--end" data-handle="end" aria-hidden="true" />
      ) : null}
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
    onFocus: () => onFocusRow(task.id),
  };

  return (
    <div
      role="row"
      aria-rowindex={index + 2}
      className={active ? 'tf-gantt-row tf-gantt-row--active' : 'tf-gantt-row'}
      style={{ top: index * ROW_HEIGHT }}
    >
      <div role="rowheader" className="tf-gantt-title">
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
        {editable ? (
          <div
            role="button"
            tabIndex={active ? 0 : -1}
            aria-haspopup="dialog"
            aria-busy={pending || undefined}
            {...shared}
            onKeyDown={onKeyDown}
            onPointerDown={onPointerDown}
            onPointerMove={onPointerMove}
            onPointerUp={onPointerUp}
            onPointerCancel={() => {
              // The browser took the touch over (to scroll the chart): no tap.
              tap.current = null;
              tapArmed.current = false;
              cancelDrag();
            }}
            onLostPointerCapture={() => {
              if (drag.current) {
                cancelDrag();
              }
            }}
            onClick={() => {
              const fromPress = pressed.current;
              pressed.current = false;
              if (tapArmed.current || !fromPress) {
                tapArmed.current = false;
                onOpen(task);
              }
            }}
            onDoubleClick={() => onOpen(task)}
          >
            {barContent}
          </div>
        ) : (
          <Link to={taskPath(task.id)} tabIndex={active ? 0 : -1} {...shared} onKeyDown={onKeyDown}>
            {barContent}
          </Link>
        )}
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
