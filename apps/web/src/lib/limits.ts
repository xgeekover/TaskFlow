/**
 * Input limits of the request schemas in `contracts/openapi.yaml` (plus the D-012 password byte limit).
 * openapi-typescript emits types only, so the numbers are repeated here exactly once: form schemas use these
 * constants and validation messages interpolate them (`{{passwordMax}}`), so no limit is written twice.
 */
export const LIMITS = {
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
} as const;

/** Interpolation values available to every validation and error message. */
export type LimitValues = typeof LIMITS;
