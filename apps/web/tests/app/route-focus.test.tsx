import { act, screen, waitFor, within } from '@testing-library/react';
import { userEvent } from '@testing-library/user-event';
import { useEffect, useRef, useState } from 'react';
import { Link, Navigate, Outlet, type RouteObject } from 'react-router';
import { beforeEach, describe, expect, it } from 'vitest';

import { changeLanguage } from '@/i18n/i18n';
import koPages from '@/i18n/ko/pages.json';

import { installEmptyDashboard } from '../support/fake-dashboard';
import { installFakeApi } from '../support/fake-api';
import { PERSONAL_WORKSPACE, teamWorkspace } from '../support/fixtures';
import { renderRoute, withRootRoute } from '../test-utils';

/**
 * NFR-083 (DEF-20261113-05): a change of page moves the focus to the new page's title — `useRouteFocus` in the root
 * route (`RootLayout`). The pages below sit under the app's real root route (`withRootRoute`), so the rules are the
 * real ones; the last block runs the app's own route tree.
 */

function FirstPage() {
  return (
    <main>
      <h1>첫 화면</h1>
      <Link to="/second">둘째 화면으로</Link>
      <Link to="/first?tab=members">구성원 탭</Link>
      <Link to="/late">늦은 화면으로</Link>
      <Link to="/form">입력 화면으로</Link>
    </main>
  );
}

function SecondPage() {
  return (
    <main>
      <h1>둘째 화면</h1>
      <Link to="/first">첫 화면으로</Link>
    </main>
  );
}

/** A page whose title comes with its data — here when the test calls `showLateTitle`. */
let showLateTitle: () => void = () => {};
function LatePage() {
  const [ready, setReady] = useState(false);
  useEffect(() => {
    showLateTitle = () => setReady(true);
  }, []);
  return <main>{ready ? <h1>늦은 화면</h1> : <p>불러오는 중</p>}</main>;
}

/** A page that puts the focus into its content itself. */
function FormPage() {
  const input = useRef<HTMLInputElement>(null);
  useEffect(() => {
    input.current?.focus();
  }, []);
  return (
    <main>
      <h1>입력 화면</h1>
      <input ref={input} aria-label="이름" />
    </main>
  );
}

/** Views under one title: the h1 stays (the same element, the same text) while the path changes. */
function ViewsLayout() {
  return (
    <main>
      <h1>보기 화면</h1>
      <nav aria-label="보기">
        <Link to="/views/one">보기 하나</Link>
        <Link to="/views/two">보기 둘</Link>
      </nav>
      <Outlet />
    </main>
  );
}

const testRoutes: RouteObject[] = withRootRoute([
  { index: true, element: <Navigate to="/first" replace /> },
  { path: 'first', Component: FirstPage },
  { path: 'second', Component: SecondPage },
  { path: 'late', Component: LatePage },
  { path: 'form', Component: FormPage },
  {
    path: 'views',
    Component: ViewsLayout,
    children: [
      { path: 'one', element: <p>하나의 내용</p> },
      { path: 'two', element: <p>둘의 내용</p> },
    ],
  },
]);

const title = (name: string) => screen.getByRole('heading', { level: 1, name });

/** Follows a link the keyboard way: the link takes the focus, then Enter. */
async function follow(user: ReturnType<typeof userEvent.setup>, name: string) {
  const link = screen.getByRole('link', { name });
  link.focus();
  await user.keyboard('{Enter}');
  return link;
}

describe('a change of page moves the focus to the new page\'s title (NFR-083)', () => {
  beforeEach(async () => {
    await changeLanguage('ko');
  });

  it('following a link to another page focuses that page\'s h1 (focusable only by script — tabindex -1)', async () => {
    const user = userEvent.setup();
    renderRoute('/first', testRoutes);
    await screen.findByRole('heading', { level: 1, name: '첫 화면' });

    await follow(user, '둘째 화면으로');

    await waitFor(() => expect(document.activeElement).toBe(title('둘째 화면')));
    expect(title('둘째 화면')).toHaveAttribute('tabindex', '-1');
  });

  it('on the first load the focus is not moved — the skip link stays the first Tab stop', async () => {
    renderRoute('/first', testRoutes);
    const h1 = await screen.findByRole('heading', { level: 1, name: '첫 화면' });

    await act(() => Promise.resolve());
    expect(document.activeElement).toBe(document.body);
    expect(h1).not.toHaveAttribute('tabindex');
  });

  it('a redirect before the first page has shown its title still belongs to the first load', async () => {
    const { router } = renderRoute('/', testRoutes);
    await screen.findByRole('heading', { level: 1, name: '첫 화면' });

    expect(router.state.location.pathname).toBe('/first');
    await act(() => Promise.resolve());
    expect(document.activeElement).toBe(document.body);
  });

  it('a change of the query alone (a tab, a filter — D-075) keeps the focus on the control that was used', async () => {
    const user = userEvent.setup();
    const { router } = renderRoute('/first', testRoutes);
    await screen.findByRole('heading', { level: 1, name: '첫 화면' });

    const tab = await follow(user, '구성원 탭');

    await waitFor(() => expect(router.state.location.search).toBe('?tab=members'));
    await act(() => Promise.resolve());
    expect(document.activeElement).toBe(tab);
    expect(title('첫 화면')).not.toHaveAttribute('tabindex');
  });

  it('another view under the same title (the h1 stays) keeps the focus on the tab or link that was used', async () => {
    const user = userEvent.setup();
    const { router } = renderRoute('/views/one', testRoutes);
    await screen.findByText('하나의 내용');
    const h1 = title('보기 화면');

    const view = await follow(user, '보기 둘');

    expect(await screen.findByText('둘의 내용')).toBeInTheDocument();
    expect(router.state.location.pathname).toBe('/views/two');
    await act(() => Promise.resolve());
    expect(title('보기 화면')).toBe(h1);
    expect(document.activeElement).toBe(view);
  });

  it('waits for a title that comes with the page\'s data, then focuses it', async () => {
    const user = userEvent.setup();
    renderRoute('/first', testRoutes);
    await screen.findByRole('heading', { level: 1, name: '첫 화면' });

    await follow(user, '늦은 화면으로');
    expect(await screen.findByText('불러오는 중')).toBeInTheDocument();
    expect(screen.queryByRole('heading', { level: 1 })).not.toBeInTheDocument();

    act(() => showLateTitle());

    await waitFor(() => expect(document.activeElement).toBe(title('늦은 화면')));
  });

  it('back to the previous page focuses its title too', async () => {
    const user = userEvent.setup();
    const { router } = renderRoute('/first', testRoutes);
    await screen.findByRole('heading', { level: 1, name: '첫 화면' });
    await follow(user, '둘째 화면으로');
    await waitFor(() => expect(document.activeElement).toBe(title('둘째 화면')));

    await act(() => router.navigate(-1));

    await waitFor(() => expect(document.activeElement).toBe(title('첫 화면')));
  });

  it('leaves the focus where the new page put it inside its content', async () => {
    const user = userEvent.setup();
    renderRoute('/first', testRoutes);
    await screen.findByRole('heading', { level: 1, name: '첫 화면' });

    await follow(user, '입력 화면으로');

    const input = await screen.findByRole('textbox', { name: '이름' });
    await act(() => Promise.resolve());
    expect(document.activeElement).toBe(input);
    expect(title('입력 화면')).not.toHaveAttribute('tabindex');
  });
});

describe('the app\'s own routes move the focus to the new page\'s title (NFR-083)', () => {
  beforeEach(async () => {
    await changeLanguage('ko');
  });

  it('signed in: "my tasks" in the main navigation → the focus is on the "my tasks" title', async () => {
    installEmptyDashboard(installFakeApi({ workspaces: [PERSONAL_WORKSPACE, teamWorkspace()] }));
    const user = userEvent.setup();
    renderRoute('/');
    await screen.findByRole('heading', { level: 1, name: koPages.dashboard.title });
    expect(document.activeElement).toBe(document.body);

    const navigation = screen.getByRole('navigation', { name: '주 메뉴' });
    within(navigation).getByRole('link', { name: '내 업무' }).focus();
    await user.keyboard('{Enter}');

    const h1 = await screen.findByRole('heading', { level: 1, name: koPages.myTasks.title });
    await waitFor(() => expect(document.activeElement).toBe(h1));
  });

  it('signed out: "/" redirects to sign-in on the first load and leaves the focus alone', async () => {
    installFakeApi({ user: null });
    const { router } = renderRoute('/');

    await screen.findByRole('heading', { level: 1, name: koPages.login.title });
    expect(router.state.location.pathname).toBe('/login');
    await act(() => Promise.resolve());
    expect(document.activeElement).toBe(document.body);
  });
});
