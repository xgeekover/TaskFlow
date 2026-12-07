import './gantt.css';

import { Alert, Anchor, Badge, Button, Flex, Group, SegmentedControl, Stack, Text, Title, VisuallyHidden } from '@mantine/core';
import { useIsMutating } from '@tanstack/react-query';
import {
  type CSSProperties,
  type UIEvent,
  useCallback,
  useId,
  useLayoutEffect,
  useMemo,
  useRef,
  useState,
} from 'react';
import { useTranslation } from 'react-i18next';
import { Link } from 'react-router';

import { isApiError } from '@/api/errors';
import { AlertIcon } from '@/components/icons';
import { useErrorText } from '@/components/use-error-text';
import { MilestoneIcon } from '@/features/milestones/MilestoneIcon';
import { projectViewPath } from '@/features/projects/paths';
import type { TaskSummary, TimelineParams } from '@/features/tasks/api';
import { expandedTo, treeKeyAction, visibleFallback } from '@/features/tasks/tree-model';
import { LIMITS } from '@/lib/limits';
import { notifyError, notifySuccess } from '@/lib/notify';

import { scheduleMutationKey, type Timeline, useChangeSchedule } from './api';
import { dayOfMonth, toDay } from './day';
import { useDayFormat } from './day-format';
import { GanttRow, type NavigationKey } from './GanttRow';
import { MilestoneLegend, UnscheduledList } from './GanttSidePanel';
import { unscheduledButtonId } from './ids';
import {
  arrowPaths,
  barBox,
  buildLayout,
  DAY_WIDTH,
  dayX,
  DEFAULT_VIEWPORT_HEIGHT,
  DEFAULT_VIEWPORT_WIDTH,
  type GanttRow as GanttRowData,
  HEADER_HEIGHT,
  isSummaryTask,
  monthMarks,
  ROW_HEIGHT,
  type Scale,
  scheduleDates,
  tickMarks,
  TITLE_WIDTH,
  visibleDays,
  visibleRows,
  warningsBySuccessor,
} from './layout';
import { type ScheduleDates, ScheduleDialog, SummaryDialog } from './ScheduleDialog';

interface GanttChartProps {
  projectId: string;
  params: TimelineParams;
  timeline: Timeline;
  /** MEMBER or above in a project that is not archived (D-013a). Viewers get no drag handles and no dialog. */
  editable: boolean;
  /** The timeline is being loaded again — a task the focus follows may still move to another row. */
  fetching: boolean;
}

interface DialogSession {
  task: TaskSummary;
  key: number;
  /** A summary task: its dates are derived (D-129), so it gets the read-only dialog, never the schedule dialog. */
  summary: boolean;
}

/** The task the focus follows, whether it should have a bar, and since when (it is given up after a while). */
interface FocusFollow {
  taskId: string;
  expectBar: boolean;
  since: number;
}

/** How long the focus waits for a saved task's bar to appear (a refetch normally takes well under a second). */
const FOLLOW_TIMEOUT_MS = 5000;

function hasDates(task: Pick<TaskSummary, 'startDate' | 'dueDate'>): boolean {
  return task.startDate !== null || task.dueDate !== null;
}

/**
 * SCR-11 gantt chart (D-067, ADR-009 §3.6): one ARIA grid with a single tab stop (roving tabindex on the bars),
 * HTML bars with accessible names, dependency arrows in one hidden SVG layer, milestone markers, the server's today
 * line, warnings as icon + text, and the tasks without dates in a list beside it. Rows are virtualised; every
 * position is a whole number of days (day numbers), so no time zone moves a bar.
 */
export function GanttChart({ projectId, params, timeline, editable, fetching }: GanttChartProps) {
  const { t } = useTranslation('timeline');
  const format = useDayFormat();
  const errorText = useErrorText();
  const chartId = `gantt${useId().replace(/[^A-Za-z0-9_-]/g, '')}`;
  const { mutateAsync } = useChangeSchedule(projectId, params);
  const changing = useIsMutating({ mutationKey: scheduleMutationKey(projectId) }) > 0;
  const [scale, setScale] = useState<Scale>('day');
  const [scroll, setScroll] = useState({ top: 0, left: 0 });
  const [viewport, setViewport] = useState({ width: DEFAULT_VIEWPORT_WIDTH, height: DEFAULT_VIEWPORT_HEIGHT });
  const [activeId, setActiveId] = useState<string | null>(null);
  const [dialog, setDialog] = useState<DialogSession | null>(null);
  const [saving, setSaving] = useState(false);
  const [pendingIds, setPendingIds] = useState<ReadonlySet<string>>(() => new Set());
  /** Summary rows whose descendants are not drawn (D-132) — local UI state, as in the list's tree grid. */
  const [collapsed, setCollapsed] = useState<ReadonlySet<string>>(() => new Set());
  const scrollerRef = useRef<HTMLDivElement>(null);
  const scrollRef = useRef({ top: 0, left: 0 });
  // The focus follows a task, not a row: after a save the timeline is sorted again and virtualisation may unmount
  // the row, so the bar is found by its task id once it is rendered (spike §9.1 — kept until changes settle).
  const focusTarget = useRef<FocusFollow | null>(null);
  const keepCenterDay = useRef<number | null>(null);
  const scrolledToToday = useRef(false);

  const dayWidth = DAY_WIDTH[scale];
  const layout = useMemo(() => buildLayout(timeline, collapsed), [timeline, collapsed]);
  const warnings = useMemo(() => warningsBySuccessor(timeline), [timeline]);
  const { rows, rowIndex, rangeStart, rangeDays, today, unscheduled, scheduledCount } = layout;
  // A task hidden under a collapsed row hands the tab stop to its nearest drawn ancestor.
  const activeIndex = rowIndex.get(visibleFallback(layout.tree, activeId) ?? '') ?? 0;
  const width = TITLE_WIDTH + rangeDays * dayWidth;
  const bodyHeight = rows.length * ROW_HEIGHT;
  const { first, last } = visibleRows(scroll.top, viewport.height, rows.length);
  const days = visibleDays(scroll.left, viewport.width, rangeStart, rangeDays, dayWidth);
  const months = useMemo(() => monthMarks(days.from, days.to), [days.from, days.to]);
  const ticks = useMemo(() => tickMarks(rangeStart, scale, days.from, days.to), [rangeStart, scale, days.from, days.to]);
  const markerId = `${chartId}-arrow`;
  const conflictMarkerId = `${chartId}-arrow-conflict`;
  const instructionsId = `${chartId}-instructions`;

  // Every arrow is drawn once per data and scale: scrolling never redraws them.
  const arrows = useMemo(
    () =>
      arrowPaths(timeline, layout, dayWidth).map((path) => (
        <path
          key={path.id}
          d={path.d}
          className={path.conflict ? 'tf-gantt-arrow tf-gantt-arrow--conflict' : 'tf-gantt-arrow'}
          markerEnd={`url(#${path.conflict ? conflictMarkerId : markerId})`}
        />
      )),
    [timeline, layout, dayWidth, markerId, conflictMarkerId],
  );

  const rangeText = useCallback(
    (startDate: string | null, dueDate: string | null) => {
      if (startDate && dueDate) {
        return t('range.both', { start: format(toDay(startDate)), due: format(toDay(dueDate)) });
      }
      if (startDate) {
        return t('range.startOnly', { date: format(toDay(startDate)) });
      }
      if (dueDate) {
        return t('range.dueOnly', { date: format(toDay(dueDate)) });
      }
      return t('range.none');
    },
    [t, format],
  );

  /** Why a change was refused (the error code's own text), what the chart did about it, and a reload on 409. */
  const failureText = useCallback(
    (title: string, error: unknown, moved: boolean) => {
      const parts = [errorText(error).message, moved ? t('result.reverted', { title }) : t('result.notSaved', { title })];
      if (isApiError(error) && error.status === 409) {
        parts.push(t('result.reloaded'));
      }
      return parts.join(' ');
    },
    [errorText, t],
  );

  // The scroller's size (rows to render, header days to label). jsdom never reports one: the defaults stay.
  useLayoutEffect(() => {
    const element = scrollerRef.current;
    if (!element) {
      return undefined;
    }
    const observer = new ResizeObserver(() => {
      if (element.clientHeight > 0) {
        setViewport({ width: element.clientWidth, height: element.clientHeight });
      }
    });
    observer.observe(element);
    return () => observer.disconnect();
  }, []);

  // Like most gantt charts, start at today (the server's today — never the browser clock).
  useLayoutEffect(() => {
    const element = scrollerRef.current;
    if (!element || scrolledToToday.current) {
      return;
    }
    scrolledToToday.current = true;
    element.scrollLeft = Math.max(0, dayX(today, rangeStart, dayWidth) - TITLE_WIDTH - 160);
  }, [today, rangeStart, dayWidth]);

  // Zooming keeps the day that was in the middle of the view in the middle.
  useLayoutEffect(() => {
    const element = scrollerRef.current;
    const day = keepCenterDay.current;
    if (!element || day === null) {
      return;
    }
    keepCenterDay.current = null;
    element.scrollLeft = Math.max(0, (day - rangeStart) * dayWidth - (viewport.width - TITLE_WIDTH) / 2);
  }, [dayWidth, rangeStart, viewport.width]);

  // The task the focus follows is under a collapsed row (one that just got its dates from the "no schedule" list, say):
  // expand its ancestors, so its bar is drawn and the effect below can focus it. Also when the dialog closes, not only
  // when the layout changes: the saved dates reach the layout before the closing dialog sets the task to follow (and a
  // reload with the same data keeps the same layout), so the layout alone would miss it.
  useLayoutEffect(() => {
    const target = focusTarget.current;
    if (target && !layout.rowIndex.has(target.taskId) && layout.tree.parentOf.has(target.taskId)) {
      setCollapsed((current) => {
        const next = expandedTo(current, layout.tree.parentOf, target.taskId);
        // Nothing to expand: the same set, so no new render.
        return next.size === current.size ? current : next;
      });
    }
  }, [layout, dialog, activeId]);

  // After every render: move the focus to the task it follows, bringing its row into the rendered window first.
  useLayoutEffect(() => {
    const target = focusTarget.current;
    const element = scrollerRef.current;
    if (!target || dialog) {
      return;
    }
    const settled = !changing && !fetching;
    const index = rowIndex.get(target.taskId);
    const bar =
      index === undefined ? null : (element?.querySelector<HTMLElement>(`[data-task-id="${target.taskId}"]`) ?? null);
    if (bar) {
      if (document.activeElement !== bar) {
        bar.focus({ preventScroll: true });
      }
      if (settled) {
        focusTarget.current = null;
      }
      return;
    }
    if (index !== undefined && element) {
      // Not rendered: scrolling there renders it (the scroll event re-renders), and this effect runs again.
      element.scrollTop = Math.max(0, index * ROW_HEIGHT - 2 * ROW_HEIGHT);
      return;
    }

    // No bar in this render: the task has no dates (its "set dates" button takes the focus), or its saved dates have
    // not reached this render yet — query observers hear of a refetch a little after the save itself resolves.
    const button = document.getElementById(unscheduledButtonId(chartId, target.taskId));
    if (button && document.activeElement !== button) {
      button.focus();
    }
    if ((settled && !target.expectBar) || Date.now() - target.since > FOLLOW_TIMEOUT_MS) {
      focusTarget.current = null;
    }
  });

  const onScroll = (event: UIEvent<HTMLDivElement>) => {
    const next = { top: event.currentTarget.scrollTop, left: event.currentTarget.scrollLeft };
    scrollRef.current = next;
    setScroll(next);
  };

  /** Scrolls a row (and, from the keyboard, its bar) into view. */
  const reveal = useCallback(
    (index: number) => {
      const element = scrollerRef.current;
      const row = layout.rows[index];
      if (!element || !row) {
        return;
      }
      const visibleBody = Math.max(ROW_HEIGHT, viewport.height - HEADER_HEIGHT);
      const top = index * ROW_HEIGHT;
      let nextTop = scrollRef.current.top;
      if (top < nextTop) {
        nextTop = top;
      } else if (top + ROW_HEIGHT > nextTop + visibleBody) {
        nextTop = top + ROW_HEIGHT - visibleBody;
      }
      const box = barBox(row.start, row.due, layout.rangeStart, layout.rangeDays, dayWidth);
      let nextLeft = scrollRef.current.left;
      if (box.left < nextLeft + TITLE_WIDTH || box.left > nextLeft + viewport.width - 48) {
        nextLeft = Math.max(0, box.left - TITLE_WIDTH - 48);
      }
      if (nextTop !== scrollRef.current.top || nextLeft !== scrollRef.current.left) {
        element.scrollTop = nextTop;
        element.scrollLeft = nextLeft;
        scrollRef.current = { top: nextTop, left: nextLeft };
        setScroll({ top: nextTop, left: nextLeft });
      }
    },
    [layout, viewport, dayWidth],
  );

  const focusTask = useCallback(
    (taskId: string) => {
      focusTarget.current = { taskId, expectBar: true, since: Date.now() };
      setActiveId(taskId);
      const index = layout.rowIndex.get(taskId);
      if (index !== undefined) {
        reveal(index);
      }
      // Rendered already (most arrow-key moves): focus now; otherwise the effect does once it is.
      scrollerRef.current?.querySelector<HTMLElement>(`[data-task-id="${taskId}"]`)?.focus({ preventScroll: true });
    },
    [layout, reveal],
  );

  const onFocusRow = useCallback((taskId: string) => {
    if (focusTarget.current && focusTarget.current.taskId !== taskId) {
      // The user moved on: stop following the task that was saved.
      focusTarget.current = null;
    }
    setActiveId(taskId);
  }, []);

  const toggle = useCallback((taskId: string, expand: boolean) => {
    setCollapsed((current) => {
      const next = new Set(current);
      if (expand) {
        next.delete(taskId);
      } else {
        next.add(taskId);
      }
      return next;
    });
  }, []);

  /** The collapse button: the row's bar keeps (or takes) the focus, as → and ← leave it there. */
  const onToggle = useCallback(
    (taskId: string, expand: boolean) => {
      toggle(taskId, expand);
      focusTarget.current = { taskId, expectBar: true, since: Date.now() };
      setActiveId(taskId);
    },
    [toggle],
  );

  const onNavigate = useCallback(
    (index: number, event: NavigationKey) => {
      if (event.key === 'ArrowRight' || event.key === 'ArrowLeft') {
        // The list's tree grid rules (D-132): → expands or goes to the first child, ← collapses or goes to the parent.
        const action = treeKeyAction(layout.tree, index, event.key, event);
        if (!action) {
          return false;
        }
        if (action.type === 'focus') {
          const target = layout.rows[action.index];
          if (target) {
            focusTask(target.task.id);
          }
        } else if (action.type === 'expand' || action.type === 'collapse') {
          toggle(action.id, action.type === 'expand');
        }
        return true;
      }
      const { key } = event;
      const count = layout.rows.length;
      const page = Math.max(1, Math.floor((viewport.height - HEADER_HEIGHT) / ROW_HEIGHT) - 1);
      const targets: Partial<Record<string, number>> = {
        ArrowDown: index + 1,
        ArrowUp: index - 1,
        PageDown: index + page,
        PageUp: index - page,
        Home: 0,
        End: count - 1,
      };
      const target = targets[key];
      if (target === undefined || count === 0) {
        return false;
      }
      const row = layout.rows[Math.max(0, Math.min(count - 1, target))];
      if (row) {
        focusTask(row.task.id);
      }
      return true;
    },
    [layout, viewport.height, focusTask, toggle],
  );

  const openDialog = useCallback(
    (task: TaskSummary) => setDialog({ task, key: Date.now(), summary: isSummaryTask(task) }),
    [],
  );

  /** Closes the dialog; the focus goes to the task's bar — or its "set dates" button when it has no dates. */
  const closeDialog = (task: Pick<TaskSummary, 'id' | 'startDate' | 'dueDate'>) => {
    focusTarget.current = { taskId: task.id, expectBar: hasDates(task), since: Date.now() };
    setActiveId(task.id);
    setDialog(null);
  };

  /** A drag ended on new dates: the bar moves at once (optimistic) and goes back if the server refuses. */
  const commit = useCallback(
    (row: GanttRowData, start: number, due: number, done: () => void) => {
      const { task } = row;
      const dates = scheduleDates(row, start, due);
      // A summary's dates are derived (D-129): the server would refuse them (422 `SCHEDULE_DERIVED`) — never sent.
      if (row.summary || (dates.startDate === task.startDate && dates.dueDate === task.dueDate)) {
        done();
        return;
      }
      focusTarget.current = { taskId: task.id, expectBar: true, since: Date.now() };
      setPendingIds((current) => new Set(current).add(task.id));
      void mutateAsync({ task, ...dates, optimistic: true, onAnswered: done })
        .then(
          (saved) => notifySuccess(t('result.saved', { title: saved.title, range: rangeText(saved.startDate, saved.dueDate) })),
          (error: unknown) => notifyError(failureText(task.title, error, true)),
        )
        .finally(() => {
          done();
          setPendingIds((current) => {
            const next = new Set(current);
            next.delete(task.id);
            return next;
          });
        });
    },
    [mutateAsync, t, rangeText, failureText],
  );

  const saveFromDialog = (session: DialogSession, dates: ScheduleDates, showInDialog: (error: unknown) => void) => {
    setSaving(true);
    mutateAsync({ task: session.task, ...dates, optimistic: false })
      .then(
        (saved) => {
          closeDialog(saved);
          notifySuccess(t('result.saved', { title: saved.title, range: rangeText(saved.startDate, saved.dueDate) }));
        },
        (error: unknown) => {
          if (isApiError(error) && [403, 404, 409].includes(error.status)) {
            // Out of date or no longer allowed: the chart shows what is true now (reloaded), the dialog closes.
            closeDialog(session.task);
            notifyError(failureText(session.task.title, error, false));
            return;
          }
          // Wrong dates (422, 400) or a failure worth retrying: stay, with the dates as typed.
          showInDialog(error);
        },
      )
      .finally(() => setSaving(false));
  };

  const changeScale = (next: string) => {
    if (next !== 'day' && next !== 'week') {
      return;
    }
    keepCenterDay.current = rangeStart + (scrollRef.current.left + (viewport.width - TITLE_WIDTH) / 2) / dayWidth;
    setScale(next);
  };

  const goToday = () => {
    const element = scrollerRef.current;
    if (element) {
      element.scrollLeft = Math.max(0, dayX(today, rangeStart, dayWidth) - TITLE_WIDTH - 160);
    }
  };

  const background: CSSProperties = {
    backgroundImage: [
      // Weekends: the range starts on a Monday, so days 5 and 6 of every week.
      `repeating-linear-gradient(to right, transparent 0 ${dayWidth * 5}px, var(--tf-gantt-weekend) ${dayWidth * 5}px ${dayWidth * 7}px)`,
      // A line per day, or per week at the week scale.
      `repeating-linear-gradient(to right, var(--tf-gantt-line) 0 1px, transparent 1px ${scale === 'day' ? dayWidth : dayWidth * 7}px)`,
    ].join(', '),
    backgroundPosition: `${TITLE_WIDTH}px 0, ${TITLE_WIDTH}px 0`,
  };
  const centerOf = (day: number) => dayX(day, rangeStart, dayWidth) + dayWidth / 2;
  const inRange = (day: number) => day >= rangeStart && day < rangeStart + rangeDays;
  const milestones = timeline.milestones.filter((milestone) => inRange(toDay(milestone.dueDate)));

  return (
    <Stack gap="sm">
      <Group justify="space-between" gap="sm" wrap="wrap">
        <Group gap="sm" wrap="wrap">
          <SegmentedControl
            size="xs"
            aria-label={t('toolbar.scale')}
            value={scale}
            onChange={changeScale}
            data={[
              { value: 'day', label: t('toolbar.scaleDay') },
              { value: 'week', label: t('toolbar.scaleWeek') },
            ]}
          />
          <Button size="xs" variant="default" onClick={goToday}>
            {t('toolbar.goToday')}
          </Button>
          <Text size="sm">{t('toolbar.today', { date: format(today) })}</Text>
          <Text size="sm">{t('toolbar.counts', { scheduled: scheduledCount, unscheduled: unscheduled.length })}</Text>
        </Group>
        {timeline.warnings.length > 0 ? (
          <Badge
            variant="default"
            tt="none"
            size="lg"
            leftSection={<AlertIcon size={14} color="var(--tf-mark-warning)" />}
          >
            {t('toolbar.warnings', { count: timeline.warnings.length })}
          </Badge>
        ) : null}
      </Group>

      {timeline.truncated ? (
        <Alert color="yellow" variant="light" icon={<AlertIcon />}>
          <Stack gap={4} align="flex-start">
            <Text size="sm">{t('truncated', LIMITS)}</Text>
            <Anchor component={Link} to={projectViewPath(projectId, 'list')} size="sm">
              {t('truncatedLink')}
            </Anchor>
          </Stack>
        </Alert>
      ) : null}

      <Flex gap="sm" direction={{ base: 'column', lg: 'row' }} align="stretch">
        {scheduledCount === 0 ? (
          <Stack gap={4} style={{ flex: 1 }}>
            <Title order={2} size="h4">
              {t('empty.title')}
            </Title>
            <Text size="sm">{t('empty.description')}</Text>
          </Stack>
        ) : (
          <>
            <VisuallyHidden id={instructionsId}>
              {editable ? t('grid.instructions') : t('grid.instructionsReadOnly')}
            </VisuallyHidden>
            <div ref={scrollerRef} className="tf-gantt-scroller" onScroll={onScroll}>
              <div
                role="grid"
                aria-label={t('grid.label', { count: scheduledCount })}
                aria-describedby={instructionsId}
                aria-rowcount={rows.length + 1}
                aria-colcount={2}
                className="tf-gantt-canvas"
                style={{ width, height: bodyHeight + HEADER_HEIGHT }}
              >
                <div role="rowgroup" className="tf-gantt-header" style={{ width, height: HEADER_HEIGHT }}>
                  <div role="row" aria-rowindex={1} className="tf-gantt-header-row">
                    <div role="columnheader" className="tf-gantt-corner">
                      {t('grid.task')}
                    </div>
                    <div role="columnheader" className="tf-gantt-scale" style={{ width: rangeDays * dayWidth }}>
                      <VisuallyHidden>{t('grid.period')}</VisuallyHidden>
                      <div aria-hidden="true">
                        {months.map((mark) => (
                          <span
                            key={`m${mark.day}`}
                            className="tf-gantt-month"
                            style={{ left: (mark.day - rangeStart) * dayWidth, width: mark.span * dayWidth }}
                          >
                            {format(mark.day, 'month')}
                          </span>
                        ))}
                        {ticks.map((mark) => (
                          <span
                            key={`d${mark.day}`}
                            className="tf-gantt-tick"
                            style={{ left: (mark.day - rangeStart) * dayWidth, width: mark.span * dayWidth }}
                          >
                            {scale === 'day' ? dayOfMonth(mark.day) : format(mark.day, 'monthDay')}
                          </span>
                        ))}
                        {milestones.map((milestone) => (
                          <span
                            key={milestone.id}
                            className="tf-gantt-milestone-label"
                            style={{ left: centerOf(toDay(milestone.dueDate)) - TITLE_WIDTH }}
                            title={t('milestones.marker', {
                              name: milestone.name,
                              date: format(toDay(milestone.dueDate)),
                            })}
                          >
                            <MilestoneIcon size={10} />
                            {milestone.name}
                          </span>
                        ))}
                        <span className="tf-gantt-today-label" style={{ left: centerOf(today) - TITLE_WIDTH }}>
                          {t('grid.today')}
                        </span>
                      </div>
                    </div>
                  </div>
                </div>
                <div
                  role="rowgroup"
                  className="tf-gantt-body"
                  style={{ top: HEADER_HEIGHT, width, height: bodyHeight, ...background }}
                >
                  <div className="tf-gantt-today" style={{ left: centerOf(today) - 1 }} aria-hidden="true" />
                  {milestones.map((milestone) => (
                    <div
                      key={milestone.id}
                      className="tf-gantt-milestone"
                      style={{ left: centerOf(toDay(milestone.dueDate)) - 1 }}
                      aria-hidden="true"
                    />
                  ))}
                  <svg
                    className="tf-gantt-arrows"
                    width={width}
                    height={bodyHeight}
                    aria-hidden="true"
                    focusable="false"
                  >
                    <defs>
                      <marker id={markerId} viewBox="0 0 6 6" refX="5" refY="3" markerWidth="6" markerHeight="6" orient="auto">
                        <path d="M0 0L6 3L0 6z" className="tf-gantt-arrowhead" />
                      </marker>
                      <marker
                        id={conflictMarkerId}
                        viewBox="0 0 6 6"
                        refX="5"
                        refY="3"
                        markerWidth="6"
                        markerHeight="6"
                        orient="auto"
                      >
                        <path d="M0 0L6 3L0 6z" className="tf-gantt-arrowhead tf-gantt-arrowhead--conflict" />
                      </marker>
                    </defs>
                    {arrows}
                  </svg>
                  {rows.slice(first, last + 1).map((row, offset) => {
                    const index = first + offset;
                    return (
                      <GanttRow
                        key={row.task.id}
                        row={row}
                        index={index}
                        rangeStart={rangeStart}
                        rangeDays={rangeDays}
                        dayWidth={dayWidth}
                        active={index === activeIndex}
                        editable={editable}
                        pending={pendingIds.has(row.task.id)}
                        warnings={warnings.get(row.task.id)}
                        onFocusRow={onFocusRow}
                        onNavigate={onNavigate}
                        onToggle={onToggle}
                        onOpen={openDialog}
                        onCommit={commit}
                      />
                    );
                  })}
                </div>
              </div>
            </div>
          </>
        )}
        <Stack gap="sm" className="tf-gantt-side" w={{ base: '100%', lg: 280 }}>
          <UnscheduledList chartId={chartId} tasks={unscheduled} editable={editable} onOpen={openDialog} />
          <MilestoneLegend chartId={chartId} milestones={timeline.milestones} />
        </Stack>
      </Flex>

      {dialog?.summary ? (
        <SummaryDialog key={dialog.key} task={dialog.task} onClose={() => closeDialog(dialog.task)} />
      ) : dialog ? (
        <ScheduleDialog
          key={dialog.key}
          task={dialog.task}
          saving={saving}
          onClose={() => closeDialog(dialog.task)}
          onSave={(dates, showInDialog) => saveFromDialog(dialog, dates, showInDialog)}
        />
      ) : null}
    </Stack>
  );
}
