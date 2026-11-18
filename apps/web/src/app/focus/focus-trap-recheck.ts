import { useEffect } from 'react';

/**
 * The content of a Mantine modal (`ModalBase` — Modal, Drawer), open or still in its exit transition: Mantine puts
 * its focus trap on this element, and the trap is on only while the modal is open (see the module comment).
 */
const MODAL = '[role="dialog"][aria-modal="true"]';

/** Keys that move no focus by themselves — the Shift of a Shift+Tab goes down (and may repeat) before its Tab. */
const MODIFIER_KEYS = new Set(['Shift', 'Control', 'Alt', 'AltGraph', 'Meta', 'CapsLock', 'Fn', 'FnLock', 'OS']);

/**
 * A Tab inside a modal element (`MODAL`). If it reaches `window` unprevented, then in an open modal the trap let it
 * through to the browser and re-checks it in a 0 ms timer; in a modal in its exit transition no re-check was queued.
 */
interface Recheck {
  event: KeyboardEvent;
  /** The modal element the Tab was pressed in — open, or in its exit transition (`MODAL`). */
  dialog: Element;
  /** `waiting` until the timer queued right before the trap's re-check ran, then `running` until the one right after. */
  phase: 'waiting' | 'running';
  /** Tab / Shift+Tab presses that came after this Tab, before its re-check ran. */
  laterTabs: number;
  /** Any other key (not a modifier) or a pointer press after this Tab — the user's own move, never undone. */
  otherInput: boolean;
  /** Where the focus was right before the re-check ran: where the later Tabs put it. */
  before: Element | null;
  timers: number[];
}

/**
 * DEF-20261116-01 (testing-strategy §11): Mantine 9.7.3's focus trap (`@mantine/hooks` `use-focus-trap`, a keydown
 * listener on `document` in the bubble phase calling `scopeTab`) does not prevent a Tab or Shift+Tab whose active
 * element has native tab stops (an `input` of type date, time, datetime-local, month or week; audio, video …). It lets
 * the browser move the focus and queues a 0 ms timer that, if the focus is then neither on that element nor on the
 * next one in the trap's order (`candidates[0]`), moves it there. A second Tab handled before that timer (a busy page,
 * a quick user) is undone by it: the focus goes back one stop, and the Enter meant for "Create" reaches "Cancel" — the
 * typed form is lost (the gate failures of Phase 8 waves 11 and 12; forced in the E2E test `DEF-20261116-01 the
 * new-task dialog …`). Upstream (9.8.1) has the same code; this guard is the app's side of it, for every Mantine modal
 * (task, schedule, project, milestone and custom-field dates) without touching the dialogs or Mantine.
 *
 * How: for a Tab inside a modal element (`MODAL` — an open modal, or one in its exit transition), a 0 ms timer is
 * queued in the capture phase on `window` — before the trap's listener queues its re-check — and, when the Tab reached
 * `window` unprevented (in an open modal: the trap let it through and queued that re-check; a modal in its exit
 * transition: see below), a second one in the bubble phase — after it. Timers of the same delay run in the order they
 * were queued, so the two bracket the re-check: the first notes where the focus is, the second sees whether the
 * re-check moved it. It is put back on the noted element only when
 * - at least one Tab / Shift+Tab came after the Tab that queued the re-check, before the re-check ran (the race), and
 * - no other key (modifiers aside) or pointer press came after that Tab — nor any input at all inside the bracket, so
 *   the noted element is still where the user's keys left the focus — and
 * - the noted element is still connected, not disabled, and inside the same modal element, which is still connected
 *   and still matches `MODAL` (a modal in its exit transition still does, so a closing modal is accepted too). The
 *   `:disabled` check is a defence: `focus()` on a disabled control does nothing (jsdom: the P8-FIX-F6 probe, run;
 *   browsers: the HTML focusable-area rules, not run), so leaving it out changes nothing about where the focus ends
 *   (the probe: `focus()` is reached and the focus stays).
 * Without a later Tab the re-check stands, as Mantine meant it (a Tab that the browser sent elsewhere — out of the trap
 * — is still brought to the next control). The put-back works whatever the later Tab was (a Tab the trap moved itself,
 * or another Tab the browser moved), and the guard needs no list of the native-tab-stop types: a Tab inside an open
 * modal that reaches `window` unprevented is one the trap let through. A modal in its exit transition is the exception
 * (code reading, Mantine 9.7.3): `ModalBaseContent` (`@mantine/core`) gives its `FocusTrap` `active = opened &&
 * trapFocus`, and `use-focus-trap` (`@mantine/hooks`) removes its keydown listener on `document` in its effect's
 * cleanup once `active` turns false, while `Transition` keeps the content (`role="dialog"`, `aria-modal`) rendered
 * until its status is `exited`. A Tab there reaches `window` unprevented although no re-check was queued, and the
 * guard brackets it all the same. That is harmless: with no re-check to undo, the put-back can act only through the
 * second limit below (a move between the two timers that came from elsewhere).
 *
 * Nothing is prevented, stopped or delayed: the listeners only read the key and the focus, and no other key and no
 * page outside a modal is touched. The listeners and pending timers go when the app unmounts (the hook lives in
 * `RootLayout`); the timers of a dialog that closes run once, 0 ms later, and find nothing to do once the dialog is
 * gone (during its exit transition it still counts, see above). Mantine's own return of the focus when a modal closes
 * is a separate 10 ms timer (`@mantine/hooks` `use-focus-return`, code reading): queued when `opened` turns false,
 * cleared by a Tab keydown on `document`, and acting only if the focus is then on nothing, on `body` or still on the
 * element that had it at the close.
 *
 * The limits:
 * - The put-back runs in the timer right after the re-check, so for that one timer turn the focus is where the
 *   re-check moved it. A key handled in between (Chromium may run input before the next timer) is the user's own move
 *   and turns the guard off for that re-check — then the focus stays where Mantine left it, as without the guard.
 * - The put-back undoes any focus move between its two timers, not only the re-check's: it puts the focus back where
 *   it was when the first timer ran. A move in that window that comes from no key or pointer press — a timer queued by
 *   another listener between the capture phase on `window` and the trap's listener in the same Tab, a React scheduler
 *   task, a fetch callback — is undone too. One such move is known in the app today (code reading, reviews c1 and c2
 *   of P8-FIX-F6 — not run): a form modal with a date input is submitted (Enter or a click), and while the request is
 *   in flight the user Tabs out of a date input and Tabs again (the race). If the error response is handled between
 *   the two timers, the focus it sets is undone. That focus comes from one of three effects: `applyServerErrors` →
 *   react-hook-form `setError(…, { shouldFocus })`, called from the mutation's `onError` (TaskFormModal,
 *   MilestoneFormModal, CreateProjectModal) or from the error callback ScheduleDialog passes to `onSave`; the
 *   `groupError` effect of `CustomFieldInputs` (in TaskFormModal); or, for an error the form shows as a whole rather
 *   than at a field (a network failure, a 5xx, a code without a field), the `focusOnShow` effect of `ErrorAlert`
 *   (`ref.current?.focus()` in a `useEffect`). The four modals with a native date input — TaskFormModal,
 *   MilestoneFormModal, CreateProjectModal, ScheduleDialog — all render that alert with `focusOnShow` (each checked in
 *   the code, P8-FIX-F7). The focus goes back to where the Tabs put it instead of the first field with an error, the
 *   custom-field group's error message or the form's error alert. Unlikely (it needs the race plus the response inside
 *   one timer turn); small impact (no typed data is lost, the error messages are shown).
 *
 * Where the guard stands down: a listener that runs after the trap's and before the guard's bubble-phase listener on
 * `window` and either prevents the Tab (`preventDefault()` in a bubble listener on `document` added after the trap's,
 * or in a bubble listener on `window` added before `RootLayout`'s), or stops it before the guard's listener sees it
 * (`stopPropagation()` in a bubble listener on `document` added after the trap's, `stopImmediatePropagation()` in a
 * bubble listener on `window` added before `RootLayout`'s — `stopPropagation()` there does not stop the guard, same
 * target), leaves Mantine's re-check queued but no put-back. The result is Mantine's behaviour, never a wrong move;
 * nothing in the app does this today (code reading, review R3 of P8-FIX-F5).
 */
export function useFocusTrapRecheckGuard(): void {
  useEffect(() => {
    /** The re-checks queued by the trap that have not run yet (their second timer is pending). */
    const pending = new Set<Recheck>();
    /** The Tab being dispatched, between its capture-phase and bubble-phase listener. */
    let dispatched: Recheck | undefined;

    const forget = (recheck: Recheck) => {
      pending.delete(recheck);
      for (const timer of recheck.timers) {
        window.clearTimeout(timer);
      }
    };

    const putBack = (recheck: Recheck) => {
      pending.delete(recheck);
      const { before, dialog } = recheck;
      if (recheck.phase !== 'running' || recheck.laterTabs === 0 || recheck.otherInput) {
        return;
      }
      if (!(before instanceof HTMLElement) || before === document.activeElement || !before.isConnected) {
        return;
      }
      if (!dialog.isConnected || !dialog.matches(MODAL) || !dialog.contains(before) || before.matches(':disabled')) {
        return;
      }
      before.focus();
    };

    /** Every key and pointer press, before anything else sees it (capture phase on `window`). */
    const noteInput = (event: KeyboardEvent | PointerEvent) => {
      const key = event instanceof KeyboardEvent ? event.key : undefined;
      if (key !== undefined && MODIFIER_KEYS.has(key)) {
        return;
      }
      for (const recheck of pending) {
        if (key === 'Tab' && recheck.phase === 'waiting') {
          recheck.laterTabs += 1;
        } else {
          recheck.otherInput = true;
        }
      }
      if (key !== 'Tab') {
        return;
      }
      const dialog = document.activeElement?.closest(MODAL);
      if (!dialog) {
        return;
      }
      const recheck: Recheck = {
        event: event as KeyboardEvent,
        dialog,
        phase: 'waiting',
        laterTabs: 0,
        otherInput: false,
        before: null,
        timers: [],
      };
      // Queued before the trap's listener queues its re-check, so it runs right before that re-check.
      recheck.timers.push(
        window.setTimeout(() => {
          recheck.phase = 'running';
          recheck.before = document.activeElement;
        }, 0),
      );
      dispatched = recheck;
    };

    /** The same Tab, after the trap's listener on `document` has seen it (bubble phase on `window`). */
    const noteTab = (event: KeyboardEvent) => {
      const recheck = dispatched;
      if (recheck?.event !== event) {
        return;
      }
      dispatched = undefined;
      if (event.defaultPrevented) {
        // The trap (or the control) moved the focus itself: no re-check was queued.
        forget(recheck);
        return;
      }
      pending.add(recheck);
      // Queued after the trap's re-check, so it runs right after it.
      recheck.timers.push(window.setTimeout(() => putBack(recheck), 0));
    };

    window.addEventListener('keydown', noteInput, true);
    window.addEventListener('pointerdown', noteInput, true);
    window.addEventListener('keydown', noteTab);
    return () => {
      window.removeEventListener('keydown', noteInput, true);
      window.removeEventListener('pointerdown', noteInput, true);
      window.removeEventListener('keydown', noteTab);
      for (const recheck of [...pending, ...(dispatched ? [dispatched] : [])]) {
        forget(recheck);
      }
      dispatched = undefined;
    };
  }, []);
}
