import { Button, Modal, TextInput } from '@mantine/core';
import { useDisclosure } from '@mantine/hooks';
import { act, screen, waitFor, within } from '@testing-library/react';
import { userEvent } from '@testing-library/user-event';
import { useState } from 'react';
import type { RouteObject } from 'react-router';
import { afterEach, beforeEach, describe, expect, it } from 'vitest';

import { AppLayout } from '@/app/layouts/AppLayout';
import { changeLanguage } from '@/i18n/i18n';
import koCommon from '@/i18n/ko/common.json';
import koPages from '@/i18n/ko/pages.json';
import koWorkspace from '@/i18n/ko/workspace.json';

import { installEmptyDashboard } from '../support/fake-dashboard';
import { installFakeApi } from '../support/fake-api';
import { PERSONAL_WORKSPACE, teamWorkspace } from '../support/fixtures';
import { renderRoute, withRootRoute } from '../test-utils';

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

const SHELL_TEST_TITLE = '셸 시험 페이지';
const DIALOG_TITLE = '시험 대화 상자';

/**
 * A page inside the real shell with what the app's pages hold behind an open navigation layer: an expanded disclosure
 * button (`aria-expanded` without `aria-haspopup`, like the field-options or milestone-tasks toggles) and a button that
 * opens a Mantine `Modal` (`role="dialog"`).
 */
function ShellTestPage() {
  const [detailsShown, setDetailsShown] = useState(true);
  const [dialogOpened, dialog] = useDisclosure(false);
  return (
    <>
      <h1>{SHELL_TEST_TITLE}</h1>
      <button
        type="button"
        aria-expanded={detailsShown}
        aria-controls="shell-test-details"
        onClick={() => setDetailsShown((shown) => !shown)}
      >
        세부 사항
      </button>
      {detailsShown ? <p id="shell-test-details">세부 사항 내용</p> : null}
      <Button onClick={dialog.open}>대화 상자 열기</Button>
      <Modal opened={dialogOpened} onClose={dialog.close} title={DIALOG_TITLE}>
        <TextInput label="이름" data-autofocus />
      </Modal>
    </>
  );
}

const shellTestRoutes: RouteObject[] = withRootRoute([
  { Component: AppLayout, children: [{ path: 'shell-test', Component: ShellTestPage }] },
]);

async function signedInShell(path = '/', title = koPages.dashboard.title, routes?: RouteObject[]) {
  renderRoute(path, routes);
  await screen.findByRole('heading', { level: 1, name: title });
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

  // F1 of P8-FIX-F4 (R2 of the F2 cycle-3 review): the focus at the fold threshold is never dropped to `body`, and
  // Escape closes the opened navigation layer below it. The browser side (Chromium) is e2e/p8-viewports.spec.ts.
  describe('the focus at the 1280 px threshold and Escape for the opened layer (P8-FIX-F4)', () => {
    it.each([
      { menu: 'opened', path: '/', title: koPages.dashboard.title, current: '대시보드' },
      { menu: 'folded', path: '/my-tasks', title: koPages.myTasks.title, current: '내 업무' },
    ])(
      '1024 → 1280 px with the focus on the menu button ($menu): the focus goes to the link of the current page',
      async ({ menu, path, title, current }) => {
        windowWidth(1024);
        const user = userEvent.setup();
        const { banner, navigation } = await signedInShell(path, title);
        const open = within(banner).getByRole('button', { name: '메뉴 열기' });
        if (menu === 'opened') {
          await user.click(open);
        } else {
          act(() => open.focus());
        }
        expect(within(banner).getByRole('button', { name: /메뉴 (열기|닫기)/ })).toHaveFocus();

        windowWidth(1280);
        expect(within(banner).queryByRole('button', { name: /메뉴 (열기|닫기)/ })).not.toBeInTheDocument();
        expect(within(navigation).getByRole('link', { name: current })).toHaveFocus();
      },
    );

    it('1280 → 1024 px with the focus on a navigation link: the focus goes to the menu button (the link is inert)', async () => {
      windowWidth(1280);
      const { banner, navigation } = await signedInShell();
      const link = within(navigation).getByRole('link', { name: '내 업무' });
      act(() => link.focus());
      expect(link).toHaveFocus();

      windowWidth(1024);
      expect(navigation).toHaveAttribute('inert');
      expect(within(banner).getByRole('button', { name: '메뉴 열기' })).toHaveFocus();
    });

    it('the focus elsewhere stays where it is across the threshold (1024 → 1280 → 1024 px)', async () => {
      windowWidth(1024);
      const { banner } = await signedInShell();
      const appName = within(banner).getByRole('link', { name: koCommon.appName });
      act(() => appName.focus());

      windowWidth(1280);
      expect(appName).toHaveFocus();
      windowWidth(1024);
      expect(appName).toHaveFocus();
    });

    it.each(['the menu button', 'a navigation link'])(
      '1024 px, layer open, focus on %s: Escape folds the navigation and puts the focus on the menu button',
      async (focusOn) => {
        windowWidth(1024);
        const user = userEvent.setup();
        const { banner, navigation } = await signedInShell();
        await user.click(within(banner).getByRole('button', { name: '메뉴 열기' }));
        if (focusOn === 'a navigation link') {
          act(() => within(navigation).getByRole('link', { name: '내 업무' }).focus());
        }

        await user.keyboard('{Escape}');
        const open = within(banner).getByRole('button', { name: '메뉴 열기' });
        expect(open).toHaveAttribute('aria-expanded', 'false');
        expect(navigation).toHaveAttribute('inert');
        expect(open).toHaveFocus();
      },
    );

    it('Escape with the layer closed (1024 px) or at 1280 px does nothing', async () => {
      windowWidth(1024);
      const user = userEvent.setup();
      const { banner, navigation } = await signedInShell();
      const open = within(banner).getByRole('button', { name: '메뉴 열기' });
      act(() => open.focus());
      await user.keyboard('{Escape}');
      expect(open).toHaveAttribute('aria-expanded', 'false');
      expect(open).toHaveFocus();
      expect(navigation).toHaveAttribute('inert');

      windowWidth(1280);
      const link = within(navigation).getByRole('link', { name: '내 업무' });
      act(() => link.focus());
      await user.keyboard('{Escape}');
      expect(link).toHaveFocus();
      expect(navigation).not.toHaveAttribute('inert');
    });

    it('1024 px, layer open: Escape in the user menu or in the workspace list closes only that popup', async () => {
      windowWidth(1024);
      const user = userEvent.setup();
      const { banner, navigation } = await signedInShell();
      await user.click(within(banner).getByRole('button', { name: '메뉴 열기' }));
      const close = within(banner).getByRole('button', { name: '메뉴 닫기' });

      await user.click(within(banner).getByRole('button', { name: koCommon.header.userMenu }));
      await screen.findByRole('menu');
      await user.keyboard('{Escape}');
      await waitFor(() => expect(screen.queryByRole('menu')).not.toBeInTheDocument());
      expect(close).toHaveAttribute('aria-expanded', 'true');
      expect(navigation).not.toHaveAttribute('inert');

      await user.click(within(navigation).getByRole('combobox', { name: koWorkspace.switcher.label }));
      await screen.findByRole('listbox');
      await user.keyboard('{Escape}');
      await waitFor(() => expect(screen.queryByRole('listbox')).not.toBeInTheDocument());
      expect(close).toHaveAttribute('aria-expanded', 'true');
      expect(navigation).not.toHaveAttribute('inert');
    });

    // R2 of the P8-FIX-F4 cycle-1 review: only popup triggers keep their Escape; an expanded disclosure button has none.
    it('1024 px, layer open, focus on an expanded disclosure button (no popup): Escape folds the navigation and puts the focus on the menu button', async () => {
      windowWidth(1024);
      const user = userEvent.setup();
      const { banner, navigation } = await signedInShell('/shell-test', SHELL_TEST_TITLE, shellTestRoutes);
      await user.click(within(banner).getByRole('button', { name: '메뉴 열기' }));
      const disclosure = screen.getByRole('button', { name: '세부 사항' });
      expect(disclosure).toHaveAttribute('aria-expanded', 'true');
      expect(disclosure).not.toHaveAttribute('aria-haspopup');
      act(() => disclosure.focus());

      await user.keyboard('{Escape}');
      const open = within(banner).getByRole('button', { name: '메뉴 열기' });
      expect(open).toHaveAttribute('aria-expanded', 'false');
      expect(navigation).toHaveAttribute('inert');
      expect(open).toHaveFocus();
      expect(disclosure).toHaveAttribute('aria-expanded', 'true');
    });

    // R4 of the P8-FIX-F4 cycle-2 review: `aria-haspopup` "false" and "" mean no popup (WAI-ARIA), so the two `:not(…)`
    // clauses of OWN_ESCAPE leave such an expanded control without an Escape of its own. No app element or Mantine 9.7.3
    // component renders these values (React's types do not even allow ""), so the case sets the attribute on the page's
    // expanded disclosure button.
    it.each(['false', ''])(
      '1024 px, layer open, focus on an expanded control with aria-haspopup="%s" (no popup): Escape folds the navigation and puts the focus on the menu button',
      async (hasPopup) => {
        windowWidth(1024);
        const user = userEvent.setup();
        const { banner, navigation } = await signedInShell('/shell-test', SHELL_TEST_TITLE, shellTestRoutes);
        await user.click(within(banner).getByRole('button', { name: '메뉴 열기' }));
        const control = screen.getByRole('button', { name: '세부 사항' });
        act(() => {
          control.setAttribute('aria-haspopup', hasPopup);
          control.focus();
        });
        expect(control).toHaveAttribute('aria-expanded', 'true');
        expect(control).toHaveAttribute('aria-haspopup', hasPopup);
        expect(control).toHaveFocus();

        await user.keyboard('{Escape}');
        const open = within(banner).getByRole('button', { name: '메뉴 열기' });
        expect(open).toHaveAttribute('aria-expanded', 'false');
        expect(navigation).toHaveAttribute('inert');
        expect(open).toHaveFocus();
        expect(control).toHaveAttribute('aria-expanded', 'true');
      },
    );

    // R5 of the P8-FIX-F4 cycle-1 review: the `role="dialog"` exclusion, with a Mantine Modal opened over the layer.
    it('1024 px, layer open: Escape in a Mantine Modal closes only the dialog, the navigation stays open', async () => {
      windowWidth(1024);
      const user = userEvent.setup();
      const { banner, navigation } = await signedInShell('/shell-test', SHELL_TEST_TITLE, shellTestRoutes);
      await user.click(within(banner).getByRole('button', { name: '메뉴 열기' }));
      const close = within(banner).getByRole('button', { name: '메뉴 닫기' });

      await user.click(screen.getByRole('button', { name: '대화 상자 열기' }));
      const dialog = await screen.findByRole('dialog', { name: DIALOG_TITLE });
      await waitFor(() => expect(within(dialog).getByRole('textbox', { name: '이름' })).toHaveFocus());

      await user.keyboard('{Escape}');
      await waitFor(() => expect(screen.queryByRole('dialog', { name: DIALOG_TITLE })).not.toBeInTheDocument());
      expect(close).toHaveAttribute('aria-expanded', 'true');
      expect(navigation).not.toHaveAttribute('inert');
      expect(close).not.toHaveFocus();
    });
  });
});

/**
 * D-121, the user's choice Q1 = B: the theme button is in the signed-in header at every width; the language select
 * joins it from 576 px (Mantine `xs`) up and is not rendered below (the settings page keeps it, FR-323).
 */
describe('AppLayout: the header language select from 576 px up, the theme button at every width (D-121)', () => {
  beforeEach(async () => {
    await changeLanguage('ko');
    installEmptyDashboard(installFakeApi({ workspaces: [PERSONAL_WORKSPACE, teamWorkspace()] }));
  });

  afterEach(() => {
    window.matchMedia = setupMatchMedia;
    changeListeners.clear();
  });

  it.each([320, 575])('%i px: the theme button, no language select', async (width) => {
    windowWidth(width);
    const { banner } = await signedInShell();

    expect(within(banner).getByRole('button', { name: '테마' })).toBeInTheDocument();
    expect(within(banner).queryByRole('combobox', { name: '언어' })).not.toBeInTheDocument();
  });

  it.each([576, 1280])('%i px: the language select and the theme button', async (width) => {
    windowWidth(width);
    const { banner } = await signedInShell();

    expect(within(banner).getByRole('combobox', { name: '언어' })).toBeInTheDocument();
    expect(within(banner).getByRole('button', { name: '테마' })).toBeInTheDocument();
  });

  it('the select appears when the window grows to 576 px and goes when it shrinks again', async () => {
    windowWidth(400);
    const { banner } = await signedInShell();
    expect(within(banner).queryByRole('combobox', { name: '언어' })).not.toBeInTheDocument();

    windowWidth(800);
    expect(within(banner).getByRole('combobox', { name: '언어' })).toBeInTheDocument();

    windowWidth(400);
    expect(within(banner).queryByRole('combobox', { name: '언어' })).not.toBeInTheDocument();
    expect(within(banner).getByRole('button', { name: '테마' })).toBeInTheDocument();
  });
});

/** D-122: the TaskFlow mark stands before the app name inside the header's home link; the link keeps its name. */
describe('AppLayout: the TaskFlow mark in the header (D-122)', () => {
  beforeEach(async () => {
    await changeLanguage('ko');
    installEmptyDashboard(installFakeApi({ workspaces: [PERSONAL_WORKSPACE, teamWorkspace()] }));
  });

  it('the home link is named exactly TaskFlow, leads to / and holds the decorative mark before the text', async () => {
    const { banner } = await signedInShell();

    const home = within(banner).getByRole('link', { name: koCommon.appName });
    expect(home).toHaveAccessibleName('TaskFlow');
    expect(home).toHaveAttribute('href', '/');
    const marks = home.querySelectorAll('svg');
    expect(marks).toHaveLength(1);
    const mark = marks[0];
    expect(mark).toHaveAttribute('aria-hidden', 'true');
    expect(mark).toHaveAttribute('viewBox', '0 0 32 32');
    // The mark comes first, the name last: what the link shows besides the mark is exactly the app name.
    const text = [...home.childNodes].filter((node) => node.nodeType === Node.TEXT_NODE);
    expect(text.map((node) => node.textContent)).toEqual([koCommon.appName]);
    expect(home.lastChild).toBe(text[0]);
    expect(mark?.compareDocumentPosition(text[0] as Node)).toBe(Node.DOCUMENT_POSITION_FOLLOWING);
    // The banner holds one mark only.
    expect(banner.querySelectorAll('svg[viewBox="0 0 32 32"]')).toHaveLength(1);
  });
});
