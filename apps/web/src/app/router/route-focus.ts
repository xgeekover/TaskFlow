import { useEffect, useRef } from 'react';
import { useLocation } from 'react-router';

/**
 * How long a new page may take to show its title — its module is already there (the router commits the address after
 * the lazy route arrived), so this is its data — before the focus is left where it is.
 */
export const ROUTE_FOCUS_WAIT_MS = 10_000;

/** The page's title: the first h1 of the main content (both layouts' `main`), else of the document (error screens). */
function pageTitle(): HTMLElement | null {
  const title = document.querySelector<HTMLElement>('main h1') ?? document.querySelector<HTMLElement>('h1');
  return title?.textContent?.trim() ? title : null;
}

/**
 * Whether something already holds the focus on purpose, so the title must not take it: a control inside the new page's
 * content (the page focused it, or the user tabbed there while the page was loading) or inside an open dialog.
 */
function focusTaken(): boolean {
  const focused = document.activeElement;
  if (!(focused instanceof HTMLElement) || focused === document.body) {
    return false;
  }
  const main = focused.closest('main');
  return (main !== null && main !== focused) || focused.closest('[role="dialog"], [aria-modal="true"]') !== null;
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
 * - focus that the new page or the user has put into the content meanwhile, or that sits in a dialog, is left alone —
 *   a dialog's own focus handling (trap, return to its trigger) is untouched.
 * The h1 shows the focus ring when the browser shows it (`:focus-visible` — after a keyboard action; `app/global.css`).
 */
export function useRouteFocus(): void {
  const { pathname } = useLocation();
  /** The title of the page on screen, once it has been seen. */
  const shown = useRef<Title | null>(null);
  /** False until the first page has shown its title (or the wait for it ran out). */
  const settled = useRef(false);

  useEffect(() => {
    const moveFocus = settled.current;
    const previous = shown.current;
    let observer: MutationObserver | undefined;
    let timer: number | undefined;
    const stop = () => {
      observer?.disconnect();
      window.clearTimeout(timer);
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
      if (moveFocus && !sameTitle && !focusTaken()) {
        if (!element.hasAttribute('tabindex')) {
          element.setAttribute('tabindex', '-1');
        }
        element.focus();
      }
      return true;
    };

    if (!arrived()) {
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
