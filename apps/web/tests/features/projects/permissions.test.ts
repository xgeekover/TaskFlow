import { describe, expect, it } from 'vitest';

import { canManageProject, canWriteTasks, isProjectManager } from '@/features/projects/permissions';
import { canRemoveMember } from '@/features/workspaces/permissions';

describe('project permissions shown by the UI (requirements §4.1, D-013, D-013a)', () => {
  it.each([
    ['MANAGER', false, { manage: true, writeTasks: true }],
    ['MEMBER', false, { manage: false, writeTasks: true }],
    ['VIEWER', false, { manage: false, writeTasks: false }],
    // An archived project is read-only for everyone (D-018); only restoring remains, for managers.
    ['MANAGER', true, { manage: false, writeTasks: false }],
    ['MEMBER', true, { manage: false, writeTasks: false }],
  ] as const)('%s, archived %s', (myRole, archived, expected) => {
    const project = { myRole, archived };
    expect({ manage: canManageProject(project), writeTasks: canWriteTasks(project) }).toEqual(expected);
    expect(isProjectManager(project)).toBe(myRole === 'MANAGER');
  });
});

describe('removing workspace members (FR-008, A-02)', () => {
  it.each([
    ['OWNER', 'OWNER', true],
    ['OWNER', 'ADMIN', true],
    ['ADMIN', 'MEMBER', true],
    ['ADMIN', 'ADMIN', true],
    ['ADMIN', 'OWNER', false],
    ['MEMBER', 'MEMBER', false],
  ] as const)('%s removing %s → %s', (myRole, targetRole, allowed) => {
    expect(canRemoveMember({ type: 'TEAM', myRole }, targetRole)).toBe(allowed);
  });

  it('is never offered in a PERSONAL workspace', () => {
    expect(canRemoveMember({ type: 'PERSONAL', myRole: 'OWNER' }, 'MEMBER')).toBe(false);
  });
});
