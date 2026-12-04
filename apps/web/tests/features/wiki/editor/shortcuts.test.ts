import { describe, expect, it } from 'vitest';

import { ariaKeyShortcut, isApplePlatform, shortcutLabel } from '@/features/wiki/editor/shortcuts';

/** Shortcuts in the platform's words (W10 review R7): `Mod` is ⌘/Meta on Apple platforms, Ctrl/Control elsewhere. */
describe('editor shortcuts (R7)', () => {
  it('aria-keyshortcuts uses the WAI-ARIA key names', () => {
    expect(ariaKeyShortcut('Mod+B', false)).toBe('Control+B');
    expect(ariaKeyShortcut('Mod+B', true)).toBe('Meta+B');
    expect(ariaKeyShortcut('Mod+Shift+Z', false)).toBe('Control+Shift+Z');
    expect(ariaKeyShortcut('Mod+Alt+1', true)).toBe('Meta+Alt+1');
  });

  it('the label says Ctrl+… or the Apple symbols in their order, never "Mod"', () => {
    expect(shortcutLabel('Mod+S', false)).toBe('Ctrl+S');
    expect(shortcutLabel('Mod+Shift+Z', false)).toBe('Ctrl+Shift+Z');
    expect(shortcutLabel('Mod+S', true)).toBe('⌘S');
    expect(shortcutLabel('Mod+Shift+Z', true)).toBe('⇧⌘Z');
    expect(shortcutLabel('Mod+Alt+1', true)).toBe('⌥⌘1');
    for (const apple of [true, false]) {
      expect(shortcutLabel('Mod+Shift+7', apple)).not.toMatch(/Mod/);
    }
  });

  it('detects Apple platforms from userAgentData, platform or the user agent', () => {
    expect(isApplePlatform({ userAgentData: { platform: 'macOS' } })).toBe(true);
    expect(isApplePlatform({ platform: 'MacIntel' })).toBe(true);
    expect(isApplePlatform({ platform: '', userAgent: 'Mozilla/5.0 (iPhone; CPU iPhone OS 18_0 like Mac OS X)' })).toBe(true);
    expect(isApplePlatform({ userAgentData: { platform: 'Windows' } })).toBe(false);
    expect(isApplePlatform({ platform: 'Win32' })).toBe(false);
    expect(isApplePlatform({ platform: 'Linux x86_64' })).toBe(false);
    expect(isApplePlatform({})).toBe(false);
  });
});
