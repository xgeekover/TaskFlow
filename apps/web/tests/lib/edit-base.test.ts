import { describe, expect, it } from 'vitest';

import { changedFields, followServer, sameValue } from '@/lib/edit-base';

describe('edit base comparison (D-009)', () => {
  it('compares lists element by element, in order', () => {
    expect(sameValue(['a', 'b'], ['a', 'b'])).toBe(true);
    expect(sameValue(['a', 'b'], ['b', 'a'])).toBe(false);
    expect(sameValue(['a'], ['a', 'b'])).toBe(false);
    expect(sameValue([], [])).toBe(true);
    expect(sameValue('a', 'a')).toBe(true);
    expect(sameValue(false, '')).toBe(false);
  });

  it('does not report an equal list rebuilt from the same server data as a change', () => {
    const base = { labels: ['frontend', 'backend'], title: 'A' };
    expect(changedFields({ labels: ['frontend', 'backend'], title: 'A' }, base)).toEqual({});
    expect(changedFields({ labels: ['backend'], title: 'A' }, base)).toEqual({ labels: ['backend'] });
  });

  it('rebases an edit when only fields it does not edit changed on the server', () => {
    const base = { version: 3, values: { labels: ['frontend'] } };
    const server = { version: 4, values: { labels: ['frontend'] } };
    expect(followServer(base, server, true)).toEqual({ kind: 'rebase', base: server });
    expect(followServer(base, { version: 4, values: { labels: ['design'] } }, true)).toEqual({ kind: 'keep' });
  });
});
