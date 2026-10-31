/**
 * Optimistic locking in forms (D-009): a form remembers the server version its edit started from and sends that
 * `version` — never "whatever is newest" — so a change made elsewhere meanwhile is reported as 409, not overwritten.
 */
export interface EditBase<V> {
  version: number;
  values: V;
}

export type ChangedFields<V> = Partial<V>;

/**
 * One form value against another: primitives by identity, lists (a multi-select's ids) element by element in order —
 * a form rebuilt from the same server data holds an equal but new array, which is not a change.
 */
export function sameValue(a: unknown, b: unknown): boolean {
  if (Array.isArray(a) && Array.isArray(b)) {
    return a.length === b.length && a.every((item, index) => item === b[index]);
  }
  return a === b;
}

/** Only what the user changed is sent (PATCH semantics: omitted = unchanged). */
export function changedFields<V extends Record<string, unknown>>(values: V, base: V): ChangedFields<V> {
  const changes: ChangedFields<V> = {};
  for (const key of Object.keys(values) as (keyof V)[]) {
    if (!sameValue(values[key], base[key])) {
      changes[key] = values[key];
    }
  }
  return changes;
}

export function hasChanges<V>(changes: ChangedFields<V>): boolean {
  return Object.keys(changes).length > 0;
}

function sameValues<V extends Record<string, unknown>>(a: V, b: V): boolean {
  const keys = new Set([...Object.keys(a), ...Object.keys(b)]) as Set<keyof V>;
  return [...keys].every((key) => sameValue(a[key], b[key]));
}

export type BaseUpdate<V> =
  | { kind: 'unchanged' }
  /** Not editing: show the newer server values. */
  | { kind: 'reset'; base: EditBase<V> }
  /** Editing, and only fields this form does not edit changed on the server: keep the edits, move to the new version. */
  | { kind: 'rebase'; base: EditBase<V> }
  /** Editing, and a field being edited changed on the server: keep the old version so saving reports the conflict. */
  | { kind: 'keep' };

/** How a form follows a newer server version of its record. */
export function followServer<V extends Record<string, unknown>>(
  base: EditBase<V>,
  server: EditBase<V>,
  isDirty: boolean,
): BaseUpdate<V> {
  if (server.version === base.version) {
    return { kind: 'unchanged' };
  }
  if (!isDirty) {
    return { kind: 'reset', base: server };
  }
  return sameValues(server.values, base.values) ? { kind: 'rebase', base: server } : { kind: 'keep' };
}
