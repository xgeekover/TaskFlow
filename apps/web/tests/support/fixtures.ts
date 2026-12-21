import type { components } from '@/api/generated/schema';

type CurrentUser = components['schemas']['CurrentUser'];
type Workspace = components['schemas']['Workspace'];
type WorkspaceMember = components['schemas']['WorkspaceMember'];
type WorkspaceMemberPage = components['schemas']['WorkspaceMemberPage'];
type AttachmentLimits = components['schemas']['AttachmentLimits'];

/** Test-only data in the contract's shapes (never used by the app itself — requirements §10). */
export const USER: CurrentUser = {
  id: '0192f5d0-0000-7000-8000-0000000000a1',
  email: 'member@example.com',
  displayName: '홍길동',
  locale: 'ko',
  timeZone: 'Asia/Seoul',
  personalWorkspaceId: '0192f5d0-0000-7000-8000-0000000000b1',
  systemAdmin: false,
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
  attachmentMaxFileSizeBytes: null,
  attachmentQuotaBytes: null,
  version: 0,
  createdAt: '2026-10-25T03:00:00Z',
  updatedAt: '2026-10-25T03:00:00Z',
};

/** 1 MiB — the "MB" of the attachment limits (the server's `DataSize` megabyte). */
export const MIB = 1024 * 1024;

/**
 * Effective attachment limits (D-148) as `getProjectAttachmentLimits` / `getWorkspaceAttachmentLimits` return them:
 * the server defaults (20 MiB per file, 2 GiB per workspace) and nothing used yet.
 */
export function attachmentLimits(overrides: Partial<AttachmentLimits> = {}): AttachmentLimits {
  return {
    maxFileSizeBytes: 20 * MIB,
    quotaBytes: 2048 * MIB,
    usedBytes: 0,
    serverMaxFileSizeBytes: 20 * MIB,
    serverQuotaBytes: 2048 * MIB,
    ...overrides,
  };
}

export const TEAM_WORKSPACE_ID = '0192f5d0-0000-7000-8000-0000000000c1';

export function teamWorkspace(overrides: Partial<Workspace> = {}): Workspace {
  return {
    id: TEAM_WORKSPACE_ID,
    type: 'TEAM',
    name: '디자인팀',
    description: '디자인 작업 공간',
    myRole: 'OWNER',
    memberCount: 2,
    attachmentMaxFileSizeBytes: null,
    attachmentQuotaBytes: null,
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

// ───────────────────────────── Phase 3: projects, statuses, tasks, teams ─────────────────────────────

type Project = components['schemas']['Project'];
type ProjectPage = components['schemas']['ProjectPage'];
type ProjectMember = components['schemas']['ProjectMember'];
type TaskCounts = components['schemas']['TaskCounts'];
type WorkflowStatus = components['schemas']['WorkflowStatus'];
type StatusRef = components['schemas']['StatusRef'];
type StatusCategory = components['schemas']['StatusCategory'];
type TaskSummary = components['schemas']['TaskSummary'];
type TaskListItem = components['schemas']['TaskListItem'];
type TaskListItemPage = components['schemas']['TaskListItemPage'];
type Task = components['schemas']['Task'];
type Team = components['schemas']['Team'];
type TeamMember = components['schemas']['TeamMember'];

export const PROJECT_ID = '0192f5d0-0000-7000-8000-0000000000d1';
export const PERSONAL_PROJECT_ID = '0192f5d0-0000-7000-8000-0000000000d2';
export const THIRD_MEMBER_ID = '0192f5d0-0000-7000-8000-0000000000a3';

const ME_SUMMARY = { id: USER.id, displayName: USER.displayName };

export function taskCounts(overrides: Partial<TaskCounts> = {}): TaskCounts {
  return {
    total: 10,
    notStarted: 3,
    inProgress: 2,
    done: 3,
    cancelled: 2,
    overdue: 1,
    dueSoon: 0,
    // AC-144: 3 ÷ (10 − 2)
    progress: 0.375,
    ...overrides,
  };
}

/** P1 of the acceptance criteria, as the signed-in user (owner and MANAGER) sees it. */
export function project(overrides: Partial<Project> = {}): Project {
  return {
    id: PROJECT_ID,
    workspaceId: TEAM_WORKSPACE_ID,
    workspace: { id: TEAM_WORKSPACE_ID, name: '디자인팀', type: 'TEAM' },
    teamId: null,
    team: null,
    name: '모바일 앱',
    description: '앱 리뉴얼 프로젝트',
    status: 'ACTIVE',
    startDate: '2026-11-01',
    dueDate: '2026-12-31',
    ownerId: USER.id,
    owner: ME_SUMMARY,
    myRole: 'MANAGER',
    memberCount: 3,
    taskCounts: taskCounts(),
    archived: false,
    archivedAt: null,
    version: 2,
    createdAt: '2026-10-25T03:00:00Z',
    updatedAt: '2026-10-25T03:00:00Z',
    ...overrides,
  };
}

/** The default project of my personal workspace ("내 할 일", created at sign-up). */
export function personalProject(overrides: Partial<Project> = {}): Project {
  return project({
    id: PERSONAL_PROJECT_ID,
    workspaceId: PERSONAL_WORKSPACE.id,
    workspace: { id: PERSONAL_WORKSPACE.id, name: 'Personal', type: 'PERSONAL' },
    name: '내 할 일',
    description: null,
    startDate: null,
    dueDate: null,
    memberCount: 1,
    taskCounts: taskCounts({ total: 0, notStarted: 0, inProgress: 0, done: 0, cancelled: 0, overdue: 0, progress: null }),
    version: 0,
    ...overrides,
  });
}

export function projectPage(items: Project[], overrides: Partial<ProjectPage> = {}): ProjectPage {
  return { items, page: 0, size: 20, totalElements: items.length, totalPages: 1, ...overrides };
}

export function projectMember(overrides: Partial<ProjectMember> = {}): ProjectMember {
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

/** The signed-in user as the project's owner and MANAGER. */
export function meAsProjectMember(overrides: Partial<ProjectMember> = {}): ProjectMember {
  return projectMember({
    userId: USER.id,
    email: USER.email,
    displayName: USER.displayName,
    role: 'MANAGER',
    version: 0,
    ...overrides,
  });
}

export const VIEWER_MEMBER = projectMember({
  userId: THIRD_MEMBER_ID,
  email: 'viewer@example.com',
  displayName: '이영희',
  role: 'VIEWER',
  version: 4,
});

export const STATUS_IDS = {
  todo: '0192f5d0-0000-7000-8000-0000000000e1',
  doing: '0192f5d0-0000-7000-8000-0000000000e2',
  done: '0192f5d0-0000-7000-8000-0000000000e3',
  cancelled: '0192f5d0-0000-7000-8000-0000000000e4',
} as const;

const STATUS_DEFS: { key: keyof typeof STATUS_IDS; category: StatusCategory; nameKo: string; nameEn: string }[] = [
  { key: 'todo', category: 'NOT_STARTED', nameKo: '할 일', nameEn: 'To Do' },
  { key: 'doing', category: 'IN_PROGRESS', nameKo: '진행 중', nameEn: 'In Progress' },
  { key: 'done', category: 'DONE', nameKo: '완료', nameEn: 'Done' },
  { key: 'cancelled', category: 'CANCELLED', nameKo: '취소', nameEn: 'Cancelled' },
];

/** The four default statuses of a new project (D-015, AC-141). */
export function workflowStatuses(projectId = PROJECT_ID): WorkflowStatus[] {
  return STATUS_DEFS.map((definition, position) => ({
    id: STATUS_IDS[definition.key],
    projectId,
    category: definition.category,
    nameKo: definition.nameKo,
    nameEn: definition.nameEn,
    color: null,
    position,
    isDefault: position === 0,
    taskCount: 0,
    archived: false,
    archivedAt: null,
    version: 0,
    createdAt: '2026-10-25T03:00:00Z',
    updatedAt: '2026-10-25T03:00:00Z',
  }));
}

export function statusRef(key: keyof typeof STATUS_IDS = 'todo'): StatusRef {
  const definition = STATUS_DEFS.find((item) => item.key === key) ?? STATUS_DEFS[0];
  if (!definition) {
    throw new Error('No status definitions');
  }
  return {
    id: STATUS_IDS[definition.key],
    category: definition.category,
    nameKo: definition.nameKo,
    nameEn: definition.nameEn,
    color: null,
  };
}

export const TASK_ID = '0192f5d0-0000-7000-8000-0000000000f1';
export const SUBTASK_ID = '0192f5d0-0000-7000-8000-0000000000f2';

export function taskSummary(overrides: Partial<TaskSummary> = {}): TaskSummary {
  return {
    id: TASK_ID,
    projectId: PROJECT_ID,
    project: { id: PROJECT_ID, name: '모바일 앱', workspaceId: TEAM_WORKSPACE_ID },
    parentTaskId: null,
    parentTask: null,
    statusId: STATUS_IDS.todo,
    status: statusRef('todo'),
    title: '로그인 화면 설계',
    assigneeId: null,
    assignee: null,
    priority: 'NONE',
    startDate: null,
    dueDate: null,
    completedAt: null,
    overdue: false,
    dueSoon: false,
    milestone: null,
    subtaskCount: 0,
    depth: 0,
    wbsCode: '1',
    progress: null,
    archived: false,
    archivedAt: null,
    version: 3,
    createdAt: '2026-10-25T03:00:00Z',
    updatedAt: '2026-10-25T03:00:00Z',
    ...overrides,
  };
}

export function taskListItem(overrides: Partial<TaskListItem> = {}): TaskListItem {
  return { ...taskSummary(overrides), customFieldValues: [], ...overrides };
}

export function taskPage(items: TaskListItem[], overrides: Partial<TaskListItemPage> = {}): TaskListItemPage {
  return { items, page: 0, size: 20, totalElements: items.length, totalPages: 1, ...overrides };
}

/** T1 of the acceptance criteria: a top-level task in P1, "할 일", unassigned. */
export function task(overrides: Partial<Task> = {}): Task {
  return {
    ...taskSummary(overrides),
    description: '화면 흐름을 정리한다.',
    participantIds: [],
    participants: [],
    ancestors: [],
    subtasks: [],
    customFieldValues: [],
    archivedBy: null,
    archivedViaParent: false,
    createdBy: ME_SUMMARY,
    ...overrides,
  };
}

export const TEAM_ID = '0192f5d0-0000-7000-8000-0000000000b9';

export function team(overrides: Partial<Team> = {}): Team {
  return {
    id: TEAM_ID,
    workspaceId: TEAM_WORKSPACE_ID,
    name: '백엔드',
    description: '서버 개발',
    memberCount: 2,
    version: 0,
    createdAt: '2026-10-25T03:00:00Z',
    updatedAt: '2026-10-25T03:00:00Z',
    ...overrides,
  };
}

export function teamMember(overrides: Partial<TeamMember> = {}): TeamMember {
  return {
    userId: OTHER_MEMBER_ID,
    email: 'kim@example.com',
    displayName: '김철수',
    joinedAt: '2026-10-25T15:30:00Z',
    ...overrides,
  };
}

// ───────────────────────────── Phase 4: workflow rules, custom fields ─────────────────────────────

type WorkflowTransitionConfig = components['schemas']['WorkflowTransitionConfig'];
type CustomFieldDefinition = components['schemas']['CustomFieldDefinition'];
type CustomFieldOption = components['schemas']['CustomFieldOption'];
type CustomFieldSettings = components['schemas']['CustomFieldSettings'];

/** The project's transition rules: not enforced, none listed (the default of a new project — D-015). */
export function transitionConfig(overrides: Partial<WorkflowTransitionConfig> = {}): WorkflowTransitionConfig {
  return { projectId: PROJECT_ID, enforceTransitions: false, transitions: [], version: 0, ...overrides };
}

export const FIELD_IDS = {
  text: '0192f5d0-0000-7000-8000-000000000101',
  number: '0192f5d0-0000-7000-8000-000000000102',
  date: '0192f5d0-0000-7000-8000-000000000103',
  dateTime: '0192f5d0-0000-7000-8000-000000000104',
  flag: '0192f5d0-0000-7000-8000-000000000105',
  single: '0192f5d0-0000-7000-8000-000000000106',
  multi: '0192f5d0-0000-7000-8000-000000000107',
  user: '0192f5d0-0000-7000-8000-000000000108',
  archived: '0192f5d0-0000-7000-8000-000000000109',
} as const;

export const OPTION_IDS = {
  plan: '0192f5d0-0000-7000-8000-000000000201',
  build: '0192f5d0-0000-7000-8000-000000000202',
  launch: '0192f5d0-0000-7000-8000-000000000203',
  frontend: '0192f5d0-0000-7000-8000-000000000211',
  backend: '0192f5d0-0000-7000-8000-000000000212',
  design: '0192f5d0-0000-7000-8000-000000000213',
} as const;

const NO_SETTINGS: CustomFieldSettings = { multiline: null, decimalPlaces: null };

export function fieldOption(overrides: Partial<CustomFieldOption> = {}): CustomFieldOption {
  return {
    id: OPTION_IDS.plan,
    fieldId: FIELD_IDS.single,
    label: '기획',
    color: null,
    position: 0,
    archived: false,
    archivedAt: null,
    version: 0,
    ...overrides,
  };
}

/** A custom field definition of P1 (an optional single-line TEXT field unless overridden). */
export function customField(overrides: Partial<CustomFieldDefinition> = {}): CustomFieldDefinition {
  return {
    id: FIELD_IDS.text,
    projectId: PROJECT_ID,
    fieldKey: 'summary',
    name: '요약',
    fieldType: 'TEXT',
    required: false,
    position: 0,
    settings: { multiline: false, decimalPlaces: null },
    options: [],
    archived: false,
    archivedAt: null,
    version: 0,
    createdAt: '2026-10-25T03:00:00Z',
    updatedAt: '2026-10-25T03:00:00Z',
    ...overrides,
  };
}

/** One active field of each of the eight types (D-021), in this order, all optional. */
export function fieldsOfEveryType(): CustomFieldDefinition[] {
  return [
    customField({ id: FIELD_IDS.text, fieldKey: 'summary', name: '요약', fieldType: 'TEXT', position: 0 }),
    customField({
      id: FIELD_IDS.number,
      fieldKey: 'points',
      name: '스토리 포인트',
      fieldType: 'NUMBER',
      position: 1,
      settings: NO_SETTINGS,
    }),
    customField({
      id: FIELD_IDS.date,
      fieldKey: 'launch_date',
      name: '출시일',
      fieldType: 'DATE',
      position: 2,
      settings: NO_SETTINGS,
    }),
    customField({
      id: FIELD_IDS.dateTime,
      fieldKey: 'due_at',
      name: '마감 시각',
      fieldType: 'DATETIME',
      position: 3,
      settings: NO_SETTINGS,
    }),
    customField({
      id: FIELD_IDS.flag,
      fieldKey: 'approved',
      name: '승인됨',
      fieldType: 'BOOLEAN',
      position: 4,
      settings: NO_SETTINGS,
    }),
    customField({
      id: FIELD_IDS.single,
      fieldKey: 'stage',
      name: '단계',
      fieldType: 'SINGLE_SELECT',
      position: 5,
      settings: NO_SETTINGS,
      options: [
        fieldOption({ id: OPTION_IDS.plan, fieldId: FIELD_IDS.single, label: '기획', position: 0 }),
        fieldOption({ id: OPTION_IDS.build, fieldId: FIELD_IDS.single, label: '개발', position: 1 }),
        fieldOption({ id: OPTION_IDS.launch, fieldId: FIELD_IDS.single, label: '출시', position: 2 }),
      ],
    }),
    customField({
      id: FIELD_IDS.multi,
      fieldKey: 'labels',
      name: '라벨',
      fieldType: 'MULTI_SELECT',
      position: 6,
      settings: NO_SETTINGS,
      options: [
        fieldOption({ id: OPTION_IDS.frontend, fieldId: FIELD_IDS.multi, label: '프런트엔드', position: 0 }),
        fieldOption({ id: OPTION_IDS.backend, fieldId: FIELD_IDS.multi, label: '백엔드', position: 1 }),
        fieldOption({ id: OPTION_IDS.design, fieldId: FIELD_IDS.multi, label: '디자인', position: 2 }),
      ],
    }),
    customField({
      id: FIELD_IDS.user,
      fieldKey: 'reviewer',
      name: '검토자',
      fieldType: 'USER',
      position: 7,
      settings: NO_SETTINGS,
    }),
  ];
}
