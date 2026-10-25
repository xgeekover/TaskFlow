import type { components } from '@/api/generated/schema';

type CurrentUser = components['schemas']['CurrentUser'];
type Workspace = components['schemas']['Workspace'];
type WorkspaceMember = components['schemas']['WorkspaceMember'];
type WorkspaceMemberPage = components['schemas']['WorkspaceMemberPage'];

/** Test-only data in the contract's shapes (never used by the app itself — requirements §10). */
export const USER: CurrentUser = {
  id: '0192f5d0-0000-7000-8000-0000000000a1',
  email: 'member@example.com',
  displayName: '홍길동',
  locale: 'ko',
  timeZone: 'Asia/Seoul',
  personalWorkspaceId: '0192f5d0-0000-7000-8000-0000000000b1',
  version: 3,
  createdAt: '2026-10-25T03:00:00Z',
  updatedAt: '2026-10-25T03:00:00Z',
};

export const PERSONAL_WORKSPACE: Workspace = {
  id: USER.personalWorkspaceId,
  type: 'PERSONAL',
  name: 'Personal',
  description: null,
  myRole: 'OWNER',
  memberCount: 1,
  version: 0,
  createdAt: '2026-10-25T03:00:00Z',
  updatedAt: '2026-10-25T03:00:00Z',
};

export const TEAM_WORKSPACE_ID = '0192f5d0-0000-7000-8000-0000000000c1';

export function teamWorkspace(overrides: Partial<Workspace> = {}): Workspace {
  return {
    id: TEAM_WORKSPACE_ID,
    type: 'TEAM',
    name: '디자인팀',
    description: '디자인 작업 공간',
    myRole: 'OWNER',
    memberCount: 2,
    version: 4,
    createdAt: '2026-10-25T03:00:00Z',
    updatedAt: '2026-10-25T03:00:00Z',
    ...overrides,
  };
}

export const OTHER_MEMBER_ID = '0192f5d0-0000-7000-8000-0000000000a2';

export function member(overrides: Partial<WorkspaceMember> = {}): WorkspaceMember {
  return {
    userId: OTHER_MEMBER_ID,
    email: 'kim@example.com',
    displayName: '김철수',
    role: 'MEMBER',
    joinedAt: '2026-10-25T15:30:00Z',
    version: 1,
    ...overrides,
  };
}

/** The signed-in user as a member row. */
export function meAsMember(overrides: Partial<WorkspaceMember> = {}): WorkspaceMember {
  return member({
    userId: USER.id,
    email: USER.email,
    displayName: USER.displayName,
    role: 'OWNER',
    version: 0,
    ...overrides,
  });
}

export function memberPage(items: WorkspaceMember[], overrides: Partial<WorkspaceMemberPage> = {}): WorkspaceMemberPage {
  return { items, page: 0, size: 20, totalElements: items.length, totalPages: 1, ...overrides };
}
