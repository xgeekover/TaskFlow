import { Group, Stack, Text, Title } from '@mantine/core';
import { useQuery } from '@tanstack/react-query';
import { useMemo } from 'react';
import { useTranslation } from 'react-i18next';
import { type To, useSearchParams } from 'react-router';

import { useFormatters } from '@/features/account/use-formatters';
import { useSignedInUser } from '@/features/auth/session';
import { dashboardOverviewQuery } from '@/features/dashboard/api';
import { DUE_SOON_SECTION_ID, DueSoonSection } from '@/features/dashboard/DueSoonSection';
import { MySummarySection } from '@/features/dashboard/MySummarySection';
import { OVERDUE_SECTION_ID, OverdueSection } from '@/features/dashboard/OverdueSection';
import { ProjectProgressSection } from '@/features/dashboard/ProjectProgressSection';
import {
  DUE_SOON_PAGE_PARAM,
  OVERDUE_PAGE_PARAM,
  PROJECT_PAGE_PARAM,
  readDashboardSearch,
  withOverdueMine,
  withPage,
} from '@/features/dashboard/search';
import type { CountLinks } from '@/features/dashboard/TaskCountTiles';
import { PersonalTodoQuickAdd } from '@/features/projects/PersonalTodoQuickAdd';
import { usePageTitle } from '@/lib/use-page-title';

/** A list a count led to takes the focus at its heading (`Section`: `${id}-heading`, focusable) — NFR-083. */
function focusList(sectionId: string) {
  document.getElementById(`${sectionId}-heading`)?.focus();
}

/** This screen with these search parameters (none: no `?` at all). */
function screenWith(search: URLSearchParams): To {
  const query = search.toString();
  return { search: query ? `?${query}` : '' };
}

/**
 * SCR-04 integrated dashboard (FR-241~244, FR-261~264), the screen after sign-in: my assigned tasks by category, the
 * personal quick add, overdue tasks ("mine only"), my tasks due soon and every accessible project's progress — across
 * all my workspaces. Every number is the server's (counted on accessible, not archived data only — FR-244); "today" is
 * the server's, in my time zone (D-007). The lists' switch and pages are in the URL; everything is asked again every
 * 120 s while the tab is visible and when it is shown again (ADR-006 §3.3), and after any task change of mine. My
 * overdue and due-soon counts lead to their lists (AC-267).
 */
export function DashboardPage() {
  const { t } = useTranslation('dashboard');
  const { t: tPages } = useTranslation('pages');
  usePageTitle(tPages('dashboard.title'));
  const me = useSignedInUser();
  const { date } = useFormatters();
  const [searchParams, setSearchParams] = useSearchParams();
  const state = useMemo(() => readDashboardSearch(searchParams), [searchParams]);
  // One observer polls the overview; the sections get what they need from it.
  const overview = useQuery(dashboardOverviewQuery());
  const today = overview.data?.today ?? null;

  const update = (change: (current: URLSearchParams) => URLSearchParams) =>
    setSearchParams((current) => change(current), { replace: true });
  // AC-267 (D-085): my overdue count shows the overdue list as "mine only" (`assigneeId` = my id — the server's same
  // judgement, so the list's total is that count); my due-soon count the due-soon list, which is mine anyway
  // (`listMyTasks?dueSoon=true`). Either way the focus goes to that list.
  const countLinks: CountLinks = {
    overdue: { to: screenWith(withOverdueMine(searchParams, true)), onFollow: () => focusList(OVERDUE_SECTION_ID) },
    dueSoon: { to: screenWith(searchParams), onFollow: () => focusList(DUE_SOON_SECTION_ID) },
  };

  return (
    <Stack gap="lg" maw={1100}>
      <Stack gap={4}>
        <Title order={1}>{tPages('dashboard.title')}</Title>
        <Text>{t('intro')}</Text>
        {today ? (
          <Group gap="xs" wrap="wrap">
            <Text size="sm" fw={700}>
              {t('today', { date: date(today) })}
            </Text>
            <Text size="sm">{t('todayHint')}</Text>
          </Group>
        ) : null}
      </Stack>

      <MySummarySection overview={overview} countLinks={countLinks} />
      <PersonalTodoQuickAdd workspaceId={me.personalWorkspaceId} />
      <OverdueSection
        today={today}
        mine={state.overdueMine}
        page={state.overduePage}
        onMineChange={(mine) => update((current) => withOverdueMine(current, mine))}
        onPageChange={(page) => update((current) => withPage(current, OVERDUE_PAGE_PARAM, page))}
      />
      <DueSoonSection
        dueSoonDays={overview.data?.dueSoonDays ?? null}
        page={state.dueSoonPage}
        onPageChange={(page) => update((current) => withPage(current, DUE_SOON_PAGE_PARAM, page))}
      />
      <ProjectProgressSection
        page={state.projectPage}
        onPageChange={(page) => update((current) => withPage(current, PROJECT_PAGE_PARAM, page))}
      />
    </Stack>
  );
}
