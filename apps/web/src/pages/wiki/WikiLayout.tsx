import './wiki-layout.css';

import { ActionIcon, Anchor, Box, Flex, Paper, Skeleton, Stack, Title, VisuallyHidden } from '@mantine/core';
import { useQuery, useQueryClient } from '@tanstack/react-query';
import { type ReactNode, type Ref, useEffect, useId, useRef } from 'react';
import { useTranslation } from 'react-i18next';
import { Link, Outlet, useLocation, useNavigate, useParams } from 'react-router';

import { ApiError } from '@/api/errors';
import { ContentLoader } from '@/components/ContentLoader';
import { ErrorAlert } from '@/components/ErrorAlert';
import { SidePanelIcon } from '@/components/icons';
import { InaccessiblePanel } from '@/components/InaccessiblePanel';
import { type BreadcrumbItem, PageBreadcrumbs } from '@/components/PageBreadcrumbs';
import { useSignedInUser } from '@/features/auth/session';
import { forgetTrashedPages, wikiKeys, type WikiPageSummary, wikiPagesQuery } from '@/features/wiki/api';
import { wikiPagePath, wikiPath, wikiTrashPath } from '@/features/wiki/paths';
import { canTrashWikiPage } from '@/features/wiki/permissions';
import { WikiTree } from '@/features/wiki/tree/WikiTree';
import { useWikiUiPref } from '@/features/wiki/ui-prefs';
import { type Workspace, workspaceQuery } from '@/features/workspaces/api';

import type { WikiOutletContext } from './wiki-outlet';

/**
 * The layout route of `workspaces/:workspaceId/wiki` (home, page and trash). A workspace I cannot read (not a member, or
 * none) is the 404 screen of anything else (D-010). Otherwise the page tree sits beside the screen's own title,
 * breadcrumbs and content (the child route). The tree lives here, not in the screens, so it stays mounted while pages are
 * opened and the trash is visited: expanded branches, the title filter and the active row survive (FR-366).
 */
export function WikiLayout() {
  const { workspaceId = '', pageId } = useParams();
  const workspace = useQuery(workspaceQuery(workspaceId));
  if (workspace.error instanceof ApiError && workspace.error.status === 404) {
    return <InaccessiblePanel />;
  }
  if (workspace.isPending) {
    return <ContentLoader />;
  }
  if (!workspace.data) {
    return <ErrorAlert error={workspace.error} onRetry={() => void workspace.refetch()} />;
  }
  // Another workspace is another wiki: a fresh tree.
  return <WikiFrame key={workspace.data.id} workspace={workspace.data} currentPageId={pageId ?? null} />;
}

interface Departure {
  from: string;
  done: () => void;
}

/**
 * The tree panel first, as a navigation landmark on the left (a wiki sidebar, like the main navigation), then the screen
 * column; on narrow screens the panel sits above the screen. A page change still starts at the new screen's title: the
 * focus goes to its h1 (route focus — NFR-083, NFR-232), and the landmark lets a screen reader user skip the tree. A
 * keyboard user skips it with the panel's first link, "skip to page content" (visible while focused — W8 review N6):
 * it puts the focus where a page change would, the screen's h1 — or the screen column while it has none (loading).
 *
 * The panel folds with its toggle (remembered in the browser — `ui-prefs`): from Mantine md up into a rail of at most
 * 48 px (the toggle; the skip link stays its first stop) and the screen column takes the room, below md into one bar.
 * The tree stays mounted while folded — hidden, so out of the accessibility tree — and keeps its expanded branches,
 * filter and active row. Unfolded from md up the panel is sticky below the app header and the tree scrolls inside it
 * (wiki-layout.css).
 */
function WikiFrame({ workspace, currentPageId }: { workspace: Workspace; currentPageId: string | null }) {
  const { t } = useTranslation('wiki');
  const { t: tCommon } = useTranslation();
  const me = useSignedInUser();
  const navigate = useNavigate();
  const { pathname } = useLocation();
  const queryClient = useQueryClient();
  const pages = useQuery(wikiPagesQuery(workspace.id));
  const departure = useRef<Departure | null>(null);
  const screenId = useId();
  const screenColumn = useRef<HTMLDivElement>(null);
  const panelBodyId = useId();
  const [panelFolded, setPanelFolded] = useWikiUiPref('treePanelFolded');
  // Where the screen is now — a trash that settles later reads it from here, not from the render that started it.
  const location = useRef({ currentPageId, pathname });
  useEffect(() => {
    location.current = { currentPageId, pathname };
  });
  const lostAccess = pages.error instanceof ApiError && pages.error.status === 404;
  const onTrashScreen = pathname === wikiTrashPath(workspace.id);

  // A departure (below) ends once the new screen is committed: the trashed page's screen is unmounted by then.
  useEffect(() => {
    if (departure.current && departure.current.from !== pathname) {
      departure.current.done();
      departure.current = null;
    }
  }, [pathname]);
  useEffect(
    () => () => {
      departure.current?.done();
      departure.current = null;
    },
    [],
  );

  /**
   * A page went to the trash from the tree. When the screen open now — read when the trash succeeded, the user may
   * have gone Back or elsewhere meanwhile — is one of the trashed pages, it moves on to the trashed group's parent or to
   * the wiki home, in place of the gone page's entry in the history; this resolves once the new screen is there, so the
   * tree's dialog closes and moves the focus only then. Otherwise (or when already there) it resolves at once.
   */
  const leaveTrashedPage = async (page: WikiPageSummary, trashedIds: readonly string[]) => {
    const here = location.current;
    const to = page.parentId === null ? wikiPath(workspace.id) : wikiPagePath(workspace.id, page.parentId);
    if (here.currentPageId === null || !trashedIds.includes(here.currentPageId) || here.pathname === to) {
      // No screen shows a trashed page now. The trash dropped the cached data of those no screen showed when it
      // succeeded; one still open then (left by Back while the tree reloaded) is dropped here, or a Forward to it would
      // show its last data before the "not found" screen (D-010).
      forgetTrashedPages(queryClient, workspace.id, trashedIds);
      return;
    }
    const arrived = new Promise<void>((resolve) => {
      departure.current?.done();
      departure.current = { from: here.pathname, done: resolve };
    });
    void navigate(to, { replace: true });
    await arrived;
    // Nothing shows the gone pages any more: their last data must not come back with a later visit (D-010).
    trashedIds.forEach((id) => queryClient.removeQueries({ queryKey: wikiKeys.page(workspace.id, id), exact: true }));
  };

  if (lostAccess) {
    return <InaccessiblePanel />;
  }

  const context: WikiOutletContext = { workspace };
  return (
    <Flex
      gap="lg"
      direction={{ base: 'column', md: 'row' }}
      align={{ base: 'stretch', md: 'flex-start' }}
      maw={1200}
      className="tf-wiki-layout"
    >
      {/* `nav`, not `aside`: a complementary landmark inside `main` is not top level (axe best practice). */}
      <Paper
        component="nav"
        aria-label={t('tree.navLabel')}
        withBorder
        className="tf-wiki-nav"
        data-folded={panelFolded || undefined}
      >
        <div className="tf-wiki-nav-header">
          <a
            className="skip-link"
            href={`#${screenId}`}
            onClick={(event) => {
              // The focus moves; the URL stays (the router owns it).
              event.preventDefault();
              const column = screenColumn.current;
              (column?.querySelector<HTMLElement>('h1') ?? column)?.focus();
            }}
          >
            {t('tree.skipToPage')}
          </a>
          <ActionIcon
            variant="subtle"
            color="gray"
            size={28}
            aria-label={t('tree.panelToggle')}
            aria-expanded={!panelFolded}
            aria-controls={panelBodyId}
            className="tf-wiki-nav-toggle"
            onClick={() => setPanelFolded(!panelFolded)}
          >
            <SidePanelIcon folded={panelFolded} size={18} />
          </ActionIcon>
        </div>
        {/* Hidden, not unmounted, while folded: the tree keeps its state (FR-366). */}
        <div id={panelBodyId} className="tf-wiki-nav-body" hidden={panelFolded || undefined}>
          {pages.isPending ? (
            <Stack gap="xs" role="status">
              <VisuallyHidden>{tCommon('loading')}</VisuallyHidden>
              {[0, 1, 2].map((index) => (
                <Skeleton key={index} height={24} aria-hidden="true" />
              ))}
            </Stack>
          ) : pages.isError ? (
            <ErrorAlert error={pages.error} onRetry={() => void pages.refetch()} />
          ) : (
            <WikiTree
              workspaceId={workspace.id}
              pages={pages.data}
              currentPageId={currentPageId}
              canTrash={(page) => canTrashWikiPage(page, me.id, workspace.myRole)}
              onOpen={(pageId) => void navigate(wikiPagePath(workspace.id, pageId))}
              onTrashed={leaveTrashedPage}
            />
          )}
          <Anchor
            component={Link}
            to={wikiTrashPath(workspace.id)}
            size="sm"
            aria-current={onTrashScreen ? 'page' : undefined}
            className="tf-wiki-nav-trash"
          >
            {t('tree.trash')}
          </Anchor>
        </div>
      </Paper>
      <Box id={screenId} ref={screenColumn} tabIndex={-1} className="tf-wiki-screen" style={{ flex: 1, minWidth: 0 }} w="100%">
        <Outlet context={context} />
      </Box>
    </Flex>
  );
}

interface WikiHeaderProps {
  breadcrumbs: readonly BreadcrumbItem[];
  title: string;
  titleRef?: Ref<HTMLHeadingElement>;
  children?: ReactNode;
}

/** The top of every wiki screen: where it sits (breadcrumbs) and its title (the h1 that takes the focus — NFR-083). */
export function WikiHeader({ breadcrumbs, title, titleRef, children }: WikiHeaderProps) {
  const { t } = useTranslation('wiki');
  return (
    <Stack gap="md">
      <PageBreadcrumbs label={t('breadcrumbs')} items={breadcrumbs} />
      <Title order={1} ref={titleRef} tabIndex={-1}>
        {title}
      </Title>
      {children}
    </Stack>
  );
}
