import type { components } from '@/api/generated/schema';

import { PROJECT_ID, taskCounts } from './fixtures';

type Milestone = components['schemas']['Milestone'];

export const MILESTONE_IDS = {
  m1: '0192f5d0-0000-7000-8000-000000000501',
  m2: '0192f5d0-0000-7000-8000-000000000502',
  m3: '0192f5d0-0000-7000-8000-000000000503',
} as const;

/** A milestone of P1 in the contract's shape (open, no linked tasks unless overridden). */
export function milestone(overrides: Partial<Milestone> = {}): Milestone {
  return {
    id: MILESTONE_IDS.m1,
    projectId: PROJECT_ID,
    name: '베타 출시',
    description: null,
    dueDate: '2026-11-20',
    status: 'OPEN',
    taskCounts: taskCounts({
      total: 0,
      notStarted: 0,
      inProgress: 0,
      done: 0,
      cancelled: 0,
      overdue: 0,
      dueSoon: 0,
      progress: null,
    }),
    archived: false,
    archivedAt: null,
    version: 0,
    createdAt: '2026-10-25T03:00:00Z',
    updatedAt: '2026-10-25T03:00:00Z',
    ...overrides,
  };
}
