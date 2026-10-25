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
} as const;

/** Interpolation values available to every validation and error message. */
export type LimitValues = typeof LIMITS;
