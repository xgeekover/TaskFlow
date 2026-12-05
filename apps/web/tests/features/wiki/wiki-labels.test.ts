import { describe, expect, it } from 'vitest';

import enWiki from '@/i18n/en/wiki.json';
import koWiki from '@/i18n/ko/wiki.json';

/**
 * A button named with `aria-label` must carry its visible text inside that name (WCAG 2.5.3 "label in name" — axe
 * `label-content-name-mismatch`, serious). The W14 E2E found the English "Delete permanently" button named
 * "Delete 'title' permanently" on the trash screen; the per-row names of the wiki's text buttons are pinned here in
 * both languages.
 */
describe('wiki button names hold their visible text (label in name, W14)', () => {
  it.each([
    ['ko', koWiki],
    ['en', enWiki],
  ])('%s', (_language, wiki) => {
    const pairs: [visible: string, name: string][] = [
      [wiki.trash.restore, wiki.trash.restoreFor.replace('{{title}}', '회의록 Notes')],
      [wiki.trash.purge, wiki.trash.purgeFor.replace('{{title}}', '회의록 Notes')],
      [wiki.files.delete.confirm, wiki.files.delete.button.replace('{{name}}', 'chart.png')],
    ];
    for (const [visible, name] of pairs) {
      expect(name.toLowerCase(), `"${name}" holds "${visible}"`).toContain(visible.toLowerCase());
    }
  });
});
