import { fireEvent, screen, within } from '@testing-library/react';
import { userEvent } from '@testing-library/user-event';
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest';

import { CANCEL_GRACE_MS, GanttRow, type GanttRowProps } from '@/features/timeline/GanttRow';
import { buildLayout, DAY_WIDTH, type GanttRow as GanttRowData } from '@/features/timeline/layout';
import { SummaryDialog } from '@/features/timeline/ScheduleDialog';
import { changeLanguage } from '@/i18n/i18n';

import { timelineTask } from '../../support/fake-timeline';
import { normalizeSpaces, renderRoute } from '../../test-utils';

const DAY = DAY_WIDTH.day;

const summaryTask = timelineTask('RS', {
  startDate: '2026-11-03',
  dueDate: '2026-11-12',
  subtaskCount: 2,
  depth: 0,
  wbsCode: '1',
  progress: { done: 1, total: 2 },
});
const leafTask = timelineTask('RL', {
  parentTaskId: summaryTask.id,
  startDate: '2026-11-03',
  dueDate: '2026-11-05',
  depth: 1,
  wbsCode: '1.1',
});

function rows(collapsed: ReadonlySet<string> = new Set()) {
  const layout = buildLayout({ today: '2026-11-01', tasks: [summaryTask, leafTask], milestones: [] }, collapsed);
  return { layout, summary: layout.rows[0] as GanttRowData, leaf: layout.rows[1] as GanttRowData };
}

function renderRow(row: GanttRowData, overrides: Partial<GanttRowProps> = {}) {
  const { layout } = rows();
  const props: GanttRowProps = {
    row,
    index: 0,
    rangeStart: layout.rangeStart,
    rangeDays: layout.rangeDays,
    dayWidth: DAY,
    active: true,
    editable: true,
    pending: false,
    warnings: undefined,
    onFocusRow: vi.fn(),
    onNavigate: vi.fn(() => false),
    onToggle: vi.fn(),
    onOpen: vi.fn(),
    onCommit: vi.fn(),
    ...overrides,
  };
  const { unmount } = renderRoute('/', [
    {
      path: '/',
      element: (
        <div role="grid" aria-label="gantt">
          <div role="rowgroup">
            <GanttRow {...props} />
          </div>
        </div>
      ),
    },
  ]);
  return { ...props, unmount };
}

function mouseDrag(element: HTMLElement, dx: number) {
  fireEvent.pointerDown(element, { button: 0, pointerId: 1, pointerType: 'mouse', clientX: 300 });
  fireEvent.pointerMove(element, { pointerId: 1, pointerType: 'mouse', clientX: 300 + dx / 2 });
  fireEvent.pointerMove(element, { pointerId: 1, pointerType: 'mouse', clientX: 300 + dx });
  fireEvent.pointerUp(element, { pointerId: 1, pointerType: 'mouse', clientX: 300 + dx });
}

describe('GanttRow (WBS-11)', () => {
  beforeEach(async () => {
    await changeLanguage('ko');
  });

  it('names a summary bar with "요약", its derived period, its progress and whether its children are shown (AC-390 c)', async () => {
    renderRow(rows().summary);

    const bar = await screen.findByRole('button', { name: /^업무 RS,/ });
    expect(normalizeSpaces(bar.getAttribute('aria-label'))).toBe(
      '업무 RS, 요약 · 진척 1/2, 2026. 11. 3. ~ 2026. 11. 12., 상태: 할 일, 하위 업무 펼침',
    );
    expect(bar).toHaveTextContent('요약 · 진척 1/2');
  });

  it('says a collapsed summary hides its children, and "진척 —" when every leaf is cancelled ({0, 0} — D-129)', async () => {
    const collapsed = rows(new Set([summaryTask.id])).summary;
    renderRow({ ...collapsed, task: { ...collapsed.task, progress: { done: 0, total: 0 } } });

    const bar = await screen.findByRole('button', { name: /^업무 RS,/ });
    expect(bar.getAttribute('aria-label')).toMatch(/^업무 RS, 요약 · 진척 —, .+, 상태: 할 일, 하위 업무 접힘$/);
    expect(bar).toHaveTextContent(/^요약 · 진척 —$/);
    // Never "0/0", nor words that read as "nothing done yet" (as 0/3 would).
    expect(bar.getAttribute('aria-label')).not.toMatch(/0\/0|없음/);
    expect(screen.getByRole('button', { name: '업무 RS 펼치기' })).toHaveAttribute('aria-expanded', 'false');
  });

  it.each([
    ['ko', { done: 0, total: 0 }, '요약 · 진척 —'],
    ['ko', null, '요약 · 진척 —'],
    ['en', { done: 0, total: 0 }, 'Summary · progress —'],
    ['en', null, 'Summary · progress —'],
  ] as const)('shows "—" for a summary with nothing to count, in its text and its name (%s, progress %j)', async (language, progress, text) => {
    await changeLanguage(language);
    const { summary } = rows();
    renderRow({ ...summary, task: { ...summary.task, progress } });

    const bar = await screen.findByRole('button', { name: /^업무 RS,/ });
    expect(normalizeSpaces(bar.textContent).trim()).toBe(text);
    expect(normalizeSpaces(bar.getAttribute('aria-label'))).toContain(`, ${text}, `);
    // The "all cancelled" explanation is the dialog's, not the bar's.
    expect(bar.getAttribute('aria-label')).not.toMatch(/취소|cancelled/);
  });

  it('names a summary in English too', async () => {
    await changeLanguage('en');
    renderRow(rows().summary);

    const bar = await screen.findByRole('button', { name: /^업무 RS,/ });
    expect(bar.getAttribute('aria-label')).toMatch(/^업무 RS, Summary · progress 1\/2, .+, status: .+, subtasks expanded$/);
    expect(bar).toHaveTextContent('Summary · progress 1/2');
  });

  it.each([
    ['ko', { done: 1, total: 2 }],
    ['ko', { done: 0, total: 0 }],
    ['en', { done: 1, total: 2 }],
    ['en', null],
  ] as const)(
    'says the text a summary bar shows inside its accessible name, word for word (WCAG 2.5.3 — %s, progress %j)',
    async (language, progress) => {
      await changeLanguage(language);
      const { summary } = rows();
      renderRow({ ...summary, task: { ...summary.task, progress } });

      const bar = await screen.findByRole('button', { name: /^업무 RS,/ });
      const shown = normalizeSpaces(bar.textContent).trim();
      expect(shown).toMatch(language === 'ko' ? /^요약 · 진척 / : /^Summary · progress /);
      expect(normalizeSpaces(bar.getAttribute('aria-label'))).toContain(`, ${shown}, `);
    },
  );

  it('keeps a leaf bar named as before: no "요약", no progress, no collapse button', async () => {
    renderRow(rows().leaf);

    const bar = await screen.findByRole('button', { name: /^업무 RL,/ });
    expect(normalizeSpaces(bar.getAttribute('aria-label'))).toBe('업무 RL, 2026. 11. 3. ~ 2026. 11. 5. (3일), 상태: 할 일');
    expect(screen.queryByRole('button', { name: /펼치기|접기/ })).not.toBeInTheDocument();
    expect(screen.getByRole('rowheader')).toHaveStyle({ paddingLeft: '20px' });
    expect(normalizeSpaces(screen.getByRole('rowheader').textContent)).toBe('1.1 업무 RL할 일');
  });

  it('cannot drag or resize a summary bar: no handles, and a mouse drag sends nothing (D-129)', async () => {
    const props = renderRow(rows().summary);
    const bar = await screen.findByRole('button', { name: /^업무 RS,/ });

    expect(bar.querySelector('[data-handle]')).toBeNull();
    expect(bar).not.toHaveClass('tf-gantt-bar--editable');
    mouseDrag(bar, 3 * DAY);
    expect(bar).toHaveAttribute('data-start', '2026-11-03');
    expect(bar).toHaveAttribute('data-due', '2026-11-12');
    expect(props.onCommit).not.toHaveBeenCalled();
    // The click that ends the press opens nothing either (the mouse opens by double click, as on a leaf bar).
    fireEvent.click(bar);
    expect(props.onOpen).not.toHaveBeenCalled();
  });

  it.each([true, false])(
    'opens a summary as a leaf bar opens: a mouse by double click only, a tap or a click with no press by that click (editable %s)',
    async (editable) => {
      const props = renderRow(rows().summary, { editable });
      const bar = await screen.findByRole('button', { name: /^업무 RS,/ });
      const press = (pointerId: number, pointerType: 'mouse' | 'touch') => {
        fireEvent.pointerDown(bar, { button: 0, pointerId, pointerType, clientX: 300 });
        fireEvent.pointerUp(bar, { button: 0, pointerId, pointerType, clientX: 300 });
      };

      // A double click: neither press's own click opens it (the second would land on the dialog's overlay — R1).
      press(1, 'mouse');
      fireEvent.click(bar);
      press(2, 'mouse');
      fireEvent.click(bar);
      expect(props.onOpen).not.toHaveBeenCalled();
      fireEvent.doubleClick(bar);
      expect(props.onOpen).toHaveBeenCalledTimes(1);

      // A tap opens it on its click; a touch the browser took over to scroll does not.
      press(3, 'touch');
      fireEvent.click(bar);
      expect(props.onOpen).toHaveBeenCalledTimes(2);
      fireEvent.pointerDown(bar, { button: 0, pointerId: 4, pointerType: 'touch' });
      fireEvent.pointerCancel(bar, { pointerId: 4, pointerType: 'touch' });
      fireEvent.click(bar);
      expect(props.onOpen).toHaveBeenCalledTimes(2);

      // A click with no press before it (an assistive technology's) opens it, as Enter does.
      fireEvent.click(bar);
      expect(props.onOpen).toHaveBeenCalledTimes(3);
      expect(props.onOpen).toHaveBeenLastCalledWith(summaryTask);
      expect(props.onCommit).not.toHaveBeenCalled();
    },
  );

  it('opens a summary on a click with no press after a press released off the bar (WBS-11 N1)', async () => {
    const props = renderRow(rows().summary);
    const bar = await screen.findByRole('button', { name: /^업무 RS,/ });

    // A mouse press on the bar released elsewhere: a summary bar has no pointer capture, so the browser clicks the
    // common ancestor, never the bar — the press is over without a click of its own.
    fireEvent.pointerDown(bar, { button: 0, pointerId: 1, pointerType: 'mouse', clientX: 300 });
    fireEvent.pointerUp(document.body, { button: 0, pointerId: 1, pointerType: 'mouse', clientX: 900 });
    expect(props.onOpen).not.toHaveBeenCalled();
    // The next click on the bar — an assistive technology's, with no press before it — is not swallowed.
    fireEvent.click(bar);
    expect(props.onOpen).toHaveBeenCalledTimes(1);

    // The control case: a press released on the bar (its text included) still keeps its own click from opening it.
    fireEvent.pointerDown(bar, { button: 0, pointerId: 2, pointerType: 'mouse', clientX: 300 });
    fireEvent.pointerUp(bar.querySelector('.tf-gantt-bar-text') as HTMLElement, {
      button: 0,
      pointerId: 2,
      pointerType: 'mouse',
      clientX: 300,
    });
    fireEvent.click(bar);
    expect(props.onOpen).toHaveBeenCalledTimes(1);
  });

  describe('a touch the browser cancelled (WBS-13 review R1)', () => {
    afterEach(() => {
      vi.useRealTimers();
    });

    /** A touch press the browser turns into a scroll: a pointercancel (here on the document), and no click follows. */
    const cancelledTouch = (bar: HTMLElement, pointerId: number) => {
      fireEvent.pointerDown(bar, { button: 0, pointerId, pointerType: 'touch' });
      fireEvent.pointerCancel(document, { pointerId, pointerType: 'touch' });
    };

    it('opens nothing on a stray click right after the cancel, and opens on a click with no press after its grace', async () => {
      const props = renderRow(rows().summary);
      const bar = await screen.findByRole('button', { name: /^업무 RS,/ });
      // Only the grace's own timer is faked (from the press on); nothing below waits for a timer.
      vi.useFakeTimers({ toFake: ['setTimeout', 'clearTimeout'] });

      // A click right after the cancel — or at any time within its grace — is a stray one (DEF-20261113-04).
      cancelledTouch(bar, 1);
      fireEvent.click(bar);
      expect(props.onOpen).not.toHaveBeenCalled();
      cancelledTouch(bar, 2);
      vi.advanceTimersByTime(CANCEL_GRACE_MS - 1);
      fireEvent.click(bar);
      expect(props.onOpen).not.toHaveBeenCalled();

      // Once the grace is over, the next click on the bar — an assistive technology's, with no press before it — is
      // not swallowed.
      cancelledTouch(bar, 3);
      vi.advanceTimersByTime(CANCEL_GRACE_MS);
      fireEvent.click(bar);
      expect(props.onOpen).toHaveBeenCalledTimes(1);
      expect(props.onOpen).toHaveBeenLastCalledWith(summaryTask);
      expect(vi.getTimerCount()).toBe(0);
    });

    it('ends the grace on the next press: that press keeps its own click from opening the dialog', async () => {
      const props = renderRow(rows().summary);
      const bar = await screen.findByRole('button', { name: /^업무 RS,/ });
      vi.useFakeTimers({ toFake: ['setTimeout', 'clearTimeout'] });

      cancelledTouch(bar, 1);
      // A mouse press within the grace, released on the bar after it would have ended: its own click opens nothing.
      vi.advanceTimersByTime(CANCEL_GRACE_MS / 2);
      fireEvent.pointerDown(bar, { button: 0, pointerId: 2, pointerType: 'mouse', clientX: 300 });
      expect(vi.getTimerCount()).toBe(0);
      vi.advanceTimersByTime(CANCEL_GRACE_MS);
      fireEvent.pointerUp(bar, { button: 0, pointerId: 2, pointerType: 'mouse', clientX: 300 });
      fireEvent.click(bar);
      expect(props.onOpen).not.toHaveBeenCalled();
    });

    it.each([
      ['pointercancel', (pointerId: number) => fireEvent.pointerCancel(document, { pointerId, pointerType: 'touch' })],
      ['pointerup', (pointerId: number) => fireEvent.pointerUp(document.body, { pointerId, pointerType: 'touch' })],
    ] as const)(
      "leaves a press be on another pointer's %s: no grace starts, and the press's own click opens nothing (WBS-14 R2)",
      async (_kind, otherPointer) => {
        const props = renderRow(rows().summary);
        const bar = await screen.findByRole('button', { name: /^업무 RS,/ });
        vi.useFakeTimers({ toFake: ['setTimeout', 'clearTimeout'] });

        // A mouse press on the bar; another finger ends elsewhere while it is held.
        fireEvent.pointerDown(bar, { button: 0, pointerId: 1, pointerType: 'mouse', clientX: 300 });
        otherPointer(2);
        expect(vi.getTimerCount()).toBe(0);
        // However long the press is then held, it is still a press: released on the bar, its own click opens nothing.
        vi.advanceTimersByTime(CANCEL_GRACE_MS * 2);
        fireEvent.pointerUp(bar, { button: 0, pointerId: 1, pointerType: 'mouse', clientX: 300 });
        fireEvent.click(bar);
        expect(props.onOpen).not.toHaveBeenCalled();

        // The press's own pointer still ends it as before: its cancel starts the grace, a stray click within it opens
        // nothing, and the next click (with no press before it) opens the dialog.
        fireEvent.pointerDown(bar, { button: 0, pointerId: 3, pointerType: 'touch' });
        otherPointer(4);
        expect(vi.getTimerCount()).toBe(0);
        fireEvent.pointerCancel(document, { pointerId: 3, pointerType: 'touch' });
        expect(vi.getTimerCount()).toBe(1);
        fireEvent.click(bar);
        expect(props.onOpen).not.toHaveBeenCalled();
        vi.advanceTimersByTime(CANCEL_GRACE_MS);
        expect(vi.getTimerCount()).toBe(0);
        fireEvent.click(bar);
        expect(props.onOpen).toHaveBeenCalledTimes(1);
        expect(props.onOpen).toHaveBeenLastCalledWith(summaryTask);
      },
    );

    it('leaves no timer behind when the row unmounts during the grace, and opens nothing (WBS-14 R6)', async () => {
      const props = renderRow(rows().summary);
      const bar = await screen.findByRole('button', { name: /^업무 RS,/ });
      vi.useFakeTimers({ toFake: ['setTimeout', 'clearTimeout'] });

      cancelledTouch(bar, 1);
      expect(vi.getTimerCount()).toBe(1);
      // The row scrolls out of the chart's window (or the chart closes) while the grace runs.
      props.unmount();
      expect(vi.getTimerCount()).toBe(0);
      vi.advanceTimersByTime(CANCEL_GRACE_MS * 2);
      fireEvent.click(bar);
      expect(props.onOpen).not.toHaveBeenCalled();
    });

    it('treats a leaf bar the same: a stray click within the grace opens nothing, a click after it opens the dialog (WBS-14 R6)', async () => {
      const props = renderRow(rows().leaf);
      const bar = await screen.findByRole('button', { name: /^업무 RL,/ });
      vi.useFakeTimers({ toFake: ['setTimeout', 'clearTimeout'] });
      /** On a leaf bar the browser's cancel reaches the bar too (its own `onPointerCancel` drops the tap). */
      const cancelledLeafTouch = (pointerId: number) => {
        fireEvent.pointerDown(bar, { button: 0, pointerId, pointerType: 'touch', clientX: 300 });
        fireEvent.pointerCancel(bar, { pointerId, pointerType: 'touch' });
      };

      cancelledLeafTouch(1);
      expect(vi.getTimerCount()).toBe(1);
      fireEvent.click(bar);
      expect(props.onOpen).not.toHaveBeenCalled();
      cancelledLeafTouch(2);
      vi.advanceTimersByTime(CANCEL_GRACE_MS - 1);
      fireEvent.click(bar);
      expect(props.onOpen).not.toHaveBeenCalled();

      cancelledLeafTouch(3);
      vi.advanceTimersByTime(CANCEL_GRACE_MS);
      expect(vi.getTimerCount()).toBe(0);
      fireEvent.click(bar);
      expect(props.onOpen).toHaveBeenCalledTimes(1);
      expect(props.onOpen).toHaveBeenLastCalledWith(leafTask);
      // A touch never drags a bar.
      expect(props.onCommit).not.toHaveBeenCalled();
    });
  });

  it('drags a leaf bar as before (the control case)', async () => {
    const props = renderRow(rows().leaf);
    const bar = await screen.findByRole('button', { name: /^업무 RL,/ });

    expect(bar.querySelectorAll('[data-handle]')).toHaveLength(2);
    mouseDrag(bar, 2 * DAY);
    expect(props.onCommit).toHaveBeenCalledTimes(1);
    expect(vi.mocked(props.onCommit).mock.calls[0]?.slice(1, 3)).toEqual([
      rows().leaf.start + 2,
      rows().leaf.due + 2,
    ]);
  });

  it("opens a viewer's summary with Enter (a button, not the leaf's link) and passes the keys to the chart", async () => {
    const user = userEvent.setup();
    const props = renderRow(rows().summary, { editable: false });
    const bar = await screen.findByRole('button', { name: /^업무 RS,/ });

    bar.focus();
    await user.keyboard('{ArrowLeft}');
    expect(props.onNavigate).toHaveBeenCalledWith(0, expect.objectContaining({ key: 'ArrowLeft', shiftKey: false }));
    await user.keyboard('{Enter}');
    expect(props.onOpen).toHaveBeenCalledWith(summaryTask);
    await user.click(screen.getByRole('button', { name: '업무 RS 접기' }));
    expect(props.onToggle).toHaveBeenCalledWith(summaryTask.id, false);
  });
});

describe('SummaryDialog progress (D-129)', () => {
  it.each([
    ['ko', { done: 1, total: 2 }, '1/2 완료 (취소된 하위 업무 제외)', false],
    ['ko', { done: 0, total: 0 }, '— (집계할 하위 업무 없음, 모두 취소됨)', true],
    ['ko', null, '—', false],
    ['en', { done: 0, total: 0 }, '— (nothing to count, all cancelled)', true],
    ['en', null, '—', false],
  ] as const)(
    'says "all cancelled" only for {0, 0}, never for null (%s, progress %j)',
    async (language, progress, text, allCancelled) => {
      await changeLanguage(language);
      renderRoute('/', [{ path: '/', element: <SummaryDialog task={{ ...summaryTask, progress }} onClose={vi.fn()} /> }]);

      const dialog = await screen.findByRole('dialog');
      expect(within(dialog).getByText(text)).toBeInTheDocument();
      expect(/모두 취소됨|all cancelled/.test(dialog.textContent ?? '')).toBe(allCancelled);
    },
  );
});
