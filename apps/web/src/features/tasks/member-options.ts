import type { ProjectMember, ProjectRole } from '@/features/projects/api';
import { memberOptionLabel } from '@/features/workspaces/member-label';

import type { UserSummary } from './api';

export interface MemberOption {
  value: string;
  label: string;
}

/** Roles that can be a task's assignee: explicit MANAGER/MEMBER members, never VIEWER (D-020, FR-187). */
const ASSIGNABLE_ROLES: readonly ProjectRole[] = ['MANAGER', 'MEMBER'];

function toOption(member: ProjectMember): MemberOption {
  return { value: member.userId, label: memberOptionLabel(member) };
}

/**
 * People already on the task stay selectable even if the member list no longer offers them (it was loaded earlier,
 * or the person changed role meanwhile) — the select must be able to show the current value.
 */
function withCurrent(options: MemberOption[], current: readonly UserSummary[]): MemberOption[] {
  const missing = current
    .filter((user) => !options.some((option) => option.value === user.id))
    .map((user) => ({ value: user.id, label: user.displayName }));
  return [...options, ...missing];
}

/** Assignee candidates: MANAGER/MEMBER members (AC-187), plus the current assignee. */
export function assigneeOptions(members: readonly ProjectMember[], current: UserSummary | null): MemberOption[] {
  const options = members.filter((member) => ASSIGNABLE_ROLES.includes(member.role)).map(toOption);
  return withCurrent(options, current ? [current] : []);
}

/** Participant candidates: every explicit member, whatever the role (D-020), plus the current participants. */
export function participantOptions(members: readonly ProjectMember[], current: readonly UserSummary[]): MemberOption[] {
  return withCurrent(members.map(toOption), current);
}
