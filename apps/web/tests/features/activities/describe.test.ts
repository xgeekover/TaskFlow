import { describe, expect, expectTypeOf, it } from 'vitest';

import type { TaskActivity } from '@/features/activities/api';
import { type ActivityFormat, type ActivityMessageKey, describeActivity } from '@/features/activities/describe';
import enActivity from '@/i18n/en/activity.json';
import koActivity from '@/i18n/ko/activity.json';

import { activity } from '../../support/fake-collaboration';

/** Every value in brackets, so a test sees which formatter wrote it. */
const FORMAT: ActivityFormat = {
  date: (isoDate) => `D(${isoDate})`,
  dateTime: (iso) => `T(${iso})`,
  number: (value) => `N(${value})`,
  statusName: (status) => status.nameKo,
  priority: (priority) => `P(${priority})`,
  field: (field) => `F(${field})`,
  customField: (name) => `CF(${name})`,
  role: (role) => `R(${role})`,
  none: 'NONE',
  unassigned: 'UNASSIGNED',
  unknown: 'UNKNOWN',
  yes: 'YES',
  no: 'NO',
};

function updated(field: TaskActivity['field'], oldValue: unknown, newValue: unknown, customFieldId: string | null = null) {
  return describeActivity(activity({ type: 'UPDATED', field, oldValue, newValue, customFieldId }), FORMAT);
}

describe('activity sentences (FR-282, contract TaskActivity)', () => {
  it('writes the entry types without values', () => {
    expect(describeActivity(activity({ type: 'CREATED' }), FORMAT)).toEqual({ key: 'type.CREATED', values: {} });
    expect(describeActivity(activity({ type: 'ARCHIVED', cause: 'PARENT_ARCHIVED' }), FORMAT)).toEqual({
      key: 'type.ARCHIVED',
      values: {},
    });
    expect(describeActivity(activity({ type: 'RESTORED' }), FORMAT)).toEqual({ key: 'type.RESTORED', values: {} });
  });

  it('says only that the description changed — its values are never stored (D-044)', () => {
    expect(updated('DESCRIPTION', null, null)).toEqual({ key: 'descriptionChanged', values: {} });
  });

  it.each([
    ['TITLE', '옛 제목', '새 제목', "'옛 제목'", "'새 제목'"],
    [
      'STATUS',
      { id: 's1', category: 'NOT_STARTED', nameKo: '할 일', nameEn: 'To Do' },
      { id: 's2', category: 'IN_PROGRESS', nameKo: '진행 중', nameEn: 'In Progress' },
      '할 일',
      '진행 중',
    ],
    ['ASSIGNEE', null, { id: 'u1', displayName: '김철수' }, 'UNASSIGNED', '김철수'],
    ['ASSIGNEE', { id: 'u1', displayName: '김철수' }, null, '김철수', 'UNASSIGNED'],
    [
      'PARTICIPANTS',
      [],
      [
        { id: 'u1', displayName: '김철수' },
        { id: 'u2', displayName: '이영희' },
      ],
      'NONE',
      '김철수, 이영희',
    ],
    ['PRIORITY', 'NONE', 'URGENT', 'P(NONE)', 'P(URGENT)'],
    ['START_DATE', null, '2026-11-03', 'NONE', 'D(2026-11-03)'],
    ['DUE_DATE', '2026-11-03', null, 'D(2026-11-03)', 'NONE'],
    ['PARENT_TASK', null, { id: 't1', title: '상위' }, 'NONE', "'상위'"],
    ['MILESTONE', { id: 'm1', name: '베타' }, null, "'베타'", 'NONE'],
  ] as const)('%s: old → new as it was then', (field, oldValue, newValue, from, to) => {
    expect(updated(field, oldValue, newValue)).toEqual({ key: 'changed', values: { field: `F(${field})`, from, to } });
  });

  it.each([
    ['TEXT', 'a', 'b', "'a'", "'b'"],
    ['NUMBER', 1.5, 3, 'N(1.5)', 'N(3)'],
    ['DATE', '2026-11-01', '2026-11-02', 'D(2026-11-01)', 'D(2026-11-02)'],
    ['DATETIME', '2026-11-01T00:00:00Z', '2026-11-02T00:00:00Z', 'T(2026-11-01T00:00:00Z)', 'T(2026-11-02T00:00:00Z)'],
    ['BOOLEAN', false, true, 'NO', 'YES'],
  ] as const)('custom field %s: its name and values in the type\'s format', (fieldType, before, after, from, to) => {
    const snapshot = (value: unknown) => ({ fieldKey: 'k', name: '포인트', fieldType, value, display: null });
    expect(updated('CUSTOM_FIELD', snapshot(before), snapshot(after), 'f1')).toEqual({
      key: 'changed',
      values: { field: 'CF(포인트)', from, to },
    });
  });

  it('prefers the snapshot\'s display text (option labels, people) and says "none" for a cleared value', () => {
    const option = { fieldKey: 'stage', name: '단계', fieldType: 'SINGLE_SELECT', value: 'o1', display: '기획' };
    expect(updated('CUSTOM_FIELD', option, null, 'f1')).toEqual({
      key: 'changed',
      values: { field: 'CF(단계)', from: '기획', to: 'NONE' },
    });
  });

  it('writes dependencies and attachments with the other task and the file name', () => {
    const dependency = { dependencyId: 'd1', role: 'PREDECESSOR', task: { id: 't2', title: '설계' } };
    expect(describeActivity(activity({ type: 'DEPENDENCY_ADDED', newValue: dependency }), FORMAT)).toEqual({
      key: 'type.DEPENDENCY_ADDED',
      values: { role: 'R(PREDECESSOR)', title: '설계' },
    });
    expect(
      describeActivity(activity({ type: 'DEPENDENCY_REMOVED', oldValue: { ...dependency, role: 'SUCCESSOR' } }), FORMAT),
    ).toEqual({ key: 'type.DEPENDENCY_REMOVED', values: { role: 'R(SUCCESSOR)', title: '설계' } });
    expect(
      describeActivity(activity({ type: 'ATTACHMENT_ADDED', newValue: { attachmentId: 'a1', fileName: '보고서.pdf' } }), FORMAT),
    ).toEqual({ key: 'type.ATTACHMENT_ADDED', values: { fileName: '보고서.pdf' } });
    expect(
      describeActivity(activity({ type: 'ATTACHMENT_DELETED', oldValue: { attachmentId: 'a1', fileName: '보고서.pdf' } }), FORMAT),
    ).toEqual({ key: 'type.ATTACHMENT_DELETED', values: { fileName: '보고서.pdf' } });
  });

  it('never breaks on a value of an unexpected shape or an unknown type', () => {
    expect(updated('STATUS', 'not a status', 42)).toEqual({
      key: 'changed',
      values: { field: 'F(STATUS)', from: 'UNKNOWN', to: 'UNKNOWN' },
    });
    expect(updated('PRIORITY', 'SOMETIMES', 'HIGH').values['from']).toBe('UNKNOWN');
    expect(updated(null, null, null)).toEqual({ key: 'unknown', values: {} });
    const future = activity({ type: 'SOMETHING_NEW' as TaskActivity['type'] });
    expect(describeActivity(future, FORMAT)).toEqual({ key: 'unknown', values: {} });
  });

  it('uses message keys that exist in both languages', () => {
    const keys = [
      'type.CREATED',
      'type.ARCHIVED',
      'type.RESTORED',
      'type.DEPENDENCY_ADDED',
      'type.DEPENDENCY_REMOVED',
      'type.ATTACHMENT_ADDED',
      'type.ATTACHMENT_DELETED',
      'changed',
      'descriptionChanged',
      'unknown',
    ] as const satisfies readonly ActivityMessageKey[];
    expectTypeOf<Exclude<ActivityMessageKey, (typeof keys)[number]>>().toEqualTypeOf<never>();
    const lookup = (catalog: Record<string, unknown>, key: string): unknown =>
      key.split('.').reduce<unknown>((node, part) => (node as Record<string, unknown> | undefined)?.[part], catalog);
    for (const key of keys) {
      expect(typeof lookup(koActivity, key), `ko ${key}`).toBe('string');
      expect(typeof lookup(enActivity, key), `en ${key}`).toBe('string');
    }
  });
});
