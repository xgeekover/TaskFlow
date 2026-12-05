/**
 * Input limits of the request schemas in `contracts/openapi.yaml` (plus the D-012 password byte limit).
 * openapi-typescript emits types only, so the numbers are repeated here exactly once: form schemas use these
 * constants and validation messages interpolate them (`{{passwordMax}}`), so no limit is written twice.
 * `tests/lib/limits.test.ts` compares every value with the contract.
 */
export const LIMITS = {
  /**
   * Dates in request bodies (task, project and milestone dates, DATE custom field values): the DB `DATE` range,
   * `YYYY-MM-DD` with a four-digit year (D-063). Date inputs take these as `min`/`max`; ISO dates compare as strings.
   */
  dateMin: '1000-01-01',
  dateMax: '9999-12-31',
  /** `RegisterRequest.email`, `LoginRequest.email`, `AddWorkspaceMemberRequest.email`. */
  emailMax: 254,
  /** `LoginRequest.password` / `ChangePasswordRequest.currentPassword`: only an upper bound, the policy is not re-checked. */
  loginPasswordMax: 128,
  /** New passwords (`RegisterRequest.password`, `newPassword`): 8–64 characters … */
  passwordMin: 8,
  passwordMax: 64,
  /** … and at most 72 UTF-8 bytes, the BCrypt limit (D-012). */
  passwordMaxBytes: 72,
  displayNameMax: 50,
  timeZoneMax: 64,
  workspaceNameMax: 100,
  workspaceDescriptionMax: 1000,
  /** `q` search parameter. */
  searchQueryMax: 100,
  /** Workspaces one user may belong to, PERSONAL included (D-048 A-23). */
  workspacesPerUserMax: 100,
  /** Members of one workspace (D-048 A-23). */
  workspaceMembersMax: 1000,
  /** `CreateProjectRequest.name` / `UpdateProjectRequest.name`. */
  projectNameMax: 100,
  /** `CreateProjectRequest.description` / `UpdateProjectRequest.description`. */
  projectDescriptionMax: 5000,
  /** Explicit members of one project (D-048 A-23). */
  projectMembersMax: 1000,
  /** `CreateTeamRequest.name` / `UpdateTeamRequest.name`. */
  teamNameMax: 100,
  /** `CreateTeamRequest.description` / `UpdateTeamRequest.description`. */
  teamDescriptionMax: 1000,
  /** Teams of one workspace — teams are never deleted, so every team counts (D-048 A-23, D-044). */
  teamsPerWorkspaceMax: 200,
  /** `CreateTaskRequest.title` / `UpdateTaskRequest.title`. */
  taskTitleMax: 200,
  /** `CreateTaskRequest.description` / `UpdateTaskRequest.description`. */
  taskDescriptionMax: 20000,
  /** `participantIds` of a task (D-047: 50, the contract's `maxItems`). */
  taskParticipantsMax: 50,
  /** Subtasks of one parent task, archived ones included (D-049). */
  subtasksPerTaskMax: 200,
  /** `CreateWorkflowStatusRequest.nameKo`/`nameEn` / `UpdateWorkflowStatusRequest.nameKo`/`nameEn`. */
  statusNameMax: 50,
  /** Active (not archived) workflow statuses of one project (D-048 A-23, FR-145). */
  activeStatusesMax: 30,
  /** `fieldKey` length, from the contract pattern `^[a-z][a-z0-9_]{1,49}$` (one letter + 1–49 more). */
  customFieldKeyMin: 2,
  customFieldKeyMax: 50,
  /** `CreateCustomFieldRequest.name` / `UpdateCustomFieldRequest.name`. */
  customFieldNameMax: 100,
  /** `CreateCustomFieldOptionRequest.label` / `UpdateCustomFieldOptionRequest.label`. */
  customFieldOptionLabelMax: 100,
  /** Active (not archived) custom fields of one project (D-021a). */
  activeCustomFieldsMax: 50,
  /** Active options of one select field (D-048 A-23); also the `maxItems` of a new field's first options. */
  activeOptionsPerFieldMax: 100,
  /** `TextCustomFieldValueInput.value`. */
  customFieldTextMax: 5000,
  /** `MultiSelectCustomFieldValueInput.value` — at most 50 options per value. */
  customFieldMultiSelectMax: 50,
  /** NUMBER values: at most 15 significant digits and 9 digits after the point (D-021b). */
  customFieldNumberDigitsMax: 15,
  customFieldNumberFractionMax: 9,
  /** `CustomFieldSettingsInput.decimalPlaces` — the display hint of a NUMBER field. */
  customFieldDecimalPlacesMax: 9,
  /** `CreateMilestoneRequest.name` / `UpdateMilestoneRequest.name`. */
  milestoneNameMax: 100,
  /** `CreateMilestoneRequest.description` / `UpdateMilestoneRequest.description`. */
  milestoneDescriptionMax: 2000,
  /** Active (not archived) milestones of one project (D-048 A-23); restoring one counts too. */
  activeMilestonesMax: 500,
  /** Dependencies of one task — predecessors and successors together, archived counterparts included (D-049). */
  dependenciesPerTaskMax: 100,
  /** `LinkMilestoneTasksRequest.taskIds` — tasks linked to a milestone in one request. */
  milestoneLinkTasksMax: 100,
  /**
   * Tasks in one board or timeline response (D-011). It is a response limit, not a data limit (D-048 A-04): beyond it
   * the response is `truncated` and the list view (pages) shows everything.
   */
  viewTasksMax: 2000,
  /** `sort` keys of one list or board request (`TaskSort`, `BoardSort`); the server always adds `id` last. */
  sortKeysMax: 3,
  /** `statusId` filter values (`TaskStatusIdQuery`). */
  statusFilterMax: 50,
  /** `assigneeId` filter values (`TaskAssigneeIdQuery`); `unassigned` is a flag of its own. */
  assigneeFilterMax: 50,
  /** `priority` filter values (`TaskPriorityQuery`) — each of the five priorities once. */
  priorityFilterMax: 5,
  /** `CreateCommentRequest.body` / `UpdateCommentRequest.body` — plain text (D-024). */
  commentBodyMax: 10000,
  /** Replies of one top-level comment, deleted ones included (D-049). */
  repliesPerCommentMax: 500,
  /** One uploaded file, in MB (`uploadTaskAttachment` — exactly this much is allowed, more is 413). */
  attachmentFileMaxMb: 20,
  /** Attachments of one task that are not deleted, comment attachments included (D-048 A-23). */
  taskAttachmentsMax: 100,
  /** Attachments of one comment that are not deleted (D-048 A-23). */
  commentAttachmentsMax: 10,
  /** `WikiPageTitle` (create and rename): 1–200 code points after trimming (FR-350). */
  wikiPageTitleMax: 200,
  /** Live files of one wiki page (FR-355 — `uploadWikiPageFile` 422 `LIMIT_EXCEEDED` beyond, `WikiFileList` maxItems). */
  wikiPageFilesMax: 100,
} as const;

/**
 * {@link LIMITS.attachmentFileMaxMb} in bytes — the server's `DataSize` megabyte (1024 × 1024). The screen refuses a
 * larger file before sending it; the server still decides (413).
 */
export const ATTACHMENT_FILE_MAX_BYTES = LIMITS.attachmentFileMaxMb * 1024 * 1024;

/** Interpolation values available to every validation and error message. */
export type LimitValues = typeof LIMITS;
