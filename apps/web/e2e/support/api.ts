/**
 * API helpers for test data and for re-reading state after a UI step (testing-strategy §3.4 "api.ts", §5.4 "UI 단언 +
 * API 단언"). Requests go through the same origin as the browser (`baseURL` + relative `/api/v1/...` → Vite proxy), so
 * a `BrowserContext.request` shares the browser's session cookie — registering with it signs that browser in.
 *
 * Writes carry the CSRF token from `GET /auth/csrf` in `X-XSRF-TOKEN` (contract `getCsrfToken`); a token is fetched
 * before every write because sign-in, registration and sign-out rotate it, and a 403 `CSRF_INVALID` is retried once
 * with a fresh token — the same rule as the app's transport.
 */
import type { APIRequestContext, APIResponse, TestInfo } from '@playwright/test';

import type { components } from '../../src/api/generated/schema';

export type CurrentUser = components['schemas']['CurrentUser'];
export type Workspace = components['schemas']['Workspace'];
export type WorkspaceList = components['schemas']['WorkspaceList'];
export type WorkspaceMember = components['schemas']['WorkspaceMember'];
export type WorkspaceMemberPage = components['schemas']['WorkspaceMemberPage'];
export type RegisterRequest = components['schemas']['RegisterRequest'];
export type Problem = components['schemas']['Problem'];
export type Project = components['schemas']['Project'];
export type ProjectRole = components['schemas']['ProjectRole'];
export type ProjectMember = components['schemas']['ProjectMember'];
export type CreateProjectRequest = components['schemas']['CreateProjectRequest'];
export type WorkflowStatus = components['schemas']['WorkflowStatus'];
export type Task = components['schemas']['Task'];
export type TaskListItem = components['schemas']['TaskListItem'];
export type CreateTaskRequest = components['schemas']['CreateTaskRequest'];
export type CustomFieldDefinition = components['schemas']['CustomFieldDefinition'];
export type CreateCustomFieldRequest = components['schemas']['CreateCustomFieldRequest'];
export type Board = components['schemas']['Board'];
export type Timeline = components['schemas']['Timeline'];
export type WorkflowTransition = components['schemas']['WorkflowTransition'];
export type WorkflowTransitionConfig = components['schemas']['WorkflowTransitionConfig'];
export type TaskDependency = components['schemas']['TaskDependency'];
export type TaskDependencyList = components['schemas']['TaskDependencyList'];
export type Milestone = components['schemas']['Milestone'];
export type Comment = components['schemas']['Comment'];
export type CommentThread = components['schemas']['CommentThread'];
export type CommentThreadPage = components['schemas']['CommentThreadPage'];
export type Attachment = components['schemas']['Attachment'];
export type Notification = components['schemas']['Notification'];
export type NotificationPage = components['schemas']['NotificationPage'];
export type TaskActivity = components['schemas']['TaskActivity'];
export type TaskActivityPage = components['schemas']['TaskActivityPage'];
export type TaskCounts = components['schemas']['TaskCounts'];
export type TaskSummary = components['schemas']['TaskSummary'];
export type TaskSummaryPage = components['schemas']['TaskSummaryPage'];
export type DashboardOverview = components['schemas']['DashboardOverview'];
export type ProjectDashboard = components['schemas']['ProjectDashboard'];

const API = '/api/v1';

/** Same for every test account: only accounts on the reserved `.test` domain are created, never real addresses. */
export const TEST_PASSWORD = 'E2e-Passw0rd!';

/**
 * Identifies this run's data (DI-9). Set once in playwright.config.ts so every worker shares it; the fallback only
 * matters if a support module is used outside the runner.
 */
const RUN_ID = process.env['E2E_RUN_ID'] ?? Date.now().toString(36);
let sequence = 0;

export interface TestAccount {
  email: string;
  password: string;
  displayName: string;
  /** `<run>-<worker>-<n>`: unique per account, also usable to name the account's own data. */
  suffix: string;
}

/**
 * A new account name for one test: `e2e-<flow>-<run>-<worker>-<n>@taskflow.test` (DI-9). `.test` is reserved, so no
 * mail can ever be delivered for it. The display name carries the same suffix, which keeps rows and toasts unique.
 */
export function newAccount(flow: string, testInfo: TestInfo, displayNamePrefix: string): TestAccount {
  sequence += 1;
  const suffix = `${RUN_ID}-${testInfo.workerIndex}-${sequence}`;
  return {
    email: `e2e-${flow}-${suffix}@taskflow.test`,
    password: TEST_PASSWORD,
    displayName: `${displayNamePrefix} ${suffix}`,
    suffix,
  };
}

async function failure(response: APIResponse, what: string, expected: number): Promise<Error> {
  const body = await response.text();
  if (response.status() === 429) {
    return new Error(
      `${what}: 429 RATE_LIMITED. The API on :8091 runs with the default D-047 limits; stop it and let ` +
        `Playwright start it (e2e/support/start-api.ts raises the limits) or start it with \`npm run e2e:api\`.`,
    );
  }
  // Problem bodies never contain the submitted values, so they are safe to show.
  return new Error(`${what}: expected HTTP ${expected}, got ${response.status()} ${body}`);
}

async function problemCode(response: APIResponse): Promise<string | null> {
  try {
    return ((await response.json()) as Partial<Problem>).code ?? null;
  } catch {
    return null;
  }
}

async function csrfHeaders(request: APIRequestContext): Promise<Record<string, string>> {
  const response = await request.get(`${API}/auth/csrf`);
  if (response.status() !== 200) {
    throw await failure(response, 'GET /auth/csrf', 200);
  }
  const { headerName, token } = (await response.json()) as components['schemas']['CsrfToken'];
  return { [headerName]: token };
}

type WriteMethod = 'POST' | 'PATCH' | 'PUT' | 'DELETE';

/** A write with CSRF, retried once with a fresh token on 403 `CSRF_INVALID`; the response whatever its status. */
async function write(request: APIRequestContext, method: WriteMethod, path: string, data: unknown) {
  const send = async () =>
    request.fetch(`${API}${path}`, {
      method,
      headers: await csrfHeaders(request),
      ...(data === undefined ? {} : { data }),
    });
  let response = await send();
  if (response.status() === 403 && (await problemCode(response)) === 'CSRF_INVALID') {
    response = await send();
  }
  return response;
}

async function expectWrite<T>(
  request: APIRequestContext,
  method: WriteMethod,
  path: string,
  data: unknown,
  expected: number,
): Promise<T> {
  const response = await write(request, method, path, data);
  if (response.status() !== expected) {
    throw await failure(response, `${method} ${path}`, expected);
  }
  return (response.status() === 204 ? undefined : await response.json()) as T;
}

/** `POST` with CSRF. Resolves the parsed body (undefined for 204) or throws when the status is not `expected`. */
export async function apiPost<T>(
  request: APIRequestContext,
  path: string,
  data: unknown,
  expected: number,
): Promise<T> {
  return expectWrite<T>(request, 'POST', path, data, expected);
}

export async function apiPatch<T>(request: APIRequestContext, path: string, data: unknown, expected = 200): Promise<T> {
  return expectWrite<T>(request, 'PATCH', path, data, expected);
}

/**
 * A write that is expected to be refused — what a client that ignores the screen would send (testing-strategy §5.4:
 * the UI may not offer the choice, the server must still say no). Resolves the problem body for the given status.
 */
export async function apiWriteProblem(
  request: APIRequestContext,
  method: WriteMethod,
  path: string,
  data: unknown,
  expected: number,
): Promise<Problem> {
  const response = await write(request, method, path, data);
  if (response.status() !== expected) {
    throw await failure(response, `${method} ${path}`, expected);
  }
  return (await response.json()) as Problem;
}

export async function apiGet<T>(request: APIRequestContext, path: string): Promise<T> {
  const response = await request.get(`${API}${path}`);
  if (response.status() !== 200) {
    throw await failure(response, `GET ${path}`, 200);
  }
  return (await response.json()) as T;
}

/** `GET` that is expected to fail: the problem body (RFC 9457 + `code`, D-010) for the given status. */
export async function apiGetProblem(request: APIRequestContext, path: string, expected: number): Promise<Problem> {
  const response = await request.get(`${API}${path}`);
  if (response.status() !== expected) {
    throw await failure(response, `GET ${path}`, expected);
  }
  return (await response.json()) as Problem;
}

/** Registers the account (201 signs this request context in). */
export async function register(
  request: APIRequestContext,
  account: TestAccount,
  options: Pick<RegisterRequest, 'locale' | 'timeZone'>,
): Promise<CurrentUser> {
  const body: RegisterRequest = {
    email: account.email,
    password: account.password,
    displayName: account.displayName,
    ...options,
  };
  return apiPost<CurrentUser>(request, '/auth/register', body, 201);
}

/**
 * Signs this request context in as an account with a **fixed** address: registers it (201), or — when it exists
 * already (409 `EMAIL_ALREADY_REGISTERED`) — signs in with the same password (200). For the E2E system administrators
 * (D-147), whose addresses are fixed by the API's setting: an API reused across runs keeps its database (DI-9), so
 * the account may be there from an earlier run.
 */
export async function registerOrSignIn(
  request: APIRequestContext,
  account: TestAccount,
  options: Pick<RegisterRequest, 'locale' | 'timeZone'>,
): Promise<CurrentUser> {
  const body: RegisterRequest = {
    email: account.email,
    password: account.password,
    displayName: account.displayName,
    ...options,
  };
  const response = await write(request, 'POST', '/auth/register', body);
  if (response.status() === 201) {
    return (await response.json()) as CurrentUser;
  }
  if (response.status() === 409 && (await problemCode(response)) === 'EMAIL_ALREADY_REGISTERED') {
    return apiPost<CurrentUser>(request, '/auth/login', { email: account.email, password: account.password }, 200);
  }
  throw await failure(response, 'POST /auth/register', 201);
}

/**
 * Spends a password-reset token (contract `confirmPasswordReset`) and resolves the status whatever it is: 204, or 400
 * `PASSWORD_RESET_TOKEN_INVALID` when it was spent already. For a test that must not leave a live token behind; the
 * token never goes into a message.
 */
export async function confirmPasswordReset(request: APIRequestContext, token: string, newPassword: string): Promise<number> {
  return (await write(request, 'POST', '/auth/password-reset/confirm', { token, newPassword })).status();
}

export async function currentUser(request: APIRequestContext): Promise<CurrentUser> {
  return apiGet<CurrentUser>(request, '/auth/me');
}

export async function workspaces(request: APIRequestContext): Promise<Workspace[]> {
  return (await apiGet<WorkspaceList>(request, '/workspaces')).items;
}

export async function workspaceMembers(request: APIRequestContext, workspaceId: string): Promise<WorkspaceMember[]> {
  return (await apiGet<WorkspaceMemberPage>(request, `/workspaces/${workspaceId}/members?size=100`)).items;
}

/** A TEAM workspace owned by the signed-in user (contract `createWorkspace`). */
export async function createTeamWorkspace(request: APIRequestContext, name: string): Promise<Workspace> {
  return apiPost<Workspace>(request, '/workspaces', { name }, 201);
}

/** Adds a registered user to a workspace by email (contract `addWorkspaceMember`). */
export async function addWorkspaceMember(
  request: APIRequestContext,
  workspaceId: string,
  email: string,
  role: 'ADMIN' | 'MEMBER' = 'MEMBER',
): Promise<WorkspaceMember> {
  return apiPost<WorkspaceMember>(request, `/workspaces/${workspaceId}/members`, { email, role }, 201);
}

export async function removeWorkspaceMember(request: APIRequestContext, workspaceId: string, userId: string) {
  await expectWrite<undefined>(request, 'DELETE', `/workspaces/${workspaceId}/members/${userId}`, undefined, 204);
}

export async function createProject(request: APIRequestContext, body: CreateProjectRequest): Promise<Project> {
  return apiPost<Project>(request, '/projects', body, 201);
}

export async function getProject(request: APIRequestContext, projectId: string): Promise<Project> {
  return apiGet<Project>(request, `/projects/${projectId}`);
}

/** Active projects I can access in a workspace, oldest first. */
export async function workspaceProjects(request: APIRequestContext, workspaceId: string): Promise<Project[]> {
  const page = await apiGet<components['schemas']['ProjectPage']>(
    request,
    `/projects?workspaceId=${workspaceId}&size=100&sort=createdAt,asc`,
  );
  return page.items;
}

/** Explicit members, by display name (contract `listProjectMembers`). */
export async function projectMembers(request: APIRequestContext, projectId: string): Promise<ProjectMember[]> {
  return (await apiGet<components['schemas']['ProjectMemberList']>(request, `/projects/${projectId}/members`)).items;
}

export async function addProjectMember(
  request: APIRequestContext,
  projectId: string,
  userId: string,
  role: ProjectRole,
): Promise<ProjectMember> {
  return apiPost<ProjectMember>(request, `/projects/${projectId}/members`, { userId, role }, 201);
}

/** Active statuses in board order (contract `listWorkflowStatuses`). */
export async function workflowStatuses(request: APIRequestContext, projectId: string): Promise<WorkflowStatus[]> {
  return (await apiGet<components['schemas']['WorkflowStatusList']>(request, `/projects/${projectId}/workflow-statuses`))
    .items;
}

export async function createTask(
  request: APIRequestContext,
  projectId: string,
  body: CreateTaskRequest,
): Promise<Task> {
  return apiPost<Task>(request, `/projects/${projectId}/tasks`, body, 201);
}

export async function getTask(request: APIRequestContext, taskId: string): Promise<Task> {
  return apiGet<Task>(request, `/tasks/${taskId}`);
}

/** A project's active tasks, subtasks included (contract `listTasks`, newest first). */
export async function projectTasks(request: APIRequestContext, projectId: string): Promise<TaskListItem[]> {
  return (await apiGet<components['schemas']['TaskListItemPage']>(request, `/projects/${projectId}/tasks?size=100`))
    .items;
}

/**
 * A project's custom field definitions with their options, archived options included (contract `listCustomFields`):
 * the active fields, or with `includeArchived` the archived ones too — active first, then `position`.
 */
export async function customFields(
  request: APIRequestContext,
  projectId: string,
  { includeArchived = false }: { includeArchived?: boolean } = {},
): Promise<CustomFieldDefinition[]> {
  const query = includeArchived ? '?includeArchived=true' : '';
  return (
    await apiGet<components['schemas']['CustomFieldDefinitionList']>(request, `/projects/${projectId}/custom-fields${query}`)
  ).items;
}

/** A custom field of the project, made by one of its managers (contract `createCustomField`). */
export async function createCustomField(
  request: APIRequestContext,
  projectId: string,
  body: CreateCustomFieldRequest,
): Promise<CustomFieldDefinition> {
  return apiPost<CustomFieldDefinition>(request, `/projects/${projectId}/custom-fields`, body, 201);
}

// ── Phase 5: views, schedules, dependencies, milestones ─────────────────────────────────────────────────────────

/** Archives a task with the version it has now (contract `archiveTask` — its subtasks go with it). */
export async function archiveTask(request: APIRequestContext, taskId: string): Promise<Task> {
  const { version } = await getTask(request, taskId);
  return apiPost<Task>(request, `/tasks/${taskId}/archive`, { version }, 200);
}

/** The board as the API gives it (contract `getBoard`): a column per active status, cards in board order. */
export async function getBoard(request: APIRequestContext, projectId: string): Promise<Board> {
  return apiGet<Board>(request, `/projects/${projectId}/board`);
}

/** The timeline as the API gives it (contract `getTimeline`) — `today` is the signed-in user's today (D-007). */
export async function getTimeline(request: APIRequestContext, projectId: string): Promise<Timeline> {
  return apiGet<Timeline>(request, `/projects/${projectId}/timeline`);
}

export type TaskTree = components['schemas']['TaskTree'];

/** The project's WBS tree as the API gives it (contract `getTaskTree`, D-131): pre-order nodes with `wbsCode`·`depth`. */
export async function getTaskTree(request: APIRequestContext, projectId: string): Promise<TaskTree> {
  return apiGet<TaskTree>(request, `/projects/${projectId}/task-tree`);
}

/**
 * Turns the project's transition rules on (or off) with exactly these allowed transitions, replacing what was there
 * (contract `replaceWorkflowTransitions` — a manager's request with the settings' current version).
 */
export async function replaceTransitions(
  request: APIRequestContext,
  projectId: string,
  enforceTransitions: boolean,
  transitions: WorkflowTransition[],
): Promise<WorkflowTransitionConfig> {
  const path = `/projects/${projectId}/workflow-transitions`;
  const { version } = await apiGet<WorkflowTransitionConfig>(request, path);
  return expectWrite<WorkflowTransitionConfig>(request, 'PUT', path, { version, enforceTransitions, transitions }, 200);
}

/** A task's predecessors and successors (contract `listTaskDependencies`). */
export async function taskDependencies(request: APIRequestContext, taskId: string): Promise<TaskDependencyList> {
  return apiGet<TaskDependencyList>(request, `/tasks/${taskId}/dependencies`);
}

/** `predecessorTaskId` → `successorTaskId` (contract `addTaskDependency`: the path's task is the successor). */
export async function addDependency(
  request: APIRequestContext,
  successorTaskId: string,
  predecessorTaskId: string,
): Promise<TaskDependency> {
  return apiPost<TaskDependency>(request, `/tasks/${successorTaskId}/dependencies`, { predecessorTaskId }, 201);
}

/** A milestone of the project (contract `createMilestone` — always OPEN, version 0). */
export async function createMilestone(
  request: APIRequestContext,
  projectId: string,
  body: components['schemas']['CreateMilestoneRequest'],
): Promise<Milestone> {
  return apiPost<Milestone>(request, `/projects/${projectId}/milestones`, body, 201);
}

/** The project's milestones that are not archived, by due date (contract `listMilestones`). */
export async function projectMilestones(request: APIRequestContext, projectId: string): Promise<Milestone[]> {
  return (await apiGet<components['schemas']['MilestoneList']>(request, `/projects/${projectId}/milestones`)).items;
}

/** Links tasks to a milestone, all or nothing (contract `linkMilestoneTasks`). */
export async function linkMilestoneTasks(
  request: APIRequestContext,
  milestoneId: string,
  taskIds: string[],
): Promise<Milestone> {
  return apiPost<Milestone>(request, `/milestones/${milestoneId}/tasks`, { taskIds }, 200);
}

/** The IDs of the tasks linked to a milestone that are not archived (contract `listTasks?milestoneId=`), sorted. */
export async function milestoneTaskIds(
  request: APIRequestContext,
  projectId: string,
  milestoneId: string,
): Promise<string[]> {
  const page = await apiGet<components['schemas']['TaskListItemPage']>(
    request,
    `/projects/${projectId}/tasks?milestoneId=${milestoneId}&size=100`,
  );
  return page.items.map((task) => task.id).sort();
}

// ── Phase 6: comments, attachments, notifications, activity history ─────────────────────────────────────────────

/** A file of a multipart part: its name, the part's Content-Type (the server ignores it — D-050) and its bytes. */
export interface UploadPart {
  name: string;
  mimeType: string;
  buffer: Buffer;
}

/**
 * A `multipart/form-data` upload with one `file` part (contract `uploadTaskAttachment`, `uploadCommentAttachment`) —
 * the CSRF token in the header only, like the app (D-012a), retried once on 403 `CSRF_INVALID`. The response whatever
 * its status.
 */
async function upload(request: APIRequestContext, path: string, file: UploadPart): Promise<APIResponse> {
  const send = async () =>
    request.post(`${API}${path}`, { headers: await csrfHeaders(request), multipart: { file } });
  let response = await send();
  if (response.status() === 403 && (await problemCode(response)) === 'CSRF_INVALID') {
    response = await send();
  }
  return response;
}

/** Uploads a file to `/tasks/{id}/attachments` or `/comments/{id}/attachments`; resolves the stored attachment. */
export async function uploadAttachment(request: APIRequestContext, path: string, file: UploadPart): Promise<Attachment> {
  const response = await upload(request, path, file);
  if (response.status() !== 201) {
    throw await failure(response, `POST ${path} (multipart)`, 201);
  }
  return (await response.json()) as Attachment;
}

/** An upload that is expected to be refused; resolves the problem body for the given status. */
export async function uploadProblem(
  request: APIRequestContext,
  path: string,
  file: UploadPart,
  expected: number,
): Promise<Problem> {
  const response = await upload(request, path, file);
  if (response.status() !== expected) {
    throw await failure(response, `POST ${path} (multipart)`, expected);
  }
  return (await response.json()) as Problem;
}

/** One page of a task's comment threads, oldest first, each with all its replies (contract `listComments`). */
export async function taskComments(request: APIRequestContext, taskId: string): Promise<CommentThreadPage> {
  return apiGet<CommentThreadPage>(request, `/tasks/${taskId}/comments?size=100`);
}

/** A comment, or with `parentCommentId` a reply (contract `createComment` — the author is the session's user). */
export async function createComment(
  request: APIRequestContext,
  taskId: string,
  body: string,
  parentCommentId?: string,
): Promise<Comment> {
  return apiPost<Comment>(request, `/tasks/${taskId}/comments`, { body, ...(parentCommentId ? { parentCommentId } : {}) }, 201);
}

/** Every attachment of a task that is not deleted, its comments' included, newest first (`listTaskAttachments`). */
export async function taskAttachments(request: APIRequestContext, taskId: string): Promise<Attachment[]> {
  return (await apiGet<components['schemas']['AttachmentList']>(request, `/tasks/${taskId}/attachments`)).items;
}

/** The bytes endpoints of an attachment, as the browser asks for them (same origin, the session's cookie). */
export function attachmentBytesPath(attachmentId: string, kind: 'preview' | 'download'): string {
  return `${API}/attachments/${attachmentId}/${kind}`;
}

/** My notifications, newest first (contract `listNotifications` — `createdAt desc, id desc`). */
export async function notifications(
  request: APIRequestContext,
  { unreadOnly = false }: { unreadOnly?: boolean } = {},
): Promise<Notification[]> {
  const query = unreadOnly ? '&unreadOnly=true' : '';
  return (await apiGet<NotificationPage>(request, `/notifications?size=100${query}`)).items;
}

/** The number the header badge shows (contract `getUnreadNotificationCount`). */
export async function unreadNotificationCount(request: APIRequestContext): Promise<number> {
  return (await apiGet<components['schemas']['UnreadNotificationCount']>(request, '/notifications/unread-count')).count;
}

/** A task's history, newest first (contract `listTaskActivities`). */
export async function taskActivities(request: APIRequestContext, taskId: string): Promise<TaskActivity[]> {
  return (await apiGet<TaskActivityPage>(request, `/tasks/${taskId}/activities?size=100`)).items;
}

// ── Phase 7: dashboards ─────────────────────────────────────────────────────────────────────────────────────────

/**
 * Archives a project with the version it has now (contract `archiveProject` — read-only from then on, and left out of
 * the default lists and every dashboard count, D-018).
 */
export async function archiveProject(request: APIRequestContext, projectId: string): Promise<Project> {
  const { version } = await getProject(request, projectId);
  return apiPost<Project>(request, `/projects/${projectId}/archive`, { version }, 200);
}

/**
 * My summary across every workspace (contract `getDashboardOverview`). Its `today` is the signed-in user's today in
 * their time zone (D-007) — the day every overdue / due-soon judgement of the dashboards is made against (D-081).
 */
export async function dashboardOverview(request: APIRequestContext): Promise<DashboardOverview> {
  return apiGet<DashboardOverview>(request, '/dashboard/overview');
}

/** One page of the tasks assigned to me (contract `listMyTasks`); `query` as the screen sends it, e.g. `dueSoon=true`. */
export async function myTasks(request: APIRequestContext, query = ''): Promise<TaskSummaryPage> {
  return apiGet<TaskSummaryPage>(request, `/dashboard/my-tasks${query ? `?${query}` : ''}`);
}

/** One page of the overdue tasks of every project I can access (contract `listOverdueTasks`), e.g. `assigneeId=…`. */
export async function overdueTasks(request: APIRequestContext, query = ''): Promise<TaskSummaryPage> {
  return apiGet<TaskSummaryPage>(request, `/dashboard/overdue${query ? `?${query}` : ''}`);
}

/** A project's counts by category, by status and by assignee from one answer (contract `getProjectDashboard`). */
export async function projectDashboard(request: APIRequestContext, projectId: string): Promise<ProjectDashboard> {
  return apiGet<ProjectDashboard>(request, `/dashboard/projects/${projectId}`);
}

/**
 * The projects of every workspace I can access, archived ones left out (contract `listProjects` without
 * `workspaceId` — what the dashboard's project cards show, each with its `taskCounts`).
 */
export async function accessibleProjects(request: APIRequestContext): Promise<Project[]> {
  return (await apiGet<components['schemas']['ProjectPage']>(request, '/projects?size=100')).items;
}


// ── Phase 9: wiki (tag `wiki` — ADR-013) ─────────────────────────────────────────────────────────────────────────

export type WikiPageSummary = components['schemas']['WikiPageSummary'];
export type WikiPage = components['schemas']['WikiPage'];
export type WikiDocument = components['schemas']['WikiDocument'];
export type WikiTrashEntry = components['schemas']['WikiTrashEntry'];
export type WikiFile = components['schemas']['WikiFile'];

/** A page of the workspace's wiki: at the root or under `parentId`, last among its siblings (contract `createWikiPage`). */
export async function createWikiPage(
  request: APIRequestContext,
  workspaceId: string,
  body: components['schemas']['CreateWikiPageRequest'],
): Promise<WikiPage> {
  return apiPost<WikiPage>(request, `/workspaces/${workspaceId}/wiki/pages`, body, 201);
}

/** Every live page of the workspace's wiki, flat: parents first, then `position` (contract `listWikiPages`). */
export async function wikiPages(request: APIRequestContext, workspaceId: string): Promise<WikiPageSummary[]> {
  return (await apiGet<components['schemas']['WikiPageList']>(request, `/workspaces/${workspaceId}/wiki/pages`)).items;
}

/** One page with its stored (canonical) document (contract `getWikiPage`). */
export async function getWikiPage(request: APIRequestContext, pageId: string): Promise<WikiPage> {
  return apiGet<WikiPage>(request, `/wiki/pages/${pageId}`);
}

/** Saves a whole document over the page's current version (contract `replaceWikiPageContent`). */
export async function replaceWikiPageContent(
  request: APIRequestContext,
  pageId: string,
  doc: WikiDocument,
): Promise<WikiPage> {
  const { version } = await getWikiPage(request, pageId);
  return expectWrite<WikiPage>(request, 'PUT', `/wiki/pages/${pageId}/content`, { version, doc }, 200);
}

/** The roots of the workspace's trashed groups, latest first (contract `listWikiTrash`). */
export async function wikiTrash(request: APIRequestContext, workspaceId: string): Promise<WikiTrashEntry[]> {
  return (await apiGet<components['schemas']['WikiTrashList']>(request, `/workspaces/${workspaceId}/wiki/trash`)).items;
}

/** A file uploaded to a page (contract `uploadWikiPageFile` — multipart `file`, the CSRF token in the header only). */
export async function uploadWikiFile(request: APIRequestContext, pageId: string, file: UploadPart): Promise<WikiFile> {
  const path = `/wiki/pages/${pageId}/files`;
  const response = await upload(request, path, file);
  if (response.status() !== 201) {
    throw await failure(response, `POST ${path} (multipart)`, 201);
  }
  return (await response.json()) as WikiFile;
}

/** The page's live files, newest first (contract `listWikiPageFiles`). */
export async function wikiPageFiles(request: APIRequestContext, pageId: string): Promise<WikiFile[]> {
  return (await apiGet<components['schemas']['WikiFileList']>(request, `/wiki/pages/${pageId}/files`)).items;
}

/** The bytes endpoints of a wiki file, as the page's links and images use them (same origin, the session's cookie). */
export function wikiFileBytesPath(fileId: string, kind: 'preview' | 'download'): string {
  return `${API}/wiki/files/${fileId}/${kind}`;
}
