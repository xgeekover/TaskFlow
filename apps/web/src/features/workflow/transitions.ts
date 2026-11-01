import type { WorkflowTransition, WorkflowTransitionConfig } from './api';

/** One allowed change as a comparable key (`from>to`). */
export function transitionKey({ fromStatusId, toStatusId }: WorkflowTransition): string {
  return `${fromStatusId}>${toStatusId}`;
}

export function parseTransitionKey(key: string): WorkflowTransition | null {
  const [fromStatusId, toStatusId, ...rest] = key.split('>');
  return fromStatusId && toStatusId && rest.length === 0 ? { fromStatusId, toStatusId } : null;
}

/**
 * The statuses a task in `fromStatusId` may move to under the project's rules (D-015): `null` when the rules are not
 * enforced (or not known), so every status is allowed. Staying in the same status is not a transition. The rules come
 * from `getWorkflowTransitions` or with the board (`Board.enforceTransitions`·`transitions`).
 */
export function allowedTargets(
  config: Pick<WorkflowTransitionConfig, 'enforceTransitions' | 'transitions'> | undefined,
  fromStatusId: string,
): ReadonlySet<string> | null {
  if (!config?.enforceTransitions) {
    return null;
  }
  return new Set(
    config.transitions
      .filter((transition) => transition.fromStatusId === fromStatusId)
      .map((transition) => transition.toStatusId),
  );
}
