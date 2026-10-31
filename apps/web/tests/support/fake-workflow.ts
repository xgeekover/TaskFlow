import type { components } from '@/api/generated/schema';

import { type FakeApi, json, problem } from './fake-api';
import { PROJECT_ID, transitionConfig, workflowStatuses } from './fixtures';

type WorkflowStatus = components['schemas']['WorkflowStatus'];
type WorkflowTransitionConfig = components['schemas']['WorkflowTransitionConfig'];
type CreateWorkflowStatusRequest = components['schemas']['CreateWorkflowStatusRequest'];
type UpdateWorkflowStatusRequest = components['schemas']['UpdateWorkflowStatusRequest'];
type ArchiveWorkflowStatusRequest = components['schemas']['ArchiveWorkflowStatusRequest'];
type ReplaceWorkflowTransitionsRequest = components['schemas']['ReplaceWorkflowTransitionsRequest'];
type FieldErrorCode = components['schemas']['FieldErrorCode'];

/** The fake server's workflow of one project; tests read it to check what the screen asked for. */
export interface FakeWorkflow {
  /** Every status, archived ones included. */
  statuses: WorkflowStatus[];
  config: WorkflowTransitionConfig;
  /** Active statuses in board order. */
  active(): WorkflowStatus[];
  byName(nameKo: string): WorkflowStatus;
}

export interface FakeWorkflowOptions {
  projectId?: string;
  statuses?: WorkflowStatus[];
  config?: Partial<WorkflowTransitionConfig>;
}

const NOW = '2026-10-31T01:00:00Z';
const ACTIVE_STATUSES_MAX = 30;

function invalid(field: string, code: FieldErrorCode): Response {
  return problem(400, 'VALIDATION_FAILED', { fieldErrors: [{ field, code, message: code }] });
}

function canBeDefault(status: Pick<WorkflowStatus, 'category'>): boolean {
  return status.category === 'NOT_STARTED' || status.category === 'IN_PROGRESS';
}

/**
 * The five workflow operations of the contract (Phase 4 — `planned` on the real server for now) as an in-memory
 * server with the contract's rules: `version` checks (409 + `currentVersion`), positions renumbered among active
 * statuses, exactly one default, the archive checks in their documented order and the moves to the replacement.
 */
export function installWorkflow(api: FakeApi, options: FakeWorkflowOptions = {}): FakeWorkflow {
  const projectId = options.projectId ?? PROJECT_ID;
  let created = 0;
  const state: FakeWorkflow = {
    statuses: (options.statuses ?? workflowStatuses(projectId)).map((status) => ({ ...status })),
    config: transitionConfig({ projectId, ...options.config }),
    active() {
      return state.statuses.filter((status) => !status.archived).sort((a, b) => a.position - b.position);
    },
    byName(nameKo) {
      const found = state.statuses.find((status) => status.nameKo === nameKo);
      if (!found) {
        throw new Error(`No status named ${nameKo}`);
      }
      return found;
    },
  };
  const find = (id: string) => state.statuses.find((status) => status.id === id);
  const moveTo = (status: WorkflowStatus, position: number) => {
    const others = state.active().filter((other) => other.id !== status.id);
    others.splice(Math.min(Math.max(position, 0), others.length), 0, status);
    others.forEach((item, index) => {
      item.position = index;
    });
  };
  const makeDefault = (status: WorkflowStatus) => {
    for (const other of state.statuses) {
      if (other.isDefault && other.id !== status.id) {
        other.isDefault = false;
        other.version += 1;
      }
    }
    status.isDefault = true;
  };

  api.on('GET', '/projects/:projectId/workflow-statuses', (call) => {
    const archived = state.statuses.filter((status) => status.archived);
    return json({ items: call.query.get('includeArchived') === 'true' ? [...state.active(), ...archived] : state.active() });
  });

  api.on('POST', '/projects/:projectId/workflow-statuses', (call) => {
    const body = call.body as CreateWorkflowStatusRequest;
    for (const field of ['nameKo', 'nameEn'] as const) {
      const name = body[field];
      if (typeof name !== 'string' || name.trim() === '') {
        return invalid(field, 'REQUIRED');
      }
      if (Array.from(name).length > 50) {
        return invalid(field, 'TOO_LONG');
      }
    }
    if (body.isDefault && !canBeDefault(body)) {
      return invalid('isDefault', 'INVALID_VALUE');
    }
    if (state.active().length >= ACTIVE_STATUSES_MAX) {
      return problem(422, 'LIMIT_EXCEEDED');
    }
    created += 1;
    const status: WorkflowStatus = {
      id: `0192f5d0-0000-7000-8000-${String(300 + created).padStart(12, '0')}`,
      projectId,
      category: body.category,
      nameKo: body.nameKo,
      nameEn: body.nameEn,
      color: body.color ?? null,
      position: 0,
      isDefault: false,
      taskCount: 0,
      archived: false,
      archivedAt: null,
      version: 0,
      createdAt: NOW,
      updatedAt: NOW,
    };
    state.statuses.push(status);
    moveTo(status, body.position ?? Number.MAX_SAFE_INTEGER);
    if (body.isDefault) {
      makeDefault(status);
    }
    return json(status, 201);
  });

  api.on('PATCH', '/workflow-statuses/:statusId', (call, { statusId = '' }) => {
    const status = find(statusId);
    if (!status) {
      return problem(404, 'RESOURCE_NOT_FOUND');
    }
    const body = call.body as UpdateWorkflowStatusRequest & Record<string, unknown>;
    if (Object.keys(body).length < 2) {
      // Nothing but the version (`minProperties: 2`): 400 about the whole body.
      return problem(400, 'VALIDATION_FAILED', {
        fieldErrors: [{ field: null, code: 'REQUIRED', message: 'nothing to change' }],
      });
    }
    if ('category' in body) {
      return invalid('category', 'UNKNOWN_FIELD');
    }
    if (status.archived) {
      return problem(409, 'STATUS_ARCHIVED');
    }
    if (body.version !== status.version) {
      return problem(409, 'VERSION_CONFLICT', { currentVersion: status.version });
    }
    if (body.isDefault && !canBeDefault(status)) {
      return problem(422, 'INVALID_DEFAULT_STATUS');
    }
    let changed = false;
    if (body.nameKo !== undefined && body.nameKo !== status.nameKo) {
      status.nameKo = body.nameKo;
      changed = true;
    }
    if (body.nameEn !== undefined && body.nameEn !== status.nameEn) {
      status.nameEn = body.nameEn;
      changed = true;
    }
    if (body.color !== undefined && body.color !== status.color) {
      status.color = body.color;
      changed = true;
    }
    if (body.position !== undefined) {
      const before = state.active().indexOf(status);
      moveTo(status, body.position);
      changed = changed || state.active().indexOf(status) !== before;
    }
    if (body.isDefault && !status.isDefault) {
      makeDefault(status);
      changed = true;
    }
    if (changed) {
      status.version += 1;
      status.updatedAt = NOW;
    }
    return json(status);
  });

  api.on('POST', '/workflow-statuses/:statusId/archive', (call, { statusId = '' }) => {
    const status = find(statusId);
    if (!status) {
      return problem(404, 'RESOURCE_NOT_FOUND');
    }
    if (status.archived) {
      return json(status);
    }
    const body = call.body as ArchiveWorkflowStatusRequest;
    if (body.replacementStatusId === status.id) {
      return invalid('replacementStatusId', 'INVALID_VALUE');
    }
    if (body.version !== status.version) {
      return problem(409, 'VERSION_CONFLICT', { currentVersion: status.version });
    }
    // The documented order: last active status, then the default status (contract `archiveWorkflowStatus`).
    if (state.active().length === 1) {
      return problem(422, 'LAST_ACTIVE_STATUS');
    }
    if (status.isDefault) {
      return problem(422, 'INVALID_DEFAULT_STATUS');
    }
    const replacement = body.replacementStatusId ? find(body.replacementStatusId) : undefined;
    if (status.taskCount > 0 && !body.replacementStatusId) {
      return problem(422, 'STATUS_REPLACEMENT_REQUIRED');
    }
    if (body.replacementStatusId && (!replacement || replacement.archived)) {
      return problem(422, 'INVALID_STATUS');
    }
    if (replacement) {
      replacement.taskCount += status.taskCount;
    }
    status.taskCount = 0;
    status.archived = true;
    status.archivedAt = NOW;
    status.version += 1;
    state.active().forEach((item, index) => {
      item.position = index;
    });
    // The rules naming the status are deleted; that changes the project settings, so their version moves (P4-T01).
    const kept = state.config.transitions.filter(
      (transition) => transition.fromStatusId !== status.id && transition.toStatusId !== status.id,
    );
    if (kept.length !== state.config.transitions.length) {
      state.config = { ...state.config, transitions: kept, version: state.config.version + 1 };
    }
    return json(status);
  });

  api.on('GET', '/projects/:projectId/workflow-transitions', () => json(state.config));

  api.on('PUT', '/projects/:projectId/workflow-transitions', (call) => {
    const body = call.body as ReplaceWorkflowTransitionsRequest;
    // The 400 paths of the backend (P4-T01): a change to the same status names the item, a repeated one the list.
    const seen = new Set<string>();
    for (const [index, transition] of body.transitions.entries()) {
      const key = `${transition.fromStatusId}>${transition.toStatusId}`;
      if (transition.fromStatusId === transition.toStatusId) {
        return invalid(`transitions[${index}].toStatusId`, 'INVALID_VALUE');
      }
      if (seen.has(key)) {
        return invalid('transitions', 'DUPLICATE');
      }
      seen.add(key);
    }
    if (body.version !== state.config.version) {
      return problem(409, 'VERSION_CONFLICT', { currentVersion: state.config.version });
    }
    const active = new Set(state.active().map((status) => status.id));
    if (body.transitions.some((transition) => !active.has(transition.fromStatusId) || !active.has(transition.toStatusId))) {
      return problem(422, 'INVALID_STATUS');
    }
    state.config = {
      ...state.config,
      enforceTransitions: body.enforceTransitions,
      transitions: body.transitions.map((transition) => ({ ...transition })),
      version: state.config.version + 1,
    };
    return json(state.config);
  });

  return state;
}
