import { describe, expect, it } from 'vitest';

import { directionalParticle } from '@/lib/korean';

describe('the particle (으)로 after a status name (AC-067: "\'진행 중\'으로 이동했습니다")', () => {
  it.each([
    ['진행 중', 'euro'],
    ['검토', 'ro'],
    ['완료', 'ro'],
    ['할 일', 'ro'],
    ['취소', 'ro'],
    ['보류됨', 'euro'],
    ['단계 1', 'ro'],
    ['단계 3', 'euro'],
    ['QA', 'either'],
    ['', 'either'],
  ] as const)('%s → %s', (word, particle) => {
    expect(directionalParticle(word)).toBe(particle);
  });

  it('looks past closing quotes, brackets and spaces to the last real character', () => {
    expect(directionalParticle("'진행 중' ")).toBe('euro');
    // "'완료(최종)'으로" — the word read last is 최종.
    expect(directionalParticle('완료(최종)')).toBe('euro');
  });
});
