/**
 * E2E-09 마일스톤 및 의존성 관리 (testing-strategy §5.4) — AC-105, AC-121, AC-124 (AC-106) (FR-105, FR-121~126, D-022,
 * D-047, D-064, D-065, D-066, D-070). Korean and English (every flow runs in both since P8-T13).
 *
 * The project's manager creates milestone M1 on the milestones screen and links two tasks to it. A task X is linked to
 * another milestone M2: choosing it for M1 does not move it — before anything is sent the dialog names X's current
 * milestone and asks "unlink it and link here?" (D-070). "Back" leaves X in M2 (API); the server, asked directly, also
 * refuses with 409 `TASK_ALREADY_IN_MILESTONE` and moves nothing (AC-124). "Unlink and link" then takes X out of M2
 * and links it to M1. The milestone's progress follows its tasks (`taskCounts.progress` — done ÷ (total − cancelled)),
 * and the gantt marks M1 (FR-126). On the task pages A→B and B→C are added; C→A is refused as a cycle
 * (`DEPENDENCY_CYCLE`, AC-106) and the two dependencies stay; one dependency is removed. The API agrees at every step.
 */
import {
  apiWriteProblem,
  createMilestone,
  createProject,
  createTask,
  createTeamWorkspace,
  getTask,
  getTimeline,
  linkMilestoneTasks,
  type Milestone,
  milestoneTaskIds,
  newAccount,
  projectMilestones,
  register,
  type Task,
  taskDependencies,
  type WorkflowStatus,
  workflowStatuses,
} from './support/api';
import { checkScreen, expect, test } from './support/fixtures';
import { apiResponseTo, containing, openOptions, requestsDuring, shownDate, startingWith } from './support/ui';

/** `YYYY-MM-DD` plus whole days, on the UTC calendar. */
function addDays(isoDate: string, days: number): string {
  const [year = 0, month = 1, day = 1] = isoDate.split('-').map(Number);
  return new Date(Date.UTC(year, month - 1, day + days)).toISOString().slice(0, 10);
}

test.describe('E2E-09 milestones and dependencies', () => {
  test(
    'E2E-09 a manager creates a milestone, links tasks without moving one silently, follows progress on the list and the gantt, and manages dependencies',
    { tag: ['@E2E-09', '@AC-105', '@AC-106', '@AC-121', '@AC-124'] },
    async ({ page, t, lang, watch }, testInfo) => {
      const manager = newAccount('09', testInfo, '관리자');
      await register(page.request, manager, { locale: lang, timeZone: 'Asia/Seoul' });
      const workspace = await createTeamWorkspace(page.request, `E2E-09 ${manager.suffix}`);
      const project = await createProject(page.request, { workspaceId: workspace.id, name: `출시 계획 ${manager.suffix}` });
      expect(project.myRole, 'the actor manages the project').toBe('MANAGER');
      const statuses = await workflowStatuses(page.request, project.id);
      const statusOf = (category: WorkflowStatus['category']) => {
        const status = statuses.find((candidate) => candidate.category === category);
        if (!status) {
          throw new Error(`no ${category} status`);
        }
        return status;
      };
      // Dates from the server's today, far from it (§3.4) — the gantt needs bars to draw the markers over.
      const today = (await getTimeline(page.request, project.id)).today;
      const day = (n: number) => addDays(today, n);
      const titled = (title: string) => `${title} ${manager.suffix}`;
      const seed = (title: string, category: WorkflowStatus['category'], start: number, due: number) =>
        createTask(page.request, project.id, {
          title: titled(title),
          statusId: statusOf(category).id,
          startDate: day(start),
          dueDate: day(due),
        });
      // A is done, B and C not started, X in progress: M1's progress becomes 1/2, then 1/3.
      const a = await seed('로그인 화면', 'DONE', 6, 8);
      const b = await seed('결제 연동', 'NOT_STARTED', 9, 12);
      const c = await seed('알림 발송', 'NOT_STARTED', 13, 15);
      const x = await seed('약관 개정', 'IN_PROGRESS', 7, 10);
      const m2 = await createMilestone(page.request, project.id, { name: titled('정식 출시'), dueDate: day(40) });
      await linkMilestoneTasks(page.request, m2.id, [x.id]);
      expect((await getTask(page.request, x.id)).milestone?.id, 'X starts in M2').toBe(m2.id);

      const m1Name = titled('베타 출시');
      const m1Due = day(20);
      const table = page.getByRole('table', { name: t('milestone:list.tableCaption') });
      const rowOf = (name: string) =>
        table.getByRole('row').filter({ has: page.getByRole('rowheader', { name: startingWith(name) }) });
      const panel = page.getByRole('region', { name: t('milestone:tasks.title', { name: m1Name }) });
      const panelTasks = panel
        .getByRole('table', { name: t('milestone:tasks.tableCaption', { name: m1Name }) })
        .getByRole('rowheader');
      const linkDialog = page.getByRole('dialog', { name: t('milestone:link.title', { name: m1Name }) });
      const picker = linkDialog.getByRole('combobox', { name: t('milestone:link.tasks') });
      const linkButton = linkDialog.getByRole('button', { name: t('milestone:link.submit'), exact: true });
      const option = (name: string) => page.getByRole('listbox').getByRole('option', { name, exact: true });
      const xElsewhere = t('milestone:link.optionElsewhere', { title: x.title, milestone: m2.name });
      const progressText = (text: string) => `${t('project:progress.label')}${text}`;
      const percent = (ratio: number) =>
        page.evaluate(
          (value) => new Intl.NumberFormat('ko-KR', { style: 'percent', maximumFractionDigits: 0 }).format(value),
          ratio,
        );
      const milestoneOf = async (id: string): Promise<Milestone> => {
        const found = (await projectMilestones(page.request, project.id)).find((milestone) => milestone.id === id);
        if (!found) {
          throw new Error(`milestone ${id} not listed`);
        }
        return found;
      };

      const m1 = await test.step('the milestones screen lists M2; the manager creates M1', async () => {
        await page.goto(`/projects/${project.id}`);
        await page
          .getByRole('navigation', { name: t('project:detail.views') })
          .getByRole('link', { name: t('project:detail.viewMilestones'), exact: true })
          .click();
        await expect(page).toHaveURL(`/projects/${project.id}/milestones`);
        await expect(page.getByRole('heading', { level: 1, name: t('pages:projectMilestones.title') })).toBeVisible();
        await expect(rowOf(m2.name)).toContainText(t('milestone:list.taskCount', { count: 1 }));
        await checkScreen(page, 'milestones');

        await page.getByRole('button', { name: t('milestone:list.create'), exact: true }).click();
        const dialog = page.getByRole('dialog', { name: t('milestone:form.createTitle') });
        await expect(dialog).toBeVisible();
        await dialog.getByRole('textbox', { name: t('milestone:form.name'), exact: true }).fill(m1Name);
        // A required field's label ends with an asterisk (hidden from its accessible name): not an exact match.
        const due = dialog.getByLabel(t('milestone:form.dueDate'));
        await expect(due).toHaveAttribute('min', '1000-01-01');
        await expect(due).toHaveAttribute('max', '9999-12-31');
        await due.fill(m1Due);
        await dialog.getByRole('textbox', { name: t('milestone:form.description'), exact: true }).fill('공개 베타');
        await checkScreen(page, 'new milestone dialog');
        const created = await apiResponseTo(page, 'POST', `/api/v1/projects/${project.id}/milestones`, () =>
          dialog.getByRole('button', { name: t('milestone:form.submitCreate'), exact: true }).click(),
        );
        expect(created.status()).toBe(201);
        const milestone = (await created.json()) as Milestone;
        await expect(dialog).toBeHidden();
        await expect(page.getByRole('alert').filter({ hasText: t('milestone:form.created', { name: m1Name }) })).toBeVisible();
        // By due date: M1 (today + 20) before M2 (today + 40). New and empty: open, no progress yet ("—").
        await expect(table.getByRole('rowheader')).toHaveText([startingWith(m1Name), startingWith(m2.name)]);
        const row = rowOf(m1Name);
        await expect(row).toContainText(await shownDate(page, m1Due, lang));
        await expect(row).toContainText(t('milestone:status.OPEN'));
        await expect(row).toContainText(progressText(t('project:progress.none')));
        await expect(row).toContainText(t('milestone:list.taskCount', { count: 0 }));
        expect(await milestoneOf(milestone.id)).toMatchObject({
          name: m1Name,
          dueDate: m1Due,
          description: '공개 베타',
          status: 'OPEN',
          version: 0,
          taskCounts: { total: 0, progress: null },
        });
        return milestone;
      });
      const linkPath = `/api/v1/milestones/${m1.id}/tasks`;

      await test.step('link two tasks to M1', async () => {
        await rowOf(m1Name).getByRole('button', { name: t('milestone:list.showTasksFor', { name: m1Name }) }).click();
        await expect(panel).toContainText(t('milestone:tasks.empty'));
        await panel.getByRole('button', { name: t('milestone:tasks.link'), exact: true }).click();
        await expect(linkDialog).toBeVisible();
        const options = await openOptions(page, picker);
        // Every task of the project is offered; X with the milestone it is in now (TaskSummary.milestone — D-065).
        await expect
          .poll(async () => (await options.allTextContents()).sort())
          .toEqual([a.title, b.title, c.title, xElsewhere].sort());
        await option(a.title).click();
        await option(b.title).click();
        // The dropdown stays open for more; Escape closes only it (Mantine MultiSelect).
        await page.keyboard.press('Escape');
        await expect(page.getByRole('listbox')).toBeHidden();
        await expect(linkDialog).toBeVisible();
        const linked = await apiResponseTo(page, 'POST', linkPath, () => linkButton.click());
        expect(linked.status()).toBe(200);
        await expect(linkDialog).toBeHidden();
        await expect(page.getByRole('alert').filter({ hasText: t('milestone:link.done', { count: 2, name: m1Name }) })).toBeVisible();
        // Newest first (`listTasks` default order).
        await expect(panelTasks).toHaveText([b.title, a.title]);
        // One of two done: 50 %.
        await expect(rowOf(m1Name)).toContainText(progressText(await percent(0.5)));
        await expect(rowOf(m1Name)).toContainText(t('milestone:list.taskCount', { count: 2 }));
        expect(await milestoneTaskIds(page.request, project.id, m1.id)).toEqual([a.id, b.id].sort());
        expect((await milestoneOf(m1.id)).taskCounts).toMatchObject({ total: 2, done: 1, progress: 0.5 });
        await checkScreen(page, 'milestone with its linked tasks');
      });

      await test.step('X is in M2: linking it to M1 asks first, sends nothing, and "back" leaves it in M2', async () => {
        await panel.getByRole('button', { name: t('milestone:tasks.link'), exact: true }).click();
        await expect(linkDialog).toBeVisible();
        await openOptions(page, picker);
        await option(xElsewhere).click();
        await page.keyboard.press('Escape');
        await expect(page.getByRole('listbox')).toBeHidden();
        const question = linkDialog.getByText(t('milestone:link.confirmQuestion'));
        const unlinks = await requestsDuring(
          page,
          'DELETE',
          `/api/v1/milestones/${m2.id}/tasks/${x.id}`,
          async () => {
            const links = await requestsDuring(
              page,
              'POST',
              linkPath,
              () => linkButton.click(),
              () => expect(question).toBeVisible(),
            );
            expect(links, 'no link request before the answer').toEqual([]);
          },
          () => expect(question).toBeVisible(),
        );
        expect(unlinks, 'no unlink request before the answer').toEqual([]);
        await expect(linkDialog).toContainText(t('milestone:link.confirmTitle'));
        await expect(linkDialog).toContainText(t('milestone:link.confirmItem', { title: x.title, milestone: m2.name }));
        await checkScreen(page, 'link dialog asking to move a task');

        await linkDialog.getByRole('button', { name: t('milestone:link.back'), exact: true }).click();
        await expect(question).toBeHidden();
        await expect(linkButton).toBeVisible();
        expect((await getTask(page.request, x.id)).milestone?.id, 'X is still in M2').toBe(m2.id);
        expect(await milestoneTaskIds(page.request, project.id, m2.id)).toEqual([x.id]);

        // The server never moves it on its own either (D-047, AC-124): 409, and X stays in M2.
        const problem = await apiWriteProblem(page.request, 'POST', `/milestones/${m1.id}/tasks`, { taskIds: [x.id] }, 409);
        expect(problem.code).toBe('TASK_ALREADY_IN_MILESTONE');
        expect((await getTask(page.request, x.id)).milestone?.id, 'X is still in M2').toBe(m2.id);
        expect(await milestoneTaskIds(page.request, project.id, m1.id)).toEqual([a.id, b.id].sort());
      });

      await test.step('"unlink and link": X leaves M2 and joins M1', async () => {
        await linkButton.click();
        const confirm = linkDialog.getByRole('button', { name: t('milestone:link.confirmSubmit'), exact: true });
        await expect(confirm).toBeVisible();
        const unlinked = page.waitForResponse(
          (response) =>
            response.request().method() === 'DELETE' &&
            new URL(response.url()).pathname === `/api/v1/milestones/${m2.id}/tasks/${x.id}`,
        );
        const linked = await apiResponseTo(page, 'POST', linkPath, () => confirm.click());
        expect((await unlinked).status()).toBe(204);
        expect(linked.status()).toBe(200);
        await expect(linkDialog).toBeHidden();
        await expect(page.getByRole('alert').filter({ hasText: t('milestone:link.done', { count: 1, name: m1Name }) })).toBeVisible();
        await expect(panelTasks).toHaveText([x.title, b.title, a.title]);
        expect((await getTask(page.request, x.id)).milestone?.id).toBe(m1.id);
        expect(await milestoneTaskIds(page.request, project.id, m2.id)).toEqual([]);
        expect(await milestoneTaskIds(page.request, project.id, m1.id)).toEqual([a.id, b.id, x.id].sort());
      });

      await test.step('the progress follows the tasks: M1 one of three done, M2 none', async () => {
        await expect(rowOf(m1Name)).toContainText(progressText(await percent(1 / 3)));
        await expect(rowOf(m1Name)).toContainText(t('milestone:list.taskCount', { count: 3 }));
        await expect(rowOf(m2.name)).toContainText(progressText(t('project:progress.none')));
        await expect(rowOf(m2.name)).toContainText(t('milestone:list.taskCount', { count: 0 }));
        const counts = (await milestoneOf(m1.id)).taskCounts;
        expect(counts).toMatchObject({ total: 3, notStarted: 1, inProgress: 1, done: 1, cancelled: 0 });
        expect(counts.progress).toBeCloseTo(1 / 3, 6);
        expect((await milestoneOf(m2.id)).taskCounts).toMatchObject({ total: 0, progress: null });
      });

      await test.step('the gantt marks M1 at its due date (FR-126)', async () => {
        await page
          .getByRole('navigation', { name: t('project:detail.views') })
          .getByRole('link', { name: t('project:detail.viewTimeline'), exact: true })
          .click();
        await expect(page).toHaveURL(`/projects/${project.id}/timeline`);
        const legend = page.getByRole('region', { name: t('timeline:milestones.title', { count: 2 }) });
        const m1Date = await shownDate(page, m1Due, lang);
        await expect(legend.getByRole('listitem')).toHaveText([
          t('timeline:milestones.item', { name: m1Name, date: m1Date }),
          t('timeline:milestones.item', { name: m2.name, date: await shownDate(page, m2.dueDate, lang) }),
        ]);
        // The marker on the chart's axis: icon and name, its target date in its title.
        const marker = page.getByTitle(t('timeline:milestones.marker', { name: m1Name, date: m1Date }), { exact: true });
        await expect(marker).toBeVisible();
        await expect(marker).toHaveText(m1Name);
        await expect(marker.locator('svg'), 'an icon goes with the name').toHaveCount(1);
        await checkScreen(page, 'gantt with milestones');
        const timeline = await getTimeline(page.request, project.id);
        expect(timeline.milestones.map((milestone) => [milestone.id, milestone.dueDate])).toEqual([
          [m1.id, m1Due],
          [m2.id, m2.dueDate],
        ]);
        expect(timeline.milestones[0]?.taskCounts, 'the same counts as the milestones list (D-064)').toEqual(
          (await milestoneOf(m1.id)).taskCounts,
        );
      });

      const dependencies = page.getByRole('region', { name: t('dependency:title'), exact: true });
      const predecessorPicker = dependencies.getByRole('combobox', { name: t('dependency:add.picker'), exact: true });
      const removeButton = (other: Task) =>
        dependencies.getByRole('button', { name: t('dependency:removeFor', { title: other.title }), exact: true });
      const addPredecessor = async (task: Task, predecessor: Task, expectedStatus: number) => {
        await page.goto(`/tasks/${task.id}`);
        await expect(page.getByRole('heading', { level: 1, name: task.title })).toBeVisible();
        await openOptions(page, predecessorPicker);
        await option(predecessor.title).click();
        await expect(predecessorPicker).toHaveValue(predecessor.title);
        const added = await apiResponseTo(page, 'POST', `/api/v1/tasks/${task.id}/dependencies`, () =>
          dependencies.getByRole('button', { name: t('dependency:add.submit'), exact: true }).click(),
        );
        expect(added.status()).toBe(expectedStatus);
        return added;
      };

      await test.step('on the task pages: A → B, then B → C', async () => {
        await addPredecessor(b, a, 201);
        await expect(page.getByRole('alert').filter({ hasText: t('dependency:add.added', { title: a.title }) })).toBeVisible();
        await expect(dependencies.getByRole('link', { name: a.title, exact: true })).toBeVisible();
        await expect(removeButton(a)).toBeVisible();
        // The task page names its milestone too (TaskSummary.milestone).
        await expect(page.getByRole('region', { name: t('milestone:task.title'), exact: true })).toContainText(
          t('milestone:task.current', { name: m1Name }),
        );
        await addPredecessor(c, b, 201);
        await expect(page.getByRole('alert').filter({ hasText: t('dependency:add.added', { title: b.title }) })).toBeVisible();
        await expect(dependencies.getByRole('link', { name: b.title, exact: true })).toBeVisible();
        await checkScreen(page, 'task dependencies');

        const ofB = await taskDependencies(page.request, b.id);
        expect(ofB.predecessors.map((edge) => edge.predecessorTaskId)).toEqual([a.id]);
        expect(ofB.successors.map((edge) => edge.successorTaskId)).toEqual([c.id]);
      });

      await test.step('C → A would close a cycle: refused under the picker, the two dependencies stay', async () => {
        watch.allowApiError('POST', new RegExp(`^/api/v1/tasks/${a.id}/dependencies$`), 422);
        const refused = await addPredecessor(a, c, 422);
        expect(((await refused.json()) as { code: string }).code).toBe('DEPENDENCY_CYCLE');
        await expect(predecessorPicker).toHaveAttribute('aria-invalid', 'true');
        await expect(predecessorPicker).toHaveAccessibleDescription(containing(t('apiErrors:code.DEPENDENCY_CYCLE')));
        await expect(dependencies).toContainText(t('dependency:noPredecessors'));
        await expect(removeButton(b), 'A → B is still listed on A').toBeVisible();
        await checkScreen(page, 'task dependencies refusing a cycle');

        const ofA = await taskDependencies(page.request, a.id);
        expect(ofA.predecessors).toEqual([]);
        expect(ofA.successors.map((edge) => edge.successorTaskId)).toEqual([b.id]);
        const timeline = await getTimeline(page.request, project.id);
        expect(
          timeline.dependencies.map((edge) => `${edge.predecessorTaskId}→${edge.successorTaskId}`).sort(),
          'A → B and B → C, nothing else',
        ).toEqual([`${a.id}→${b.id}`, `${b.id}→${c.id}`].sort());
      });

      await test.step("remove A → B from A's page; the API has only B → C left", async () => {
        const [edge] = (await taskDependencies(page.request, a.id)).successors;
        const removed = await apiResponseTo(page, 'DELETE', `/api/v1/tasks/${a.id}/dependencies/${edge?.id ?? ''}`, () =>
          removeButton(b).click(),
        );
        expect(removed.status()).toBe(204);
        await expect(page.getByRole('alert').filter({ hasText: t('dependency:removed', { title: b.title }) })).toBeVisible();
        await expect(dependencies).toContainText(t('dependency:noSuccessors'));
        await expect(dependencies.getByRole('link', { name: b.title, exact: true })).toHaveCount(0);

        expect(await taskDependencies(page.request, a.id)).toEqual({ predecessors: [], successors: [] });
        const ofB = await taskDependencies(page.request, b.id);
        expect(ofB.predecessors).toEqual([]);
        expect(ofB.successors.map((dependency) => dependency.successorTaskId)).toEqual([c.id]);
      });
    },
  );
});
