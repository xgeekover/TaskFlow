/**
 * A capture-only mouse cursor for the README GIFs (README-01): headless Chromium draws no pointer, so the capture spec
 * injects a small arrow that follows the real mouse events Playwright sends (`pointer-events: none`, outside the app's
 * root, so it never takes a click) and a short ring on every press. It is added to the page by the capture specs only
 * (`page.addInitScript`) — the app's code knows nothing of it. The position survives navigations in sessionStorage.
 *
 * {@link glide} moves the mouse in steps so motion looks natural; {@link clickOn} and {@link typeInto} build on it.
 */
import type { Locator, Page } from '@playwright/test';

const CURSOR_SCRIPT = `(() => {
  if (window.__readmeCursor) return;
  window.__readmeCursor = true;
  const KEY = 'readme-capture-cursor';
  let saved = null;
  try { saved = JSON.parse(sessionStorage.getItem(KEY) || 'null'); } catch { saved = null; }
  let x = saved ? saved.x : -40;
  let y = saved ? saved.y : -40;
  const arrow = document.createElement('div');
  arrow.setAttribute('aria-hidden', 'true');
  arrow.style.cssText = 'position:fixed;left:0;top:0;width:24px;height:24px;pointer-events:none;z-index:2147483647;' +
    'filter:drop-shadow(0 1px 2px rgba(0,0,0,.55));will-change:transform';
  arrow.innerHTML = '<svg width="24" height="24" viewBox="0 0 24 24" xmlns="http://www.w3.org/2000/svg">' +
    '<path d="M3 2 L3 19 L7.6 14.6 L10.7 21.4 L13.9 20 L10.9 13.4 L17.4 13.4 Z" fill="#ffffff" stroke="#111111" ' +
    'stroke-width="1.6" stroke-linejoin="round"/></svg>';
  const ring = document.createElement('div');
  ring.setAttribute('aria-hidden', 'true');
  ring.style.cssText = 'position:fixed;left:-18px;top:-18px;width:36px;height:36px;border-radius:50%;box-sizing:border-box;' +
    'border:3px solid #fab005;pointer-events:none;z-index:2147483646;opacity:0';
  const place = () => { arrow.style.transform = 'translate(' + (x - 3) + 'px,' + (y - 2) + 'px)'; };
  const mount = () => { document.documentElement.append(ring, arrow); place(); };
  if (document.documentElement) mount(); else document.addEventListener('DOMContentLoaded', mount);
  addEventListener('mousemove', (event) => {
    x = event.clientX; y = event.clientY; place();
    try { sessionStorage.setItem(KEY, JSON.stringify({ x, y })); } catch { /* storage full or blocked */ }
  }, { capture: true, passive: true });
  addEventListener('mousedown', (event) => {
    ring.style.translate = event.clientX + 'px ' + event.clientY + 'px';
    ring.animate([{ opacity: 1, scale: '0.35' }, { opacity: 0, scale: '1.25' }], { duration: 500, easing: 'ease-out' });
  }, { capture: true, passive: true });
})();`;

/** Adds the cursor to every document the page loads from now on (call before the first `goto`). */
export async function installCursor(page: Page): Promise<void> {
  await page.addInitScript(CURSOR_SCRIPT);
}

export interface Point {
  x: number;
  y: number;
}

let last: Point = { x: 640, y: 400 };

async function centreOf(target: Locator): Promise<Point> {
  await target.scrollIntoViewIfNeeded();
  const box = await target.boundingBox();
  if (!box) {
    throw new Error('the target has no box (hidden?)');
  }
  return { x: Math.round(box.x + box.width / 2), y: Math.round(box.y + box.height / 2) };
}

/** Moves the mouse to the target (its centre) in steps — about one step per 12 px, 8 to 40 steps. */
export async function glide(page: Page, target: Locator | Point): Promise<Point> {
  const to = 'x' in target ? target : await centreOf(target);
  const distance = Math.hypot(to.x - last.x, to.y - last.y);
  await page.mouse.move(to.x, to.y, { steps: Math.min(40, Math.max(8, Math.round(distance / 12))) });
  last = to;
  return to;
}

/** Places the mouse without motion (before a recording starts) — the cursor appears there. */
export async function placeMouse(page: Page, point: Point): Promise<void> {
  await page.mouse.move(point.x, point.y);
  last = point;
}

/** Glides to the target, pauses, clicks it (Playwright's actionability checks included). */
export async function clickOn(page: Page, target: Locator, pause = 180): Promise<void> {
  await glide(page, target);
  await page.waitForTimeout(pause);
  await target.click();
}

/** Clicks into a field and types into it key by key, visibly. */
export async function typeInto(page: Page, field: Locator, text: string, delay = 45): Promise<void> {
  await clickOn(page, field);
  await field.pressSequentially(text, { delay });
}

/** A pause the viewer can read the screen in. */
export async function beat(page: Page, ms = 900): Promise<void> {
  await page.waitForTimeout(ms);
}

const KEY_BADGE_ID = 'readme-capture-keys';

/**
 * Shows the keys a scene presses as a small badge at the bottom of the screen for `ms` (a GIF has no keyboard to look
 * at). Capture-only like the cursor: `pointer-events: none`, outside the app's root, removed when its time is up.
 */
export async function showKeys(page: Page, label: string, ms = 1600): Promise<void> {
  await page.evaluate(`(() => {
    const id = ${JSON.stringify(KEY_BADGE_ID)};
    document.getElementById(id)?.remove();
    const badge = document.createElement('div');
    badge.id = id;
    badge.setAttribute('aria-hidden', 'true');
    badge.textContent = ${JSON.stringify(label)};
    badge.style.cssText = 'position:fixed;left:50%;bottom:28px;transform:translateX(-50%);padding:8px 16px;' +
      'border-radius:8px;border:2px solid #fab005;background:#1f1f1f;color:#ffffff;font:600 18px/1.2 system-ui,sans-serif;' +
      'letter-spacing:.02em;pointer-events:none;z-index:2147483645';
    document.documentElement.append(badge);
    setTimeout(() => badge.remove(), ${Math.round(ms)});
  })()`);
}
