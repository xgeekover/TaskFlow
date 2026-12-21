/// <reference types="node" />
import { readdirSync, readFileSync } from 'node:fs';
import { dirname, relative, resolve, sep } from 'node:path';
import { fileURLToPath } from 'node:url';

import { describe, expect, it } from 'vitest';

/**
 * D-146: content screens use the whole window width (AppShell.Main keeps its md padding, so content keeps its distance
 * from the window edge). Only forms, notice screens, short intro text and caps inside components keep a readable width.
 * jsdom has no layout, and the E2E viewport (1280 × 720 with the navigation shown) never reached the old 1000–1200 px
 * caps, so this is a source scan: a new `maw`, inline `maxWidth` or stylesheet `max-width` anywhere in src fails here
 * until it is classified in the lists below. Comments are left out first, so a comment that names a cap is not one.
 */
const WEB_ROOT = resolve(dirname(fileURLToPath(import.meta.url)), '../..');

/**
 * A `/* … *\/` or `//` comment, or a string literal. Strings are matched too and kept, so a route pattern such as
 * `'/my-tasks/*'` is not read as the start of a comment (a plain comment regex would drop the code up to the next `*\/`).
 */
const COMMENT_OR_STRING = /\/\*[\s\S]*?\*\/|\/\/[^\n]*|'(?:\\.|[^'\\\n])*'|"(?:\\.|[^"\\\n])*"|`(?:\\.|[^`\\])*`/g;

function withoutComments(source: string): string {
  return source.replace(COMMENT_OR_STRING, (token) => (token.startsWith('/') ? '' : token));
}

const SOURCES = Object.fromEntries(
  Object.entries(
    import.meta.glob<string>('/src/**/*.{ts,tsx}', { query: '?raw', import: 'default', eager: true }),
  ).map(([path, source]) => [path.replace(/^\//, ''), withoutComments(source)]),
);

/**
 * The page roots that lost their cap in D-146: the wiki, dashboard, my tasks, notifications, projects, task, workspace;
 * and the content screens added since, which never had one: system administration (D-147).
 */
const FULL_WIDTH_PAGES = [
  'src/pages/admin/AdminPage.tsx',
  'src/pages/dashboard/DashboardPage.tsx',
  'src/pages/my-tasks/MyTasksPage.tsx',
  'src/pages/notifications/NotificationsPage.tsx',
  'src/pages/projects/ProjectFieldSettingsPage.tsx',
  'src/pages/projects/ProjectListPage.tsx',
  'src/pages/projects/ProjectOverviewPage.tsx',
  'src/pages/tasks/TaskDetailPage.tsx',
  'src/pages/wiki/WikiLayout.tsx',
  'src/pages/workspaces/WorkspaceDetailPage.tsx',
];

/** Every `maw` that stays (D-146): notice screens, forms, intro text and caps inside components. */
const KEPT_MAW = [
  'src/components/InaccessiblePanel.tsx 560', // notice screen
  'src/components/StatusScreen.tsx 520', // notice screen
  'src/features/dashboard/ProjectTaskStats.tsx 480', // the status list inside the stats card
  'src/features/tasks/TaskTreeGrid.tsx 160', // a truncated cell
  'src/features/tasks/TaskTreeGrid.tsx 360', // a truncated title link
  'src/features/workspaces/WorkspaceMembersSection.tsx 360', // a form field
  'src/pages/projects/ProjectListPage.tsx 640', // intro text (the outer page cap is gone)
  'src/pages/projects/ProjectTaskListPage.tsx 480', // the columns MultiSelect
  'src/pages/settings/SettingsPage.tsx 640', // a form screen
  'src/pages/wiki/WikiHomePage.tsx 640', // intro text
  'src/pages/workspaces/WorkspaceListPage.tsx 640', // intro text
];

/** Inline style caps in components: an attachment preview image only. */
const KEPT_INLINE_MAX_WIDTH = ["src/features/attachments/AttachmentListing.tsx '100%'"];

/** Stylesheet caps: tree and bar labels, the gantt's last bar, and wiki images. None of them caps a page. */
const KEPT_CSS_MAX_WIDTH = [
  'src/features/tasks/task-tree.css 280px',
  'src/features/timeline/gantt.css 180px',
  'src/features/timeline/gantt.css calc(100% - 2px)',
  'src/features/wiki/editor/wiki-content.css 100%',
  'src/features/wiki/tree/wiki-tree.css 280px',
];

/** `maw={1100}`, `maw="xl"`, `maw: 1100` (a style-props object) — the value without braces or quotes. */
const MAW = /\bmaw\s*(?:=\s*\{\s*|=\s*|:\s*)(['"]?)([^'"}\s,]+)\1/g;
/** `maxWidth: 1100` or `maxInlineSize: '100%'` in an inline style object. */
const INLINE_MAX_WIDTH = /\b(?:maxWidth|maxInlineSize)\s*:\s*([^,}\n]+?)\s*[,}\n]/g;
/** A `max-width` or `max-inline-size` declaration (not a media query's `(max-width: …)`). */
const CSS_MAX_WIDTH = /(?<![-\w(])max-(?:width|inline-size)\s*:\s*([^;{}]+?)\s*;/g;
/** `w={1100}`, `miw={1100}` or `w="1100px"`: a fixed width of 100 px or more caps a page just as `maw` does. */
const FIXED_WIDTH = /\b(?:w|miw)\s*=\s*\{?\s*['"]?(\d{3,})(?![\d%])/g;
/** `width: 1100` or `inlineSize: '1100px'` in an inline style object (or `width: 1100px` in a CSS string). */
const INLINE_WIDTH = /\b(?:width|inlineSize)\s*:\s*['"]?(\d{3,})(?![\d%])/g;

/** The one fixed width of 100 px or more on the content screens: a control, not the page. */
const KEPT_PAGE_FIXED_WIDTH = ['src/pages/my-tasks/MyTasksPage.tsx 320']; // the sort Select

function found(sources: Record<string, string>, pattern: RegExp, group: number): string[] {
  return Object.entries(sources)
    .flatMap(([path, source]) => [...source.matchAll(pattern)].map((match) => `${path} ${match[group] ?? ''}`))
    .sort();
}

function stylesheets(): Record<string, string> {
  const src = resolve(WEB_ROOT, 'src');
  return Object.fromEntries(
    readdirSync(src, { recursive: true, encoding: 'utf8' })
      .filter((name) => name.endsWith('.css'))
      .map((name) => {
        const file = resolve(src, name);
        const css = readFileSync(file, 'utf8').replace(/\/\*[\s\S]*?\*\//g, '');
        return [relative(WEB_ROOT, file).split(sep).join('/'), css];
      }),
  );
}

describe('page widths (D-146)', () => {
  it('finds the sources it scans', () => {
    for (const page of FULL_WIDTH_PAGES) {
      expect(SOURCES[page], page).toBeTypeOf('string');
    }
    expect(Object.keys(stylesheets())).toEqual(expect.arrayContaining(['src/features/wiki/editor/wiki-content.css']));
  });

  it('leaves comments out of the sources, but not code that looks like one', () => {
    expect(withoutComments("a; // maw: 1100\n/* max-width */ b; {/* <Container> */}")).toBe('a; \n b; {}');
    expect(withoutComments("const routes = ['/a/*', '/b/*']; // c\nmaw={640}")).toBe(
      "const routes = ['/a/*', '/b/*']; \nmaw={640}",
    );
  });

  it('finds fixed widths in their spellings', () => {
    const sample = { 'x.tsx': '<Stack w={1100}><Box miw={ 1200 } /><Box w="1300px" /><Box w="100%" w={64} maw={640} />' };
    expect(found(sample, FIXED_WIDTH, 1)).toEqual(['x.tsx 1100', 'x.tsx 1200', 'x.tsx 1300']);
    const styles = { 'x.tsx': "style={{ width: 1100, inlineSize: '1200px', minWidth: 0, width: '100%' }}" };
    expect(found(styles, INLINE_WIDTH, 1)).toEqual(['x.tsx 1100', 'x.tsx 1200']);
  });

  it('keeps maw only on notice screens, forms, intro text and inside components', () => {
    expect(found(SOURCES, MAW, 2)).toEqual([...KEPT_MAW].sort());
  });

  it('puts no page cap on the content screens', () => {
    const pages = Object.fromEntries(FULL_WIDTH_PAGES.map((page) => [page, SOURCES[page] ?? '']));
    // Only the project list's intro text keeps its 640; the page's outer Stack has no cap.
    expect(found(pages, MAW, 2)).toEqual(['src/pages/projects/ProjectListPage.tsx 640']);
    const otherCaps = FULL_WIDTH_PAGES.filter((page) =>
      /\bmaxWidth\b|\bmaxInlineSize\b|max-width|<Container\b|\bmx=(?:"auto"|\{\s*['"]auto['"]\s*\})/.test(
        pages[page] ?? '',
      ),
    );
    expect(otherCaps).toEqual([]);
    // A fixed width caps a page as well: only the sort Select on my tasks has one.
    expect(found(pages, FIXED_WIDTH, 1)).toEqual(KEPT_PAGE_FIXED_WIDTH);
    expect(found(pages, INLINE_WIDTH, 1)).toEqual([]);
  });

  it('keeps inline style caps only inside components', () => {
    expect(found(SOURCES, INLINE_MAX_WIDTH, 1)).toEqual([...KEPT_INLINE_MAX_WIDTH].sort());
  });

  it('keeps stylesheet caps only on labels, bars and images', () => {
    expect(found(stylesheets(), CSS_MAX_WIDTH, 1)).toEqual([...KEPT_CSS_MAX_WIDTH].sort());
  });

  it('keeps the sign-in forms narrow and uses Container nowhere else', () => {
    expect(SOURCES['src/app/layouts/AuthLayout.tsx']).toMatch(/<Container size="xs"/);
    const containers = Object.entries(SOURCES)
      .filter(([, source]) => /<Container\b/.test(source))
      .map(([path]) => path);
    expect(containers).toEqual(['src/app/layouts/AuthLayout.tsx']);
  });
});
