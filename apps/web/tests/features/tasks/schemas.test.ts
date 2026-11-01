import { describe, expect, it } from 'vitest';

import { createTaskSchema, type CreateTaskValues, editTaskSchema, participantIdsSchema } from '@/features/tasks/schemas';
import { blankToNull, isDateInRange, isInstantInRange, isIsoDate } from '@/lib/form-values';

const VALID: CreateTaskValues = {
  title: '로그인 화면 설계',
  description: '',
  statusId: '',
  assigneeId: '',
  participantIds: [],
  priority: 'NONE',
  startDate: '',
  dueDate: '',
};

function issues(values: Partial<CreateTaskValues>) {
  const result = createTaskSchema.safeParse({ ...VALID, ...values });
  return result.success ? [] : result.error.issues.map((issue) => ({ path: issue.path.join('.'), message: issue.message }));
}

describe('task form rules (contract CreateTaskRequest, AC-042)', () => {
  it('requires a title that is not blank, trimmed, at most 200 characters counted as code points', () => {
    expect(issues({ title: '' })).toEqual([{ path: 'title', message: 'validation:taskTitleRequired' }]);
    expect(issues({ title: '   ' })).toEqual([{ path: 'title', message: 'validation:taskTitleRequired' }]);
    expect(issues({ title: 'a'.repeat(200) })).toEqual([]);
    expect(issues({ title: 'a'.repeat(201) })).toEqual([{ path: 'title', message: 'validation:taskTitleTooLong' }]);
    // An emoji is one character for the contract (JSON Schema counts code points), although '😀'.length is 2.
    expect(issues({ title: '😀'.repeat(200) })).toEqual([]);
    expect(createTaskSchema.parse({ ...VALID, title: '  우유 사기  ' }).title).toBe('우유 사기');
  });

  it('limits the description to 20,000 characters', () => {
    expect(issues({ description: 'a'.repeat(20000) })).toEqual([]);
    expect(issues({ description: 'a'.repeat(20001) })).toEqual([
      { path: 'description', message: 'validation:taskDescriptionTooLong' },
    ]);
  });

  it('accepts one date alone or the same day twice, and rejects a due date before the start (AC-111, D-022)', () => {
    expect(issues({ startDate: '2026-11-01' })).toEqual([]);
    expect(issues({ dueDate: '2026-11-01' })).toEqual([]);
    expect(issues({ startDate: '2026-11-01', dueDate: '2026-11-01' })).toEqual([]);
    expect(issues({ startDate: '2026-12-01', dueDate: '2026-11-01' })).toEqual([
      { path: 'dueDate', message: 'validation:scheduleOrder' },
    ]);
  });

  it('rejects a date that does not exist', () => {
    expect(issues({ dueDate: '2026-02-30' })).toEqual([{ path: 'dueDate', message: 'validation:dateInvalid' }]);
  });

  it('keeps dates in the range the server stores, 1000-01-01 ~ 9999-12-31 (D-063)', () => {
    expect(issues({ startDate: '1000-01-01', dueDate: '9999-12-31' })).toEqual([]);
    expect(issues({ startDate: '0999-12-31' })).toEqual([{ path: 'startDate', message: 'validation:dateOutOfRange' }]);
    expect(issues({ dueDate: '0001-01-01' })).toEqual([{ path: 'dueDate', message: 'validation:dateOutOfRange' }]);
  });

  it('allows at most 50 participants (D-047)', () => {
    const ids = (count: number) => Array.from({ length: count }, (_, index) => `user-${index}`);
    expect(issues({ participantIds: ids(50) })).toEqual([]);
    expect(issues({ participantIds: ids(51) })).toEqual([
      { path: 'participantIds', message: 'validation:participantsTooMany' },
    ]);
    expect(participantIdsSchema.safeParse(ids(51)).success).toBe(false);
  });

  it('applies the same title and schedule rules when editing', () => {
    const edit = { ...VALID, startDate: '2026-12-01', dueDate: '2026-11-01' };
    const result = editTaskSchema.safeParse(edit);
    expect(result.success).toBe(false);
    expect(result.error?.issues[0]?.path).toEqual(['dueDate']);
  });
});

describe('form value helpers', () => {
  it('tells the stored date and instant range (D-063)', () => {
    expect(isDateInRange('1000-01-01')).toBe(true);
    expect(isDateInRange('9999-12-31')).toBe(true);
    expect(isDateInRange('0999-12-31')).toBe(false);
    expect(isInstantInRange('1000-01-01T00:00:00Z')).toBe(true);
    expect(isInstantInRange('9999-12-31T23:59:59Z')).toBe(true);
    expect(isInstantInRange('0999-12-31T23:59:59Z')).toBe(false);
    expect(isInstantInRange('not a time')).toBe(false);
  });

  it('recognises real YYYY-MM-DD dates only', () => {
    expect(isIsoDate('2026-11-03')).toBe(true);
    expect(isIsoDate('2028-02-29')).toBe(true);
    expect(isIsoDate('2026-02-29')).toBe(false);
    expect(isIsoDate('2026-13-01')).toBe(false);
    expect(isIsoDate('2026-1-3')).toBe(false);
    expect(isIsoDate('')).toBe(false);
  });

  it('sends a blank text as null and anything else unchanged', () => {
    expect(blankToNull('')).toBeNull();
    expect(blankToNull('  \n ')).toBeNull();
    expect(blankToNull(' 설명 ')).toBe(' 설명 ');
  });
});
