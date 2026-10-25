import { describe, expect, it } from 'vitest';

/**
 * Vitest only collects `tests/**` (vite.config.ts `test.include`). A test file placed next to the source in
 * `src/` would be silently skipped, so its absence is asserted here (decision-log D-045 G-02).
 */
const misplaced = Object.keys(import.meta.glob('/src/**/*.{test,spec}.{ts,tsx}'));

describe('test file location', () => {
  it('keeps every unit test under tests/ where Vitest collects it', () => {
    expect(misplaced).toEqual([]);
  });
});
