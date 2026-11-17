import { Button, Modal, TextInput } from '@mantine/core';
import { useDisclosure } from '@mantine/hooks';
import { act, fireEvent, render, screen, waitFor } from '@testing-library/react';
import { afterEach, describe, expect, it, vi } from 'vitest';

import { AppProviders } from '@/app/providers/AppProviders';

import { createTestQueryClient, renderRoute, withRootRoute } from '../test-utils';

/**
 * DEF-20261116-01 (testing-strategy §11): Mantine 9.7.3's focus trap lets a Tab out of a native date input through to
 * the browser and re-checks it in a 0 ms timer (`scope-tab.mjs`); when a second Tab is handled before that timer, the
 * timer moves the focus back to the control right after the date input. `useFocusTrapRecheckGuard` (installed in
 * `RootLayout`) puts it back where the second Tab put it. The dialog below sits under the app's real root route
 * (`withRootRoute`), so the guard is the one the app installs; real timers, a real Mantine `Modal`.
 *
 * What is modelled: jsdom has no default action for Tab (it moves no focus). `pressTab` dispatches the keydown through
 * every listener (the trap's on `document`, the guard's on `window`) and, only when no listener prevented it, does what
 * the browser would do — focus the element Chromium moves to. For the date input that is the press that leaves it from
 * its last own stop (Shift+Tab: its first), i.e. the control after (before) it. A Tab the trap prevents is not
 * modelled: the trap has already moved the focus itself, inside its listener.
 */

function TaskDialog() {
  const [opened, { close }] = useDisclosure(true);
  return (
    <Modal opened={opened} onClose={close} title="새 업무" closeButtonProps={{ 'aria-label': '닫기' }}>
      <TextInput label="제목" />
      <input type="date" aria-label="마감일" />
      <Button>취소</Button>
      <Button>만들기</Button>
    </Modal>
  );
}

function TaskPage() {
  return (
    <main>
      <h1>업무</h1>
      <button type="button">대화상자 밖 단추</button>
      <TaskDialog />
    </main>
  );
}

/** The page under the app's real root route — where the guard is installed. */
function renderDialogPage() {
  return renderRoute('/tasks', withRootRoute([{ path: '/tasks', element: <TaskPage /> }]));
}

/** Lets the timers queued so far run (two fresh 0 ms timers run after them) — the E2E `settled`. */
function settle(): Promise<void> {
  return new Promise((resolve) => {
    setTimeout(() => setTimeout(resolve, 0), 0);
  });
}

/**
 * A Tab (Shift+Tab with `shift`) from the focused element, handled as the browser handles it (see above): resolves
 * whether the keydown went through unprevented, in which case the focus was moved to `browserMovesTo`.
 */
function pressTab(browserMovesTo: HTMLElement | null, { shift = false } = {}): boolean {
  const init = { key: 'Tab', code: 'Tab', shiftKey: shift };
  const proceeded = fireEvent.keyDown(document.activeElement ?? document.body, init);
  if (proceeded) {
    browserMovesTo?.focus();
  }
  fireEvent.keyUp(document.activeElement ?? document.body, init);
  return proceeded;
}

async function openedDialog() {
  const dialog = await screen.findByRole('dialog', { name: '새 업무' });
  const controls = {
    dialog,
    close: screen.getByRole('button', { name: '닫기' }),
    title: screen.getByRole('textbox', { name: '제목' }),
    date: screen.getByLabelText('마감일'),
    cancel: screen.getByRole('button', { name: '취소' }),
    create: screen.getByRole('button', { name: '만들기' }),
    outside: screen.getByRole('button', { name: '대화상자 밖 단추', hidden: true }),
  };
  // The trap gives the dialog the focus in a timer of its own; start once that has happened and nothing is pending.
  await waitFor(() => expect(dialog).toContainElement(document.activeElement as HTMLElement));
  await settle();
  return controls;
}

/** The date input focused (as by a Tab into it), with nothing pending. */
async function onDate(date: HTMLElement): Promise<void> {
  act(() => date.focus());
  await settle();
  expect(date).toHaveFocus();
}

describe('the guard against the focus trap\'s stale re-check of a Tab out of a native date input (DEF-20261116-01)', () => {
  afterEach(() => {
    vi.restoreAllMocks();
  });

  it('Tab out of the date input, then a second Tab before the re-check: the focus stays where the second Tab put it', async () => {
    renderDialogPage();
    const { date, cancel, create } = await openedDialog();
    await onDate(date);

    expect(pressTab(cancel), 'the trap leaves the Tab out of the date input to the browser').toBe(true);
    expect(cancel).toHaveFocus();
    expect(pressTab(null), 'the trap moves the second Tab itself').toBe(false);
    expect(create).toHaveFocus();
    await settle();
    expect(create, 'the re-check of the first Tab did not take the focus back to "취소"').toHaveFocus();
  });

  it('Shift+Tab mirrored: out of the date input backwards, then a second Shift+Tab before the re-check', async () => {
    renderDialogPage();
    const { close, title, date } = await openedDialog();
    await onDate(date);

    expect(pressTab(title, { shift: true }), 'the trap leaves the Shift+Tab out of the date input to the browser').toBe(true);
    expect(title).toHaveFocus();
    expect(pressTab(null, { shift: true }), 'the trap moves the second Shift+Tab itself').toBe(false);
    expect(close).toHaveFocus();
    await settle();
    expect(close, 'the re-check of the first Shift+Tab did not take the focus back to "제목"').toHaveFocus();
  });

  it('a Tab out of the date input that the browser sent elsewhere, no second key: the re-check still brings the focus to the next control', async () => {
    renderDialogPage();
    const { date, cancel, outside } = await openedDialog();
    await onDate(date);

    expect(pressTab(outside), 'the trap leaves the Tab out of the date input to the browser').toBe(true);
    expect(outside).toHaveFocus();
    await settle();
    expect(cancel, "Mantine's re-check works as before: the control after the date input").toHaveFocus();
  });

  it('a Tab out of the date input that the browser sent to a later control inside the dialog, no second key: the re-check still stands', async () => {
    renderDialogPage();
    const { date, cancel, create } = await openedDialog();
    await onDate(date);

    expect(pressTab(create), 'the trap leaves the Tab out of the date input to the browser').toBe(true);
    expect(create).toHaveFocus();
    await settle();
    expect(cancel, 'no later Tab, so no race: the move inside the dialog is not put back over the re-check').toHaveFocus();
  });

  it('a Tab out of the date input sent out of the dialog, then a second Tab from outside before the re-check: nothing is put back outside the dialog', async () => {
    renderDialogPage();
    const { date, cancel, outside } = await openedDialog();
    await onDate(date);

    expect(pressTab(outside), 'the trap leaves the Tab out of the date input to the browser').toBe(true);
    expect(outside).toHaveFocus();
    expect(pressTab(null), 'the trap leaves a Tab from outside its dialog alone (and queues no re-check)').toBe(true);
    expect(outside, 'the modelled browser moves nothing: the focus is still outside the dialog').toHaveFocus();
    await settle();
    expect(cancel, 'the focus noted before the re-check was outside the dialog: the re-check is not undone').toHaveFocus();
  });

  it('a pointer press between the second Tab and the re-check: the guard leaves the re-check alone (Tab only)', async () => {
    renderDialogPage();
    const { date, cancel, create } = await openedDialog();
    await onDate(date);

    pressTab(cancel);
    pressTab(null);
    expect(create).toHaveFocus();
    fireEvent.pointerDown(create);
    await settle();
    expect(cancel, "the user's own press came after the Tab: Mantine's re-check is not undone").toHaveFocus();
  });

  it('the app unmounts while a re-check is pending: no listener and no timer of the guard is left behind', async () => {
    // The dialog in a React root of its own, so it (and its trap) outlives the app root that installs the guard.
    render(
      <AppProviders queryClient={createTestQueryClient()} env="test">
        <TaskPage />
      </AppProviders>,
    );
    const added = vi.spyOn(window, 'addEventListener');
    const removed = vi.spyOn(window, 'removeEventListener');
    const app = renderRoute('/', withRootRoute([{ path: '/', element: <p>빈 화면</p> }]));
    const { date, cancel, create } = await openedDialog();
    const listeners = added.mock.calls.filter(([type]) => type === 'keydown' || type === 'pointerdown');
    expect(listeners.length, 'the guard listens to keys and pointer presses on window').toBeGreaterThan(0);

    await onDate(date);
    pressTab(cancel);
    pressTab(null);
    await settle();
    expect(create, 'installed by the app root, the guard covers the dialog').toHaveFocus();

    await onDate(date);
    pressTab(cancel);
    pressTab(null);
    expect(create).toHaveFocus();
    app.unmount();
    for (const [type, listener, options] of listeners) {
      const capture = typeof options === 'boolean' ? options : (options?.capture ?? false);
      const match = removed.mock.calls.some(
        ([removedType, removedListener, removedOptions]) =>
          removedType === type &&
          removedListener === listener &&
          (typeof removedOptions === 'boolean' ? removedOptions : (removedOptions?.capture ?? false)) === capture,
      );
      expect(match, `the ${type} listener (capture ${String(capture)}) is removed`).toBe(true);
    }
    await settle();
    expect(cancel, 'no timer of the guard ran after the unmount: the re-check pending at the unmount kept its move').toHaveFocus();

    await onDate(date);
    pressTab(cancel);
    pressTab(null);
    await settle();
    expect(cancel, 'no listener of the guard is left: a new race is no longer undone').toHaveFocus();
  });
});
