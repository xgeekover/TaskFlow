import { act, screen, within } from '@testing-library/react';
import { userEvent } from '@testing-library/user-event';
import { afterEach, beforeEach, describe, expect, it } from 'vitest';

import { changeLanguage } from '@/i18n/i18n';
import koPages from '@/i18n/ko/pages.json';

import { installEmptyDashboard } from '../support/fake-dashboard';
import { installFakeApi } from '../support/fake-api';
import { PERSONAL_WORKSPACE, teamWorkspace } from '../support/fixtures';
import { renderRoute } from '../test-utils';

/**
 * NFR-102 (DEF-20261113-02): the signed-in shell (`AppLayout`) folds its main navigation behind the menu button below
 * 1280 px — tablets included — and keeps it open beside the content from 1280 px up. jsdom applies no media queries:
 * here `window.matchMedia` answers the width queries for a given window width (the setup's stub answers `false` to
 * every query); the shell's CSS (AppShell) is not applied either, so the menu button and `inert` show the state.
 */
const setupMatchMedia = window.matchMedia.bind(window);

type ChangeListener = (event: Pick<MediaQueryListEvent, 'matches' | 'media'>) => void;

/** The `change` listeners registered on the lists the stand-in handed out, each with its query. */
const changeListeners = new Map<ChangeListener, string>();
let currentWidth = 0;

function matchesAt(query: string, width: number): boolean {
  const toPx = (match: RegExpExecArray) => Number(match[1]) * (match[2] === 'em' || match[2] === 'rem' ? 16 : 1);
  const min = /\(min-width:\s*([\d.]+)(px|em|rem)\)/.exec(query);
  const max = /\(max-width:\s*([\d.]+)(px|em|rem)\)/.exec(query);
  return min ? width >= toPx(min) : max ? width <= toPx(max) : false;
}

function standInMatchMedia(query: string): MediaQueryList {
  return {
    matches: matchesAt(query, currentWidth),
    media: query,
    onchange: null,
    addListener: () => {},
    removeListener: () => {},
    addEventListener: (type: string, listener: unknown) => {
      if (type === 'change') changeListeners.set(listener as ChangeListener, query);
    },
    removeEventListener: (type: string, listener: unknown) => {
      if (type === 'change') changeListeners.delete(listener as ChangeListener);
    },
    dispatchEvent: () => false,
  };
}

/**
 * `window.matchMedia` answers the width queries for a window `width` px wide. Called again while the stand-in is in
 * place, the window changes its width the way a browser's does: every registered `change` listener whose query now
 * answers differently is called with the new answer (inside `act`).
 */
function windowWidth(width: number): void {
  const previous = currentWidth;
  currentWidth = width;
  if (window.matchMedia !== standInMatchMedia) {
    window.matchMedia = standInMatchMedia;
    return;
  }
  act(() => {
    for (const [listener, media] of [...changeListeners]) {
      const matches = matchesAt(media, width);
      if (matches !== matchesAt(media, previous)) listener({ matches, media });
    }
  });
}

async function signedInShell() {
  renderRoute('/');
  await screen.findByRole('heading', { level: 1, name: koPages.dashboard.title });
  return {
    banner: screen.getByRole('banner'),
    navigation: screen.getByRole('navigation', { name: '주 메뉴', hidden: true }),
  };
}

describe('AppLayout: the main navigation folds below 1280 px (NFR-102)', () => {
  beforeEach(async () => {
    await changeLanguage('ko');
    installEmptyDashboard(installFakeApi({ workspaces: [PERSONAL_WORKSPACE, teamWorkspace()] }));
  });

  afterEach(() => {
    window.matchMedia = setupMatchMedia;
    changeListeners.clear();
  });

  it.each([1024, 1279])(
    '%i px: folded behind the menu button, which opens it; following a link folds it again',
    async (width) => {
      windowWidth(width);
      const user = userEvent.setup();
      const { banner, navigation } = await signedInShell();

      const open = within(banner).getByRole('button', { name: '메뉴 열기' });
      expect(open).toHaveAttribute('aria-expanded', 'false');
      expect(open).toHaveAttribute('aria-controls', navigation.id);
      expect(navigation).toHaveAttribute('inert');

      await user.click(open);
      expect(within(banner).getByRole('button', { name: '메뉴 닫기' })).toHaveAttribute('aria-expanded', 'true');
      expect(navigation).not.toHaveAttribute('inert');

      await user.click(within(navigation).getByRole('link', { name: '내 업무' }));
      await screen.findByRole('heading', { level: 1, name: koPages.myTasks.title });
      expect(within(banner).getByRole('button', { name: '메뉴 열기' })).toHaveAttribute('aria-expanded', 'false');
      expect(navigation).toHaveAttribute('inert');
    },
  );

  it.each([1280, 1440])('%i px: open beside the content, no menu button', async (width) => {
    windowWidth(width);
    const { banner, navigation } = await signedInShell();

    expect(within(banner).queryByRole('button', { name: '메뉴 열기' })).not.toBeInTheDocument();
    expect(navigation).not.toHaveAttribute('inert');
    expect(within(navigation).getByRole('link', { name: '내 업무' })).toBeInTheDocument();
  });

  // R1 of the cycle-2 review: a menu opened below 1280 px does not survive the wide layout. The CSS side of 1280 px
  // (the column beside the content, not a full-width layer) shows only in the browser: e2e/p8-viewports.spec.ts.
  it('1024 → 1280 → 1024 px with the menu open: no menu button and not inert at 1280 px, folded again at 1024 px', async () => {
    windowWidth(1024);
    const user = userEvent.setup();
    const { banner, navigation } = await signedInShell();

    await user.click(within(banner).getByRole('button', { name: '메뉴 열기' }));
    expect(within(banner).getByRole('button', { name: '메뉴 닫기' })).toHaveAttribute('aria-expanded', 'true');

    windowWidth(1280);
    expect(within(banner).queryByRole('button', { name: '메뉴 열기' })).not.toBeInTheDocument();
    expect(within(banner).queryByRole('button', { name: '메뉴 닫기' })).not.toBeInTheDocument();
    expect(navigation).not.toHaveAttribute('inert');

    windowWidth(1024);
    expect(within(banner).getByRole('button', { name: '메뉴 열기' })).toHaveAttribute('aria-expanded', 'false');
    expect(navigation).toHaveAttribute('inert');
  });
});
