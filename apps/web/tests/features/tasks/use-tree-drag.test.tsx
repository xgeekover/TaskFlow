import { act, fireEvent, render, screen } from '@testing-library/react';
import { useRef } from 'react';
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest';

import type { MoveNode, MoveTarget } from '@/features/tasks/tree-moves';
import {
  DRAG_THRESHOLD,
  DROP_OPEN_ATTRIBUTE,
  DROP_ROW_ATTRIBUTE,
  EDGE,
  edgeSpeed,
  MAX_SPEED,
  useTreeDrag,
  zoneAt,
} from '@/features/tasks/use-tree-drag';

const MOUSE = { pointerId: 1, pointerType: 'mouse', button: 0 } as const;
const ROW_HEIGHT = 40;

function node(id: string, parentTaskId: string | null, depth: number, wbsCode: string): MoveNode {
  return { id, title: id, parentTaskId, depth, wbsCode, subtaskCount: 0, startDate: null, dueDate: null };
}

/** 1 A (expanded) · 1.1 A1 · 1.2 A2 · 2 B · 3 C — one 40 px row each, from y = 0. */
const NODES: MoveNode[] = [
  { ...node('A', null, 0, '1'), subtaskCount: 2 },
  node('A1', 'A', 1, '1.1'),
  node('A2', 'A', 1, '1.2'),
  node('B', null, 0, '2'),
  node('C', null, 0, '3'),
];

/** The hook on a list of rows, the way TaskTreeGrid wires it; the state is written out for the assertions. */
function Harness({ onDrop, canStart = () => true }: { onDrop: (node: MoveNode, target: MoveTarget) => void; canStart?: () => boolean }) {
  const scroller = useRef<HTMLDivElement>(null);
  const { drag, control, ghost } = useTreeDrag({ nodes: () => NODES, canStart, onDrop, scroller });
  return (
    <div ref={scroller} data-testid="box" style={{ overflow: 'auto' }}>
      {NODES.map((each) => (
        <div
          key={each.id}
          data-testid={each.id}
          {...{ [DROP_ROW_ATTRIBUTE]: each.id, [DROP_OPEN_ATTRIBUTE]: each.id === 'A' ? true : undefined }}
          onPointerDown={(event) => control.press(event, each)}
          onPointerMove={control.follow}
          onPointerUp={control.release}
          onPointerCancel={control.cancel}
          onLostPointerCapture={control.lose}
        >
          <a href={`#${each.id}`}>{each.title}</a>
          <button type="button">menu {each.id}</button>
          <span>cell {each.id}</span>
        </div>
      ))}
      <output data-testid="state">
        {drag
          ? `${drag.node.id} over ${drag.overId}:${drag.zone} → ${drag.target ? `${drag.target.parentTaskId}/${drag.target.afterTaskId}` : 'refused'} [${[...drag.subtree].sort().join(',')}]`
          : 'idle'}
      </output>
      {drag ? <div ref={ghost} data-testid="ghost" /> : null}
    </div>
  );
}

/** jsdom lays nothing out: the rows stack 40 px each from y = 0, and the point is over the row at that height. */
function layOut() {
  NODES.forEach((each, position) => {
    vi.spyOn(screen.getByTestId(each.id), 'getBoundingClientRect').mockReturnValue(
      DOMRect.fromRect({ x: 0, y: position * ROW_HEIGHT, width: 600, height: ROW_HEIGHT }),
    );
  });
  Object.defineProperty(document, 'elementsFromPoint', {
    configurable: true,
    value: vi.fn((_x: number, y: number): Element[] => {
      const row = NODES[Math.floor(y / ROW_HEIGHT)];
      return row ? [screen.getByTestId(row.id)] : [];
    }),
  });
}

const state = () => screen.getByTestId('state').textContent;

function setup(canStart?: () => boolean) {
  const onDrop = vi.fn<(node: MoveNode, target: MoveTarget) => void>();
  render(<Harness onDrop={onDrop} canStart={canStart} />);
  layOut();
  return { onDrop };
}

/** Presses on C's plain cell (at y = 170, inside row C). */
function pressC(options: { pointerType?: string; button?: number } = {}) {
  fireEvent.pointerDown(screen.getByText('cell C'), { ...MOUSE, clientX: 10, clientY: 170, ...options });
}

describe('drop zones and auto-scroll speed (pure)', () => {
  it('splits a row into before (top quarter), inside and after (bottom quarter) — first child below an open summary', () => {
    expect(zoneAt(0, false)).toBe('before');
    expect(zoneAt(0.24, false)).toBe('before');
    expect(zoneAt(0.25, false)).toBe('inside');
    expect(zoneAt(0.75, false)).toBe('inside');
    expect(zoneAt(0.76, false)).toBe('after');
    expect(zoneAt(0.9, true)).toBe('first');
    expect(zoneAt(0.1, true)).toBe('before');
  });

  it('scrolls towards the nearer edge, faster closer to it, never faster than the cap, not in between', () => {
    expect(edgeSpeed(300, 0, 600)).toBe(0);
    expect(edgeSpeed(EDGE, 0, 600)).toBe(0);
    expect(edgeSpeed(EDGE / 2, 0, 600)).toBe(-MAX_SPEED / 2);
    expect(edgeSpeed(0, 0, 600)).toBe(-MAX_SPEED);
    expect(edgeSpeed(600 - EDGE / 2, 0, 600)).toBe(MAX_SPEED / 2);
    expect(edgeSpeed(900, 0, 600)).toBe(MAX_SPEED);
    expect(edgeSpeed(-300, 0, 600)).toBe(-MAX_SPEED);
  });
});

describe('the drag state machine (D-068 board rules, D-132)', () => {
  let frames: FrameRequestCallback[];

  beforeEach(() => {
    frames = [];
    vi.stubGlobal('requestAnimationFrame', (callback: FrameRequestCallback) => frames.push(callback));
    vi.stubGlobal('cancelAnimationFrame', () => {
      frames = [];
    });
  });

  afterEach(() => {
    Reflect.deleteProperty(document, 'elementsFromPoint');
    vi.unstubAllGlobals();
  });

  /** Runs the animation frames asked for so far (each asks for the next). */
  const runFrame = () => {
    const pending = frames;
    frames = [];
    act(() => pending.forEach((callback) => callback(0)));
  };

  it('stays a click below 5 px, becomes a drag from 5 px, and drops before/inside/after by the pointer', () => {
    const { onDrop } = setup();
    const row = screen.getByTestId('C');
    pressC();
    fireEvent.pointerMove(row, { ...MOUSE, clientX: 10 + DRAG_THRESHOLD - 1, clientY: 170 });
    expect(state()).toBe('idle');

    // Past the threshold, over the top quarter of A2 (y 80–120): before A2 = after A1.
    fireEvent.pointerMove(row, { ...MOUSE, clientX: 10, clientY: 82 });
    expect(state()).toBe('C over A2:before → A/A1 [C]');
    expect(screen.getByTestId('ghost')).toBeInTheDocument();
    // The middle: inside A2, as its (only) child.
    fireEvent.pointerMove(row, { ...MOUSE, clientX: 10, clientY: 100 });
    expect(state()).toBe('C over A2:inside → A2/null [C]');
    // The bottom quarter of the open summary A: above its first child.
    fireEvent.pointerMove(row, { ...MOUSE, clientX: 10, clientY: 38 });
    expect(state()).toBe('C over A:first → A/null [C]');
    // The bottom quarter of B: after it.
    fireEvent.pointerMove(row, { ...MOUSE, clientX: 10, clientY: 158 });
    expect(state()).toBe('C over B:after → null/B [C]');

    fireEvent.pointerUp(row, { ...MOUSE, clientX: 10, clientY: 100 });
    expect(onDrop).toHaveBeenCalledTimes(1);
    expect(onDrop).toHaveBeenCalledWith(expect.objectContaining({ id: 'C' }), { parentTaskId: 'A2', afterTaskId: null });
    expect(state()).toBe('idle');
    expect(screen.queryByTestId('ghost')).not.toBeInTheDocument();
  });

  it('a release below the threshold is a click: nothing is dropped', () => {
    const { onDrop } = setup();
    pressC();
    fireEvent.pointerMove(screen.getByTestId('C'), { ...MOUSE, clientX: 12, clientY: 172 });
    fireEvent.pointerUp(screen.getByTestId('C'), { ...MOUSE, clientX: 12, clientY: 172 });
    expect(onDrop).not.toHaveBeenCalled();
    expect(state()).toBe('idle');
  });

  it('refuses the task\'s own subtree as a target, and a release there drops nothing', () => {
    const { onDrop } = setup();
    const row = screen.getByTestId('A');
    fireEvent.pointerDown(screen.getByText('cell A'), { ...MOUSE, clientX: 10, clientY: 10 });
    fireEvent.pointerMove(row, { ...MOUSE, clientX: 10, clientY: 60 });
    expect(state()).toBe('A over A1:inside → refused [A,A1,A2]');
    fireEvent.pointerUp(row, { ...MOUSE, clientX: 10, clientY: 60 });
    expect(onDrop).not.toHaveBeenCalled();
  });

  it('cancels with Esc: no drop on the release that follows, and Esc goes no further', () => {
    const { onDrop } = setup();
    const outside = vi.fn();
    window.addEventListener('keydown', outside);
    const row = screen.getByTestId('C');
    pressC();
    fireEvent.pointerMove(row, { ...MOUSE, clientX: 10, clientY: 100 });
    expect(state()).not.toBe('idle');

    fireEvent.keyDown(document.body, { key: 'Escape' });
    expect(state()).toBe('idle');
    expect(outside).not.toHaveBeenCalled();
    fireEvent.pointerUp(row, { ...MOUSE, clientX: 10, clientY: 100 });
    expect(onDrop).not.toHaveBeenCalled();
    window.removeEventListener('keydown', outside);
  });

  it('never starts on a link or a button, nor for touch, pen, another button, or while a move is on its way', () => {
    let allowed = true;
    const { onDrop } = setup(() => allowed);
    const row = screen.getByTestId('C');
    const tryDrag = (start: () => void) => {
      start();
      fireEvent.pointerMove(row, { ...MOUSE, clientX: 10, clientY: 100 });
      const dragged = state() !== 'idle';
      fireEvent.pointerUp(row, { ...MOUSE, clientX: 10, clientY: 100 });
      return dragged;
    };
    expect(tryDrag(() => fireEvent.pointerDown(screen.getByRole('link', { name: 'C' }), { ...MOUSE, clientX: 10, clientY: 170 }))).toBe(false);
    expect(tryDrag(() => fireEvent.pointerDown(screen.getByRole('button', { name: 'menu C' }), { ...MOUSE, clientX: 10, clientY: 170 }))).toBe(false);
    expect(tryDrag(() => pressC({ pointerType: 'touch' }))).toBe(false);
    expect(tryDrag(() => pressC({ pointerType: 'pen' }))).toBe(false);
    expect(tryDrag(() => pressC({ button: 2 }))).toBe(false);
    allowed = false;
    expect(tryDrag(() => pressC())).toBe(false);
    expect(onDrop).not.toHaveBeenCalled();
    allowed = true;
    expect(tryDrag(() => pressC())).toBe(true);
    expect(onDrop).toHaveBeenCalledTimes(1);
  });

  it('ends without a drop when the browser takes the pointer or the capture is lost', () => {
    const { onDrop } = setup();
    const row = screen.getByTestId('C');
    pressC();
    fireEvent.pointerMove(row, { ...MOUSE, clientX: 10, clientY: 100 });
    fireEvent.pointerCancel(row, MOUSE);
    expect(state()).toBe('idle');

    pressC();
    fireEvent.pointerMove(row, { ...MOUSE, clientX: 10, clientY: 100 });
    fireEvent.lostPointerCapture(row, MOUSE);
    expect(state()).toBe('idle');
    fireEvent.pointerUp(row, { ...MOUSE, clientX: 10, clientY: 100 });
    expect(onDrop).not.toHaveBeenCalled();
  });

  it('scrolls the box by itself near its bottom and top edges while dragging, and stops when the drag ends', () => {
    setup();
    const box = screen.getByTestId('box');
    vi.spyOn(box, 'getBoundingClientRect').mockReturnValue(DOMRect.fromRect({ x: 0, y: 0, width: 600, height: 200 }));
    let scrollTop = 100;
    Object.defineProperty(box, 'scrollTop', {
      configurable: true,
      get: () => scrollTop,
      set: (value: number) => {
        scrollTop = Math.max(0, value);
      },
    });
    const row = screen.getByTestId('C');
    pressC();
    // A press alone animates nothing.
    expect(frames).toHaveLength(0);
    fireEvent.pointerMove(row, { ...MOUSE, clientX: 10, clientY: 100 });
    runFrame();
    expect(scrollTop).toBe(100);

    // At the very bottom edge: the fastest speed, every frame.
    fireEvent.pointerMove(row, { ...MOUSE, clientX: 10, clientY: 199 });
    runFrame();
    runFrame();
    expect(scrollTop).toBeGreaterThan(100 + MAX_SPEED);
    const lowered = scrollTop;
    // Near the top: back up.
    fireEvent.pointerMove(row, { ...MOUSE, clientX: 10, clientY: 2 });
    runFrame();
    expect(scrollTop).toBeLessThan(lowered);

    fireEvent.pointerUp(row, { ...MOUSE, clientX: 10, clientY: 2 });
    expect(frames).toHaveLength(0);
  });
});
