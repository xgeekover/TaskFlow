import { useEffect, useLayoutEffect, useRef } from 'react';
import { useLocation } from 'react-router';

/**
 * How long a new page may take to show its title — its module is already there (the router commits the address after
 * the lazy route arrived), so this is its data — before the focus is left where it is.
 */
export const ROUTE_FOCUS_WAIT_MS = 10_000;

/**
 * The page's title: the first h1 of the main content (`main` — both layouts and the error screens have one). Only a
 * document without any `main` falls back to its first h1, so a stray h1 elsewhere never stands in for a title that
 * is still on its way.
 */
function pageTitle(): HTMLElement | null {
  const title = document.querySelector('main')
    ? document.querySelector<HTMLElement>('main h1')
    : document.querySelector<HTMLElement>('h1');
  return title?.textContent?.trim() ? title : null;
}

/**
 * The user's own input while a title is awaited: a key or a pointer pressed. It counts as the user's move only when the
 * focus is somewhere else after it than where it was at the press (see `focusTaken` and the effect below).
 */
const USER_INPUT = ['keydown', 'pointerdown'] as const;

/**
 * Whether something already holds the focus on purpose, so the title must not take it:
 * - it sits in an open dialog;
 * - it has moved since the page changed (`start` — where it was then) into the content (`main`, not `main` itself):
 *   the new page focused a control there (`autoFocus`, a ref), or the user did;
 * - it has moved since the page changed to an element outside `main` (the header, the navigation …) and the user
 *   moved it (`userMoved`): a key or a pointer pressed while the page was loading, after which the focus was no longer
 *   where it had been at the press. A press that moves no focus (a bare Shift or Ctrl — screen reader users press Ctrl
 *   to stop the speech —, a scroll key) is not a move, and a move without a press is a script's — a library giving the
 *   focus back (Mantine's `Menu` returns it to the menu button 10 ms after closing, `returnFocus`): in both cases the
 *   title takes the focus.
 * The followed link that is still on screen and still focused (it survived the change, e.g. the same page with new
 * params) has not moved: the title takes the focus from it.
 */
function focusTaken(start: Element | null, userMoved: boolean): boolean {
  const focused = document.activeElement;
  if (!(focused instanceof HTMLElement) || focused === document.body) {
    return false;
  }
  if (focused.closest('[role="dialog"], [aria-modal="true"]') !== null) {
    return true;
  }
  if (focused === start || focused.tagName === 'MAIN') {
    return false;
  }
  return focused.closest('main') !== null || userMoved;
}

interface Title {
  element: HTMLElement;
  text: string;
}

/**
 * NFR-083 (DEF-20261113-05): after a change of page the focus moves to the new page's title (its h1, made focusable
 * with `tabindex="-1"`), so keyboard and screen reader users carry on from the top of the new page instead of the link
 * they followed. Only the focus moves — no live region besides, so the title is read out once. The rules:
 * - **not on the first load** — the skip link stays the first Tab stop (K-7, K-8). Redirects before the first page has
 *   shown its title (signed out → sign-in, `/projects` → its workspace's list) still belong to the first load;
 * - **only when the path changes**: a change of the query or hash alone (filters, paging, `?tab=` — D-075 keeps the
 *   screen's state in the address) keeps the focus where it is;
 * - **a different title**: when the page's h1 stays the same element with the same text (another view under the same
 *   title), the focus stays on the tab or link that was used;
 * - back and forward to another page count like following a link;
 * - the title may appear only after the page's data has arrived: it is waited for (at most {@link ROUTE_FOCUS_WAIT_MS});
 * - focus that sits in a dialog, or that has moved since the page changed into the content (the new page or the user
 *   put it there), is left alone; so is focus the user moved elsewhere (header, navigation) with a key or a pointer
 *   while the title was awaited. A script's move outside the content — a library's focus return, e.g. Mantine's menu
 *   giving the focus back to its button after an item was followed — does not count, nor does a press that moved no
 *   focus, nor the followed link itself, still focused (see `focusTaken`). A dialog's own focus handling (trap,
 *   return to its trigger) is untouched.
 * The h1 shows the focus ring when the browser shows it (`:focus-visible` — after a keyboard action; `app/global.css`).
 * Error screens show inside the root route (the route error boundary is its pathless child — `routes.tsx`), so these
 * rules hold for them too.
 *
 * Under `<StrictMode>` (`main.tsx` — the dev server and the E2E run development React) the effect of the first page
 * runs twice on mount; the second run finds `settled` already true and its own title as the previous one, so it is the
 * same-title rule that keeps the first load from focusing the h1 there.
 *
 * The key and pointer listeners (capture phase, on `document`) live only while a title is awaited: added with the
 * observer, removed by `stop` — when the title came, the wait ran out or the effect is cleaned up (the next path, an
 * unmount, StrictMode's double run).
 */
export function useRouteFocus(): void {
  const { pathname } = useLocation();
  /** The title of the page on screen, once it has been seen. */
  const shown = useRef<Title | null>(null);
  /** False until the first page has shown its title (or the wait for it ran out). */
  const settled = useRef(false);
  /** Where the focus was when the path last changed (see `focusTaken`). */
  const start = useRef<Element | null>(null);

  // The cleanup runs when the path changes, in the commit's mutation phase: before any `autoFocus`, layout effect or
  // effect of the new page can move the focus (the effect below runs after the new page's own effects).
  useLayoutEffect(
    () => () => {
      start.current = document.activeElement;
    },
    [pathname],
  );

  useEffect(() => {
    const moveFocus = settled.current;
    const previous = shown.current;
    let observer: MutationObserver | undefined;
    let timer: number | undefined;
    /**
     * Where the focus was at the user's last key or pointer press while the title is awaited (`undefined` — none yet;
     * the listeners run in the capture phase on `document`, before the press's own focus change).
     */
    let focusAtPress: Element | null | undefined;
    /**
     * Whether the focus has moved after one of those presses — the user moved it. Checked at the next press and when
     * the title comes, so a move that follows its press later (a menu opened by Enter or a click on its already
     * focused button, which focuses its first item from a timer) counts too, and a press after which the focus stays
     * (Shift, Ctrl) does not.
     */
    let userMoved = false;
    const noteMove = () => {
      if (focusAtPress !== undefined && document.activeElement !== focusAtPress) {
        userMoved = true;
      }
    };
    const noteUserInput = () => {
      noteMove();
      focusAtPress = document.activeElement;
    };
    const stop = () => {
      observer?.disconnect();
      window.clearTimeout(timer);
      for (const type of USER_INPUT) {
        document.removeEventListener(type, noteUserInput, true);
      }
    };

    const arrived = (): boolean => {
      const element = pageTitle();
      if (!element) {
        return false;
      }
      stop();
      const text = element.textContent?.trim() ?? '';
      settled.current = true;
      shown.current = { element, text };
      const sameTitle = previous !== null && previous.element === element && previous.text === text;
      noteMove();
      if (moveFocus && !sameTitle && !focusTaken(start.current, userMoved)) {
        if (!element.hasAttribute('tabindex')) {
          element.setAttribute('tabindex', '-1');
        }
        element.focus();
      }
      return true;
    };

    if (!arrived()) {
      for (const type of USER_INPUT) {
        document.addEventListener(type, noteUserInput, true);
      }
      observer = new MutationObserver(() => {
        arrived();
      });
      observer.observe(document.body, { childList: true, subtree: true, characterData: true });
      timer = window.setTimeout(() => {
        stop();
        settled.current = true;
      }, ROUTE_FOCUS_WAIT_MS);
    }
    return stop;
  }, [pathname]);
}
