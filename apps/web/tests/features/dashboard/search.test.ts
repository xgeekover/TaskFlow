import { describe, expect, it } from 'vitest';

import { MY_TASKS_PAGE_SIZE } from '@/features/dashboard/api';
import {
  readDashboardSearch,
  readMyTasksSearch,
  withIncludeClosed,
  withOverdueMine,
  withoutSort,
  withPage,
  withSortPreset,
} from '@/features/dashboard/search';

const search = (query: string) => new URLSearchParams(query);

describe('my tasks in the URL (SCR-05, D-075)', () => {
  it('asks for the open tasks by default, by the server\'s order, from the first page', () => {
    const state = readMyTasksSearch(search(''));

    expect(state.params).toEqual({
      statusCategories: ['NOT_STARTED', 'IN_PROGRESS'],
      dueSoon: false,
      sort: [],
      page: 0,
      size: MY_TASKS_PAGE_SIZE,
    });
    expect(state.includeClosed).toBe(false);
    expect(state.preset).toBe('dueDateAsc');
    expect(state.sortKeys).toEqual([{ field: 'dueDate', direction: 'asc' }]);
    expect(state.invalid).toEqual([]);
  });

  it('asks for every category with includeClosed=true only (any other value is off)', () => {
    expect(readMyTasksSearch(search('includeClosed=true')).params.statusCategories).toEqual([]);
    expect(readMyTasksSearch(search('includeClosed=yes')).params.statusCategories).toEqual([
      'NOT_STARTED',
      'IN_PROGRESS',
    ]);
  });

  it('reads the offered orders and the page (1-based in the URL, 0-based in the API)', () => {
    const latest = readMyTasksSearch(search('sort=dueDate,desc&sort=priority,desc&page=3'));
    expect(latest.params.sort).toEqual(['dueDate,desc', 'priority,desc']);
    expect(latest.params.page).toBe(2);
    expect(latest.preset).toBe('dueDateDesc');
    expect(latest.sortKeys[0]).toEqual({ field: 'dueDate', direction: 'desc' });
    // The default spelled out is the default.
    expect(readMyTasksSearch(search('sort=dueDate,asc&sort=priority,desc')).preset).toBe('dueDateAsc');
    expect(readMyTasksSearch(search('page=abc')).params.page).toBe(0);
  });

  it('sends another allowed order as it is, shown as "another order"', () => {
    const state = readMyTasksSearch(search('sort=title&sort=title,desc'));
    // The same field twice: the first decides, as on the server.
    expect(state.params.sort).toEqual(['title,asc']);
    expect(state.preset).toBeNull();
    expect(state.invalid).toEqual([]);
  });

  it('names an order the server would refuse instead of dropping it (contract MyTaskSort)', () => {
    for (const query of ['sort=status', 'sort=dueDate,up', 'sort=title&sort=priority&sort=dueDate&sort=createdAt']) {
      expect(readMyTasksSearch(search(query)).invalid, query).toEqual(['sort']);
    }
  });

  it('starts every changed list from its first page and keeps the address canonical', () => {
    const current = search('page=2&sort=dueDate,desc&sort=priority,desc');
    expect(withIncludeClosed(current, true).toString()).toBe(
      'sort=dueDate%2Cdesc&sort=priority%2Cdesc&includeClosed=true',
    );
    expect(withIncludeClosed(search('includeClosed=true&page=2'), false).toString()).toBe('');
    expect(withSortPreset(search('page=4'), 'dueDateDesc').getAll('sort')).toEqual(['dueDate,desc', 'priority,desc']);
    expect(withSortPreset(current, 'dueDateAsc').toString()).toBe('');
    expect(withoutSort(search('sort=status&page=2&includeClosed=true')).toString()).toBe('includeClosed=true');
    expect(withPage(search('includeClosed=true'), 'page', 2).toString()).toBe('includeClosed=true&page=2');
    expect(withPage(search('page=2'), 'page', 1).toString()).toBe('');
  });
});

describe('the integrated dashboard in the URL (SCR-04)', () => {
  it('reads "mine only" and a page per list', () => {
    expect(readDashboardSearch(search(''))).toEqual({
      overdueMine: false,
      overduePage: 1,
      dueSoonPage: 1,
      projectPage: 1,
    });
    expect(readDashboardSearch(search('overdueMine=true&overduePage=2&dueSoonPage=3&projectPage=4'))).toEqual({
      overdueMine: true,
      overduePage: 2,
      dueSoonPage: 3,
      projectPage: 4,
    });
    expect(readDashboardSearch(search('overdueMine=1')).overdueMine).toBe(false);
  });

  it('starts the overdue list from its first page when "mine only" changes; the other lists stay', () => {
    expect(withOverdueMine(search('overduePage=3&projectPage=2'), true).toString()).toBe(
      'projectPage=2&overdueMine=true',
    );
    expect(withOverdueMine(search('overdueMine=true&overduePage=2'), false).toString()).toBe('');
  });
});
