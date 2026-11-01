import type { components } from '@/api/generated/schema';

import type { TaskActivity, TaskActivityField } from './api';

type Priority = components['schemas']['Priority'];
type DependencyRole = 'PREDECESSOR' | 'SUCCESSOR';

/** The message keys of `activity:*` an entry is written with. */
export type ActivityMessageKey =
  | 'type.CREATED'
  | 'type.ARCHIVED'
  | 'type.RESTORED'
  | 'type.DEPENDENCY_ADDED'
  | 'type.DEPENDENCY_REMOVED'
  | 'type.ATTACHMENT_ADDED'
  | 'type.ATTACHMENT_DELETED'
  | 'changed'
  | 'descriptionChanged'
  | 'unknown';

export interface ActivityMessage {
  key: ActivityMessageKey;
  /** Already formatted for the UI language and time zone. */
  values: Record<string, string>;
}

/** How an entry's values read in the current language (`useFormatters`, translated enums). */
export interface ActivityFormat {
  date: (isoDate: string) => string;
  dateTime: (isoTimestamp: string) => string;
  number: (value: number) => string;
  statusName: (status: { nameKo: string; nameEn: string }) => string;
  priority: (priority: Priority) => string;
  field: (field: TaskActivityField) => string;
  customField: (name: string) => string;
  role: (role: DependencyRole) => string;
  none: string;
  unassigned: string;
  unknown: string;
  yes: string;
  no: string;
}

const PRIORITIES: readonly string[] = ['NONE', 'LOW', 'MEDIUM', 'HIGH', 'URGENT'] satisfies readonly Priority[];

function isRecord(value: unknown): value is Record<string, unknown> {
  return typeof value === 'object' && value !== null && !Array.isArray(value);
}

function text(value: unknown): string | null {
  return typeof value === 'string' ? value : null;
}

function quoted(value: string): string {
  return `'${value}'`;
}

/** A snapshot field of a JSON object, if it is a string. */
function member(value: unknown, name: string): string | null {
  return isRecord(value) ? text(value[name]) : null;
}

/**
 * One side of a change (`oldValue` or `newValue` — the snapshot of that moment, contract `TaskActivity`). `null` is
 * "none" (or a field's own word for it); a value of an unexpected shape reads "(unknown value)" rather than breaking
 * the history.
 */
function side(field: TaskActivityField, value: unknown, format: ActivityFormat): string {
  if (value === null || value === undefined) {
    return field === 'ASSIGNEE' ? format.unassigned : format.none;
  }
  switch (field) {
    case 'TITLE': {
      const title = text(value);
      return title === null ? format.unknown : quoted(title);
    }
    case 'STATUS': {
      const nameKo = member(value, 'nameKo');
      const nameEn = member(value, 'nameEn');
      return nameKo !== null && nameEn !== null ? format.statusName({ nameKo, nameEn }) : format.unknown;
    }
    case 'ASSIGNEE':
      return member(value, 'displayName') ?? format.unknown;
    case 'PARTICIPANTS': {
      if (!Array.isArray(value)) {
        return format.unknown;
      }
      const names = value.map((person) => member(person, 'displayName') ?? format.unknown);
      return names.length === 0 ? format.none : names.join(', ');
    }
    case 'PRIORITY': {
      const priority = text(value);
      return priority !== null && PRIORITIES.includes(priority) ? format.priority(priority as Priority) : format.unknown;
    }
    case 'START_DATE':
    case 'DUE_DATE': {
      const date = text(value);
      return date === null ? format.unknown : format.date(date);
    }
    case 'PARENT_TASK': {
      const title = member(value, 'title');
      return title === null ? format.unknown : quoted(title);
    }
    case 'MILESTONE': {
      const name = member(value, 'name');
      return name === null ? format.unknown : quoted(name);
    }
    case 'CUSTOM_FIELD':
      return customFieldSide(value, format);
    case 'DESCRIPTION':
      // Never stored (D-044); the entry says only that the description changed.
      return format.unknown;
  }
}

/**
 * A custom field snapshot `{fieldKey, name, fieldType, value, display}`: `display` (an option's label, a person's name —
 * as it was then) when there is one, else the value in its type's format.
 */
function customFieldSide(snapshot: unknown, format: ActivityFormat): string {
  if (!isRecord(snapshot)) {
    return format.unknown;
  }
  const display = text(snapshot['display']);
  if (display !== null) {
    return display;
  }
  const value = snapshot['value'];
  switch (snapshot['fieldType']) {
    case 'TEXT':
      return typeof value === 'string' ? quoted(value) : format.unknown;
    case 'NUMBER':
      return typeof value === 'number' ? format.number(value) : format.unknown;
    case 'DATE':
      return typeof value === 'string' ? format.date(value) : format.unknown;
    case 'DATETIME':
      return typeof value === 'string' ? format.dateTime(value) : format.unknown;
    case 'BOOLEAN':
      return typeof value === 'boolean' ? (value ? format.yes : format.no) : format.unknown;
    default:
      return format.unknown;
  }
}

function customFieldLabel(activity: TaskActivity, format: ActivityFormat): string {
  const name = member(activity.newValue, 'name') ?? member(activity.oldValue, 'name');
  return name === null ? format.field('CUSTOM_FIELD') : format.customField(name);
}

function dependency(snapshot: unknown, format: ActivityFormat): Record<string, string> {
  const role = member(snapshot, 'role');
  const title = isRecord(snapshot) ? member(snapshot['task'], 'title') : null;
  return {
    role: role === 'PREDECESSOR' || role === 'SUCCESSOR' ? format.role(role) : format.unknown,
    title: title ?? format.unknown,
  };
}

/**
 * The sentence for one history entry (FR-282): its type, and for `UPDATED` the field with its old and new value
 * ("Changed due date: Nov 3, 2026 → None"); a description change says only that it changed (D-044). What caused it
 * (`cause`) and who did it (`actor`) are shown next to it by the screen.
 */
export function describeActivity(activity: TaskActivity, format: ActivityFormat): ActivityMessage {
  switch (activity.type) {
    case 'CREATED':
    case 'ARCHIVED':
    case 'RESTORED':
      return { key: `type.${activity.type}`, values: {} };
    case 'DEPENDENCY_ADDED':
      return { key: 'type.DEPENDENCY_ADDED', values: dependency(activity.newValue, format) };
    case 'DEPENDENCY_REMOVED':
      return { key: 'type.DEPENDENCY_REMOVED', values: dependency(activity.oldValue, format) };
    case 'ATTACHMENT_ADDED':
      return { key: 'type.ATTACHMENT_ADDED', values: { fileName: member(activity.newValue, 'fileName') ?? format.unknown } };
    case 'ATTACHMENT_DELETED':
      return {
        key: 'type.ATTACHMENT_DELETED',
        values: { fileName: member(activity.oldValue, 'fileName') ?? format.unknown },
      };
    case 'UPDATED': {
      const field = activity.field;
      if (field === null) {
        return { key: 'unknown', values: {} };
      }
      if (field === 'DESCRIPTION') {
        return { key: 'descriptionChanged', values: {} };
      }
      return {
        key: 'changed',
        values: {
          field: field === 'CUSTOM_FIELD' ? customFieldLabel(activity, format) : format.field(field),
          from: side(field, activity.oldValue, format),
          to: side(field, activity.newValue, format),
        },
      };
    }
    default:
      // A type a newer server added: still an entry, in general words.
      return { key: 'unknown', values: {} };
  }
}
