/**
 * Keyboard shortcuts of the editor in the platform's words (W10 review R7): TipTap's `Mod` is ⌘ on Apple platforms and
 * Ctrl elsewhere. A shortcut is written once as `Mod+Shift+Z`; {@link ariaKeyShortcut} gives the `aria-keyshortcuts`
 * value (`Meta+Shift+Z` / `Control+Shift+Z` — WAI-ARIA key names) and {@link shortcutLabel} the text a person reads
 * (`⇧⌘Z` / `Ctrl+Shift+Z`). Nothing on screen says "Mod".
 */
export type Shortcut = `Mod+${string}`;

interface NavigatorWithUaData {
  userAgentData?: { platform?: string };
  platform?: string;
  userAgent?: string;
}

/** True on macOS and iOS, where `Mod` is ⌘. */
export function isApplePlatform(nav: NavigatorWithUaData | undefined = globalThis.navigator): boolean {
  const platform = nav?.userAgentData?.platform || nav?.platform || nav?.userAgent || '';
  return /mac|iphone|ipad|ipod/i.test(platform);
}

const APPLE_SYMBOLS: Record<string, string> = { Mod: '⌘', Shift: '⇧', Alt: '⌥' };
/** Apple's order of modifier symbols (⌃⌥⇧⌘), then the key. */
const APPLE_ORDER = ['Alt', 'Shift', 'Mod'];

/** The `aria-keyshortcuts` value: `Mod` becomes `Meta` (Apple) or `Control`. */
export function ariaKeyShortcut(shortcut: Shortcut, apple: boolean): string {
  return shortcut
    .split('+')
    .map((part) => (part === 'Mod' ? (apple ? 'Meta' : 'Control') : part))
    .join('+');
}

/** The shortcut as a person reads it: `⌘B`, `⇧⌘Z`, `⌥⌘1` on Apple platforms; `Ctrl+B`, `Ctrl+Shift+Z` elsewhere. */
export function shortcutLabel(shortcut: Shortcut, apple: boolean): string {
  const parts = shortcut.split('+');
  const key = parts.at(-1) ?? '';
  const modifiers = parts.slice(0, -1);
  if (!apple) {
    return [...modifiers.map((part) => (part === 'Mod' ? 'Ctrl' : part)), key].join('+');
  }
  const ordered = APPLE_ORDER.filter((name) => modifiers.includes(name));
  return ordered.map((name) => APPLE_SYMBOLS[name] ?? name).join('') + key;
}
