/// <reference types="node" />
import { readFileSync } from 'node:fs';
import { dirname, resolve } from 'node:path';
import { fileURLToPath } from 'node:url';

import { load } from 'js-yaml';
import { describe, expect, it } from 'vitest';

import { REPLIES_PAGE_SIZE } from '@/features/comments/api';
import { FIELD_KEY_PATTERN } from '@/features/custom-fields/schemas';
import { LIMITS } from '@/lib/limits';

interface Schema {
  minLength?: number;
  maxLength?: number;
  maxItems?: number;
  maximum?: number;
  pattern?: string;
  description?: string;
  properties?: Record<string, Schema>;
  allOf?: Schema[];
}

interface Operation {
  operationId?: string;
  description?: string;
  parameters?: { $ref?: string }[];
}

interface Contract {
  info: { description?: string };
  paths: Record<string, Record<string, Operation>>;
  components: { schemas: Record<string, Schema>; parameters: Record<string, { schema?: Schema }> };
}

// The contract itself, read at test time (outside the Vite root, so from disk): when a limit changes there, this test
// fails until `src/lib/limits.ts` follows. TASKFLOW_CONTRACT_PATH points it at another copy (e.g. to check that a
// changed limit is caught), like the backend's `taskflow.contract.path`.
const CONTRACT_PATH =
  process.env['TASKFLOW_CONTRACT_PATH'] ??
  resolve(dirname(fileURLToPath(import.meta.url)), '../../../../contracts/openapi.yaml');
const contract = load(readFileSync(CONTRACT_PATH, 'utf8')) as Contract;

function property(schemaName: string, propertyName: string): Schema {
  const found = contract.components.schemas[schemaName]?.properties?.[propertyName];
  if (!found) {
    throw new Error(`contracts/openapi.yaml has no components.schemas.${schemaName}.properties.${propertyName}`);
  }
  return found;
}

function constraint(
  schemaName: string,
  propertyName: string,
  keyword: 'minLength' | 'maxLength' | 'maxItems' | 'maximum',
): number | undefined {
  return property(schemaName, propertyName)[keyword];
}

/** A property one of the `allOf` parts of a schema adds (e.g. `CommentThread` = `Comment` + its replies). */
function addedProperty(schemaName: string, propertyName: string): Schema {
  for (const part of contract.components.schemas[schemaName]?.allOf ?? []) {
    const found = part.properties?.[propertyName];
    if (found) {
      return found;
    }
  }
  throw new Error(`contracts/openapi.yaml has no allOf part of ${schemaName} with the property ${propertyName}`);
}

/**
 * The length range of the `fieldKey` pattern `^[a-z][a-z0-9_]{1,49}$`: one leading letter plus the quantifier's bounds.
 */
function fieldKeyLength(schemaName: string, bound: 'min' | 'max'): number | undefined {
  const match = /^\^\[a-z\]\[a-z0-9_\]\{(\d+),(\d+)\}\$$/.exec(property(schemaName, 'fieldKey').pattern ?? '');
  const quantifier = match?.[bound === 'min' ? 1 : 2];
  return quantifier === undefined ? undefined : 1 + Number(quantifier);
}

function operation(operationId: string): Operation {
  for (const pathItem of Object.values(contract.paths)) {
    for (const candidate of Object.values(pathItem)) {
      if (typeof candidate === 'object' && candidate.operationId === operationId) {
        return candidate;
      }
    }
  }
  throw new Error(`contracts/openapi.yaml has no operation ${operationId}`);
}

/**
 * A limit the contract states only in prose (D-012 byte limit, D-048 A-23 count limits): the number captured by
 * `pattern` in `text`, markdown emphasis and thousands separators removed.
 */
function stated(text: string | undefined, pattern: RegExp): number | undefined {
  // Prose wraps wherever the YAML line ends: a line break reads as the space it stands for.
  const match = pattern.exec((text ?? '').replaceAll('**', '').replace(/\s+/g, ' '));
  return match?.[1] === undefined ? undefined : Number(match[1].replaceAll(',', ''));
}

/** The date range `YYYY-MM-DD ~ YYYY-MM-DD` stated in `text` (D-063), or `undefined`. */
function statedDateRange(text: string | undefined, bound: 'min' | 'max'): string | undefined {
  const match = /(\d{4}-\d{2}-\d{2}) ~ (\d{4}-\d{2}-\d{2})/.exec((text ?? '').replaceAll('**', ''));
  return match?.[bound === 'min' ? 1 : 2];
}

/** A query parameter's own schema (`components.parameters.<name>.schema`). */
function parameterSchema(name: string): Schema {
  const found = contract.components.parameters[name]?.schema;
  if (!found) {
    throw new Error(`contracts/openapi.yaml has no components.parameters.${name}.schema`);
  }
  return found;
}

/** Whether an operation takes the shared parameter `name` — a limit read from it then applies to that operation. */
function takesParameter(operationId: string, name: string): boolean {
  return (
    operation(operationId).parameters?.some((parameter) => parameter.$ref === `#/components/parameters/${name}`) ??
    false
  );
}

/** Every request date the forms send (D-063): the contract's general rule and each date property of a request. */
const REQUEST_DATES: readonly [schema: string, property: string][] = [
  ['CreateProjectRequest', 'startDate'],
  ['CreateProjectRequest', 'dueDate'],
  ['UpdateProjectRequest', 'startDate'],
  ['UpdateProjectRequest', 'dueDate'],
  ['CreateTaskRequest', 'startDate'],
  ['CreateTaskRequest', 'dueDate'],
  ['UpdateTaskRequest', 'startDate'],
  ['UpdateTaskRequest', 'dueDate'],
  ['ChangeTaskScheduleRequest', 'startDate'],
  ['ChangeTaskScheduleRequest', 'dueDate'],
  ['CreateMilestoneRequest', 'dueDate'],
  ['UpdateMilestoneRequest', 'dueDate'],
  ['DateCustomFieldValueInput', 'value'],
];

function dateRangeSources(bound: 'min' | 'max'): (string | undefined)[] {
  return [
    statedDateRange(contract.info.description, bound),
    ...REQUEST_DATES.map(([schema, name]) => statedDateRange(property(schema, name).description, bound)),
  ];
}

/**
 * Where the contract states each limit of `src/lib/limits.ts` — every request field the forms check with it. Typed as
 * a complete record, so a new limit does not compile without naming its source.
 */
const SOURCES: Record<keyof typeof LIMITS, () => (number | string | undefined)[]> = {
  dateMin: () => dateRangeSources('min'),
  dateMax: () => dateRangeSources('max'),
  emailMax: () =>
    ['RegisterRequest', 'LoginRequest', 'PasswordResetRequest', 'AddWorkspaceMemberRequest'].map((schema) =>
      constraint(schema, 'email', 'maxLength'),
    ),
  loginPasswordMax: () => [
    constraint('LoginRequest', 'password', 'maxLength'),
    constraint('ChangePasswordRequest', 'currentPassword', 'maxLength'),
  ],
  passwordMin: () => [
    constraint('RegisterRequest', 'password', 'minLength'),
    constraint('PasswordResetConfirmRequest', 'newPassword', 'minLength'),
    constraint('ChangePasswordRequest', 'newPassword', 'minLength'),
  ],
  passwordMax: () => [
    constraint('RegisterRequest', 'password', 'maxLength'),
    constraint('PasswordResetConfirmRequest', 'newPassword', 'maxLength'),
    constraint('ChangePasswordRequest', 'newPassword', 'maxLength'),
  ],
  passwordMaxBytes: () => [stated(property('RegisterRequest', 'password').description, /UTF-8 (\d+)바이트/)],
  displayNameMax: () => [
    constraint('RegisterRequest', 'displayName', 'maxLength'),
    constraint('UpdateCurrentUserRequest', 'displayName', 'maxLength'),
  ],
  timeZoneMax: () => [
    constraint('RegisterRequest', 'timeZone', 'maxLength'),
    constraint('UpdateCurrentUserRequest', 'timeZone', 'maxLength'),
  ],
  workspaceNameMax: () => [
    constraint('CreateWorkspaceRequest', 'name', 'maxLength'),
    constraint('UpdateWorkspaceRequest', 'name', 'maxLength'),
  ],
  workspaceDescriptionMax: () => [
    constraint('CreateWorkspaceRequest', 'description', 'maxLength'),
    constraint('UpdateWorkspaceRequest', 'description', 'maxLength'),
  ],
  searchQueryMax: () => {
    const usesSearchQuery = operation('listWorkspaceMembers').parameters?.some(
      (parameter) => parameter.$ref === '#/components/parameters/SearchQuery',
    );
    return [usesSearchQuery ? contract.components.parameters['SearchQuery']?.schema?.maxLength : undefined];
  },
  workspacesPerUserMax: () => [
    stated(operation('listWorkspaces').description, /소속 워크스페이스는 최대 ([\d,]+)개/),
    stated(operation('createWorkspace').description, /소속 워크스페이스는 최대 ([\d,]+)개/),
    stated(operation('addWorkspaceMember').description, /소속 워크스페이스 최대 ([\d,]+)개/),
  ],
  workspaceMembersMax: () => [
    stated(operation('addWorkspaceMember').description, /워크스페이스 구성원 최대 ([\d,]+)명/),
  ],
  projectNameMax: () => [
    constraint('CreateProjectRequest', 'name', 'maxLength'),
    constraint('UpdateProjectRequest', 'name', 'maxLength'),
  ],
  projectDescriptionMax: () => [
    constraint('CreateProjectRequest', 'description', 'maxLength'),
    constraint('UpdateProjectRequest', 'description', 'maxLength'),
  ],
  projectMembersMax: () => [
    stated(operation('addProjectMember').description, /프로젝트 구성원 최대 ([\d,]+)명/),
    stated(operation('addProjectMembersFromTeam').description, /프로젝트 구성원 최대 ([\d,]+)명/),
  ],
  teamNameMax: () => [
    constraint('CreateTeamRequest', 'name', 'maxLength'),
    constraint('UpdateTeamRequest', 'name', 'maxLength'),
  ],
  teamDescriptionMax: () => [
    constraint('CreateTeamRequest', 'description', 'maxLength'),
    constraint('UpdateTeamRequest', 'description', 'maxLength'),
  ],
  teamsPerWorkspaceMax: () => [stated(operation('createTeam').description, /워크스페이스당 팀 최대 ([\d,]+)개/)],
  taskTitleMax: () => [
    constraint('CreateTaskRequest', 'title', 'maxLength'),
    constraint('UpdateTaskRequest', 'title', 'maxLength'),
  ],
  taskDescriptionMax: () => [
    constraint('CreateTaskRequest', 'description', 'maxLength'),
    constraint('UpdateTaskRequest', 'description', 'maxLength'),
  ],
  taskParticipantsMax: () => [
    constraint('CreateTaskRequest', 'participantIds', 'maxItems'),
    constraint('ReplaceTaskParticipantsRequest', 'participantIds', 'maxItems'),
  ],
  subtasksPerTaskMax: () => [
    stated(operation('createTask').description, /하위 Task 는 최대 ([\d,]+)개/),
    stated(operation('updateTask').description, /하위 Task\(보관된 것 포함\)가 ([\d,]+)개를 넘게/),
  ],
  statusNameMax: () =>
    ['CreateWorkflowStatusRequest', 'UpdateWorkflowStatusRequest'].flatMap((schema) => [
      constraint(schema, 'nameKo', 'maxLength'),
      constraint(schema, 'nameEn', 'maxLength'),
    ]),
  activeStatusesMax: () => [
    stated(operation('createWorkflowStatus').description, /활성 상태 최대 ([\d,]+)개/),
    stated(operation('listWorkflowStatuses').description, /활성 상태는 프로젝트당 최대 ([\d,]+)개/),
  ],
  customFieldKeyMin: () => [
    fieldKeyLength('CreateCustomFieldRequest', 'min'),
    fieldKeyLength('CustomFieldDefinition', 'min'),
  ],
  customFieldKeyMax: () => [
    fieldKeyLength('CreateCustomFieldRequest', 'max'),
    fieldKeyLength('CustomFieldDefinition', 'max'),
  ],
  customFieldNameMax: () => [
    constraint('CreateCustomFieldRequest', 'name', 'maxLength'),
    constraint('UpdateCustomFieldRequest', 'name', 'maxLength'),
  ],
  customFieldOptionLabelMax: () => [
    constraint('CreateCustomFieldOptionRequest', 'label', 'maxLength'),
    constraint('UpdateCustomFieldOptionRequest', 'label', 'maxLength'),
  ],
  activeCustomFieldsMax: () => [
    stated(operation('createCustomField').description, /활성\(보관되지 않은\) 필드 최대 ([\d,]+)개/),
    stated(operation('restoreCustomField').description, /활성 필드 ([\d,]+)개 상한/),
  ],
  activeOptionsPerFieldMax: () => [
    stated(operation('createCustomFieldOption').description, /필드당 활성 옵션 최대 ([\d,]+)개/),
    constraint('CreateCustomFieldRequest', 'options', 'maxItems'),
  ],
  customFieldTextMax: () => [constraint('TextCustomFieldValueInput', 'value', 'maxLength')],
  customFieldMultiSelectMax: () => [constraint('MultiSelectCustomFieldValueInput', 'value', 'maxItems')],
  customFieldNumberDigitsMax: () => [
    stated(property('NumberCustomFieldValueInput', 'value').description, /유효 숫자 (\d+)자리 이하/),
  ],
  customFieldNumberFractionMax: () => [
    stated(property('NumberCustomFieldValueInput', 'value').description, /소수점 이하 (\d+)자리 이하/),
  ],
  customFieldDecimalPlacesMax: () => [
    constraint('CustomFieldSettingsInput', 'decimalPlaces', 'maximum'),
    constraint('CustomFieldSettings', 'decimalPlaces', 'maximum'),
  ],
  milestoneNameMax: () => [
    constraint('CreateMilestoneRequest', 'name', 'maxLength'),
    constraint('UpdateMilestoneRequest', 'name', 'maxLength'),
  ],
  milestoneDescriptionMax: () => [
    constraint('CreateMilestoneRequest', 'description', 'maxLength'),
    constraint('UpdateMilestoneRequest', 'description', 'maxLength'),
  ],
  activeMilestonesMax: () => [
    stated(operation('createMilestone').description, /활성\(보관되지 않은\) 마일스톤 최대 ([\d,]+)개/),
    stated(operation('listMilestones').description, /활성 마일스톤은 최대 ([\d,]+)개/),
    stated(operation('restoreMilestone').description, /활성 마일스톤이 프로젝트당 ([\d,]+)개를 넘는/),
    stated(operation('getTimeline').description, /프로젝트당 활성 최대 ([\d,]+)개/),
  ],
  dependenciesPerTaskMax: () => [
    stated(operation('addTaskDependency').description, /의존성\(선행\+후행, 보관된 상대 포함\)은 최대 ([\d,]+)개/),
    stated(operation('listTaskDependencies').description, /의존성\(선행\+후행, 보관된 상대 포함\)은 최대 ([\d,]+)개/),
    stated(contract.components.schemas['TaskDependencyList']?.description, /합쳐 최대 ([\d,]+)건/),
  ],
  milestoneLinkTasksMax: () => [constraint('LinkMilestoneTasksRequest', 'taskIds', 'maxItems')],
  viewTasksMax: () => [
    stated(operation('getBoard').description, /응답 상한 ([\d,]+)건/),
    stated(operation('getTimeline').description, /응답 상한 ([\d,]+)건/),
    stated(property('Board', 'truncated').description, /응답 상한\(([\d,]+)건/),
    stated(property('Timeline', 'truncated').description, /응답 상한\(([\d,]+)건/),
  ],
  sortKeysMax: () => [
    takesParameter('listTasks', 'TaskSort') ? parameterSchema('TaskSort').maxItems : undefined,
    takesParameter('getBoard', 'BoardSort') ? parameterSchema('BoardSort').maxItems : undefined,
  ],
  statusFilterMax: () => [
    takesParameter('listTasks', 'TaskStatusIdQuery') ? parameterSchema('TaskStatusIdQuery').maxItems : undefined,
  ],
  assigneeFilterMax: () =>
    ['listTasks', 'getBoard', 'getTimeline'].map((operationId) =>
      takesParameter(operationId, 'TaskAssigneeIdQuery') ? parameterSchema('TaskAssigneeIdQuery').maxItems : undefined,
    ),
  priorityFilterMax: () =>
    ['listTasks', 'getBoard', 'getTimeline'].map((operationId) =>
      takesParameter(operationId, 'TaskPriorityQuery') ? parameterSchema('TaskPriorityQuery').maxItems : undefined,
    ),
  commentBodyMax: () => [
    constraint('CreateCommentRequest', 'body', 'maxLength'),
    constraint('UpdateCommentRequest', 'body', 'maxLength'),
    constraint('Comment', 'body', 'maxLength'),
  ],
  repliesPerCommentMax: () => [
    stated(operation('createComment').description, /최상위 댓글당 대댓글은 최대 ([\d,]+)개/),
    stated(operation('listComments').description, /최상위 댓글당 대댓글은 삭제된 것을 포함해 최대 ([\d,]+)개/),
    // D-080: a thread's replies come page by page; how many there are in all is `replyCount`.
    stated(operation('listCommentReplies').description, /`CommentThread\.replyCount`, 최대 ([\d,]+)/),
    addedProperty('CommentThread', 'replyCount').maximum,
  ],
  attachmentFileMaxMb: () => [
    stated(operation('uploadTaskAttachment').description, /파일 최대 (\d+)MB/),
    stated(operation('uploadCommentAttachment').description, /(\d+)MB\(413\)/),
  ],
  taskAttachmentsMax: () => [
    stated(operation('uploadTaskAttachment').description, /댓글 첨부 포함\)는 최대 ([\d,]+)개/),
    stated(operation('listTaskAttachments').description, /댓글 첨부를 포함해 최대 ([\d,]+)개/),
    stated(operation('uploadCommentAttachment').description, /그 Task 의 첨부\(댓글 첨부 포함\) 최대 ([\d,]+)개/),
  ],
  commentAttachmentsMax: () => [
    stated(operation('uploadCommentAttachment').description, /댓글 하나의 삭제되지 않은 첨부 최대 ([\d,]+)개/),
    stated(property('Comment', 'attachments').description, /최대 ([\d,]+)개/),
  ],
  // Create and rename share the schema `WikiPageTitle` (a `$ref` in both request bodies).
  wikiPageTitleMax: () => [
    contract.components.schemas['WikiPageTitle']?.maxLength,
    stated(operation('createWikiPage').description, /앞뒤 공백을 걷은 뒤 1~(\d+)자/),
  ],
  wikiPageFilesMax: () => [
    stated(operation('uploadWikiPageFile').description, /페이지의 살아 있는 파일 ([\d,]+)개/),
    stated(operation('listWikiPageFiles').description, /페이지당 살아 있는 파일은 최대 ([\d,]+)개/),
    property('WikiFileList', 'items').maxItems,
  ],
};

describe('paging the replies of a thread matches contracts/openapi.yaml (D-080)', () => {
  it('asks listCommentReplies for the largest page its `size` takes', () => {
    expect(takesParameter('listCommentReplies', 'Size')).toBe(true);
    expect(takesParameter('listCommentReplies', 'Page')).toBe(true);
    expect(parameterSchema('Size').maximum).toBe(REPLIES_PAGE_SIZE);
  });
});

describe('input patterns match contracts/openapi.yaml', () => {
  it('checks fieldKey with the contract pattern (D-021)', () => {
    for (const schema of ['CreateCustomFieldRequest', 'CustomFieldDefinition']) {
      expect(property(schema, 'fieldKey').pattern, schema).toBe(FIELD_KEY_PATTERN.source);
    }
  });
});

describe('input limits match contracts/openapi.yaml', () => {
  it('names a contract source for every limit', () => {
    expect(Object.keys(SOURCES).sort()).toEqual(Object.keys(LIMITS).sort());
  });

  it.each(Object.keys(SOURCES) as (keyof typeof LIMITS)[])('%s', (key) => {
    const values = SOURCES[key]();
    expect(values.length).toBeGreaterThan(0);
    for (const value of values) {
      expect(value, `contract value for ${key}`).toBe(LIMITS[key]);
    }
  });
});
