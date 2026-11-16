import { act, screen, waitFor, within } from '@testing-library/react';
import { userEvent } from '@testing-library/user-event';
import { useEffect, useRef, useState } from 'react';
import { Link, Navigate, Outlet, type RouteObject, useParams } from 'react-router';
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest';

import { ROUTE_FOCUS_WAIT_MS } from '@/app/router/route-focus';
import { changeLanguage } from '@/i18n/i18n';
import koErrors from '@/i18n/ko/errors.json';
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

/** A page whose title comes with its data — here when the test calls `showLateTitle` (the late page on screen). */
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

/**
 * Views under one title: the h1 stays (the same element, the same text) while the path changes. The view links sit
 * outside `main` and survive the change, so nothing but the same-title rule keeps the focus on them.
 */
function ViewsLayout() {
  return (
    <>
      <nav aria-label="보기">
        <Link to="/views/one">보기 하나</Link>
        <Link to="/views/two">보기 둘</Link>
      </nav>
      <main>
        <h1>보기 화면</h1>
        <Outlet />
      </main>
    </>
  );
}

/** One page for every item: the same component stays mounted with new params, so its link survives inside `main`. */
function ItemPage() {
  const { itemId = '1' } = useParams();
  return (
    <main>
      <h1>{`항목 ${itemId}`}</h1>
      <Link to={`/items/${Number(itemId) + 1}`}>다음 항목</Link>
    </main>
  );
}

/** A header with a control outside `main` (like the app's header) around its pages. */
function ShellLayout() {
  return (
    <>
      <header>
        <button type="button">머리글 단추</button>
      </header>
      <Outlet />
    </>
  );
}

function ShellStartPage() {
  return (
    <main>
      <h1>셸 첫 화면</h1>
      <Link to="/shell/late">셸의 늦은 화면으로</Link>
    </main>
  );
}

/**
 * A dialog that stays open across a change of page (it belongs to the layout) with a link to the next page:
 * `role="dialog"`, or `aria-modal="true"` on an alert dialog (not `role="dialog"`) — each half of the rule on its own.
 */
function DialogLayout({ modal }: { modal: boolean }) {
  const link = <Link to="two">다음 쪽으로</Link>;
  return (
    <>
      {modal ? (
        <div role="alertdialog" aria-modal="true" aria-label="열린 대화 상자">
          {link}
        </div>
      ) : (
        <div role="dialog" aria-label="열린 대화 상자">
          {link}
        </div>
      )}
      <Outlet />
    </>
  );
}

const dialogPages: RouteObject[] = [
  { path: 'one', element: <main><h1>대화 하나</h1></main> },
  { path: 'two', element: <main><h1>대화 둘</h1></main> },
];

/** A page with an h1 outside `main` from the start; the title of its content (`main`) comes later. */
function StrayTitlePage() {
  const [ready, setReady] = useState(false);
  useEffect(() => {
    showLateTitle = () => setReady(true);
  }, []);
  return (
    <>
      <aside aria-label="곁">
        <h1>곁의 제목</h1>
      </aside>
      <main>{ready ? <h1>본문 제목</h1> : <p>본문 불러오는 중</p>}</main>
    </>
  );
}

/** A page with no `main` at all: its h1 is the title (the whole-document fallback). */
function BarePage() {
  return <h1>맨 화면</h1>;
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
  { path: 'items/:itemId', Component: ItemPage },
  {
    path: 'shell',
    Component: ShellLayout,
    children: [
      { path: 'start', Component: ShellStartPage },
      { path: 'late', Component: LatePage },
    ],
  },
  { path: 'dialog', element: <DialogLayout modal={false} />, children: dialogPages },
  { path: 'modal', element: <DialogLayout modal />, children: dialogPages },
  { path: 'stray', Component: StrayTitlePage },
  { path: 'bare', Component: BarePage },
]);

function HomePage() {
  return (
    <main>
      <h1>홈 화면</h1>
      <Link to="/broken">고장 난 화면으로</Link>
    </main>
  );
}

function BrokenPage(): never {
  throw new Error('render failure for test');
}

/** A page that fails to render, under the app's real root route and its error boundary. */
const errorRoutes: RouteObject[] = withRootRoute([
  { index: true, Component: HomePage },
  { path: 'broken', Component: BrokenPage },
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

  it('on the first load under StrictMode (dev server, E2E) its double mount effect does not focus the h1 either', async () => {
    renderRoute('/first', testRoutes, { strict: true });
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

  it('the followed link that survives the change inside main (same page, new params) gives the focus to the title', async () => {
    const user = userEvent.setup();
    renderRoute('/items/1', testRoutes);
    await screen.findByRole('heading', { level: 1, name: '항목 1' });

    const link = await follow(user, '다음 항목');

    await waitFor(() => expect(document.activeElement).toBe(title('항목 2')));
    expect(screen.getByRole('link', { name: '다음 항목' }), 'the same link, still on screen').toBe(link);
  });

  it('focus the user moves into the header while a late title is awaited stays there when the title arrives', async () => {
    const user = userEvent.setup();
    renderRoute('/shell/start', testRoutes);
    await screen.findByRole('heading', { level: 1, name: '셸 첫 화면' });

    await follow(user, '셸의 늦은 화면으로');
    expect(await screen.findByText('불러오는 중')).toBeInTheDocument();
    const control = screen.getByRole('button', { name: '머리글 단추' });
    act(() => control.focus());

    act(() => showLateTitle());

    const h1 = await screen.findByRole('heading', { level: 1, name: '늦은 화면' });
    await act(() => Promise.resolve());
    expect(document.activeElement).toBe(control);
    expect(h1).not.toHaveAttribute('tabindex');
  });

  it.each([
    ['role="dialog"', '/dialog/one'],
    ['aria-modal="true"', '/modal/one'],
  ])('focus inside an open dialog (%s) stays there while the page changes behind it', async (_, start) => {
    const user = userEvent.setup();
    renderRoute(start, testRoutes);
    await screen.findByRole('heading', { level: 1, name: '대화 하나' });

    const link = await follow(user, '다음 쪽으로');

    const h1 = await screen.findByRole('heading', { level: 1, name: '대화 둘' });
    await act(() => Promise.resolve());
    expect(document.activeElement).toBe(link);
    expect(h1).not.toHaveAttribute('tabindex');
  });

  it('an h1 outside main is not the title: the title of main is waited for and then focused', async () => {
    const { router } = renderRoute('/first', testRoutes);
    await screen.findByRole('heading', { level: 1, name: '첫 화면' });

    await act(() => router.navigate('/stray'));
    expect(await screen.findByText('본문 불러오는 중')).toBeInTheDocument();
    await act(() => Promise.resolve());
    expect(title('곁의 제목')).not.toHaveAttribute('tabindex');
    expect(document.activeElement).toBe(document.body);

    act(() => showLateTitle());

    await waitFor(() => expect(document.activeElement).toBe(title('본문 제목')));
    expect(title('곁의 제목')).not.toHaveAttribute('tabindex');
  });

  it('a page with no main at all: its h1 is the title', async () => {
    const { router } = renderRoute('/first', testRoutes);
    await screen.findByRole('heading', { level: 1, name: '첫 화면' });

    await act(() => router.navigate('/bare'));

    await waitFor(() => expect(document.activeElement).toBe(title('맨 화면')));
  });

  it('a change of page that fails shows the error screen with the focus on its title; "go home" focuses the home title', async () => {
    vi.spyOn(console, 'error').mockImplementation(() => {});
    const user = userEvent.setup();
    renderRoute('/', errorRoutes);
    await screen.findByRole('heading', { level: 1, name: '홈 화면' });

    await follow(user, '고장 난 화면으로');

    const failed = await screen.findByRole('heading', { level: 1, name: koErrors.unexpected.title });
    await waitFor(() => expect(document.activeElement).toBe(failed));

    await follow(user, koErrors.unexpected.goHome);

    const home = await screen.findByRole('heading', { level: 1, name: '홈 화면' });
    await waitFor(() => expect(document.activeElement).toBe(home));
  });
});

describe(`the wait for a late title is bounded (ROUTE_FOCUS_WAIT_MS = ${ROUTE_FOCUS_WAIT_MS} ms — NFR-083)`, () => {
  beforeEach(async () => {
    await changeLanguage('ko');
  });

  afterEach(() => {
    vi.useRealTimers();
  });

  it.each([
    [ROUTE_FOCUS_WAIT_MS - 1, 'takes the focus', true],
    [ROUTE_FOCUS_WAIT_MS, 'leaves the focus alone', false],
  ])('a title that shows %i ms after the change of page %s', async (after, _, focused) => {
    const { router } = renderRoute('/first', testRoutes);
    await screen.findByRole('heading', { level: 1, name: '첫 화면' });
    // Only the wait's own timer is faked (from the change of page on); nothing below waits for a timer.
    vi.useFakeTimers({ toFake: ['setTimeout', 'clearTimeout'] });

    await act(() => router.navigate('/late'));
    expect(screen.getByText('불러오는 중')).toBeInTheDocument();
    act(() => {
      vi.advanceTimersByTime(after);
    });
    act(() => showLateTitle());
    await act(() => Promise.resolve());

    const h1 = title('늦은 화면');
    if (focused) {
      expect(document.activeElement).toBe(h1);
    } else {
      expect(document.activeElement).toBe(document.body);
      expect(h1).not.toHaveAttribute('tabindex');
    }
  });

  it('a first page that shows no title within the wait ends the first load: the next change of page moves the focus', async () => {
    vi.useFakeTimers({ shouldAdvanceTime: true });
    const { router } = renderRoute('/late', testRoutes);
    expect(await screen.findByText('불러오는 중')).toBeInTheDocument();

    await act(() => vi.advanceTimersByTimeAsync(ROUTE_FOCUS_WAIT_MS));
    await act(() => router.navigate('/second'));

    await waitFor(() => expect(document.activeElement).toBe(title('둘째 화면')));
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
