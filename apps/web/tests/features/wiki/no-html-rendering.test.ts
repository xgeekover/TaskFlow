import { describe, expect, it } from 'vitest';

/**
 * The wiki never renders HTML strings (ADR-013 §3.7 "렌더링", AC-371): stored documents are drawn by the TipTap schema
 * only (the read view is `editable: false`). A tripwire over the sources of `src/features/wiki` and the wiki pages: any
 * of the HTML sinks below fails this test — `innerHTML`/`outerHTML`, `dangerouslySetInnerHTML`, `insertAdjacentHTML`,
 * `generateHTML`, `createContextualFragment`, `DOMParser`/`parseFromString`, `document.write`, `srcdoc`, `setHTML`,
 * and the cheap spellings around the word check (`el['inner' + 'HTML']`, a bare `'HTML'` string — W10 review R8). It
 * is a tripwire, not a proof: code assembled at run time from other pieces is out of its reach.
 */
const SOURCES = {
  ...import.meta.glob('/src/features/wiki/**/*.{ts,tsx}', { query: '?raw', import: 'default', eager: true }),
  ...import.meta.glob('/src/pages/wiki/**/*.{ts,tsx}', { query: '?raw', import: 'default', eager: true }),
} as Record<string, string>;

const QUOTE = `['"\`]`;
const BANNED = new RegExp(
  [
    String.raw`\b(?:innerHTML|outerHTML|dangerouslySetInnerHTML|insertAdjacentHTML|generateHTML)\b`,
    String.raw`\b(?:createContextualFragment|DOMParser|parseFromString|parseHTMLUnsafe|setHTML|setHTMLUnsafe)\b`,
    String.raw`\bsrc[dD]oc\b`,
    String.raw`\bdocument\s*\.\s*write(?:ln)?\b`,
    // The name split into strings: 'inner' + 'HTML', `outer${…}`, el[prop + 'HTML'].
    `${QUOTE}(?:inner|outer)(?:${QUOTE}|\\$\\{)`,
    `${QUOTE}HTML${QUOTE}`,
  ].join('|'),
);

function htmlRenderingIn(sources: Record<string, string>): string[] {
  return Object.entries(sources)
    .filter(([, text]) => BANNED.test(text))
    .map(([path]) => path);
}

describe('no HTML rendering in the wiki (AC-371)', () => {
  it('scans the wiki sources, the editor included', () => {
    expect(Object.keys(SOURCES)).toEqual(
      expect.arrayContaining([
        '/src/features/wiki/editor/WikiContentView.tsx',
        '/src/features/wiki/editor/WikiEditor.tsx',
        '/src/features/wiki/editor/wiki-schema.ts',
        '/src/features/wiki/url-policy.ts',
        '/src/pages/wiki/WikiPageScreen.tsx',
      ]),
    );
  });

  it('finds none of the HTML sinks', () => {
    expect(htmlRenderingIn(SOURCES)).toEqual([]);
  });

  it('fails when one is added (the guard broken on purpose)', () => {
    for (const snippet of [
      'element.innerHTML = html;',
      'element.outerHTML = html;',
      '<div dangerouslySetInnerHTML={{ __html: html }} />',
      "import { generateHTML } from '@tiptap/html';",
      'node.insertAdjacentHTML("beforeend", html)',
      'document.createRange().createContextualFragment(html)',
      "const parsed = new DOMParser().parseFromString(html, 'text/html');",
      'document.write(html)',
      'document . writeln(html)',
      '<iframe srcDoc={html} />',
      'frame.srcdoc = html;',
      'element.setHTML(html)',
      'Document.parseHTMLUnsafe(html)',
      "element['inner' + 'HTML'] = html;",
      'element[`outer${suffix}`] = html;',
      "element[prop + 'HTML'] = html;",
      "Reflect.set(element, 'innerHTML', html);",
    ]) {
      expect(htmlRenderingIn({ '/src/features/wiki/x.tsx': snippet }), snippet).toEqual(['/src/features/wiki/x.tsx']);
    }
  });

  it('does not trip on the schema words the wiki does use', () => {
    for (const snippet of [
      "parseHTML: (element: HTMLElement) => element.getAttribute('href')",
      'renderHTML({ HTMLAttributes }) {',
      "editor.commands.setContent(doc, { emitUpdate: false });",
      'await navigator.clipboard.writeText(text);',
    ]) {
      expect(htmlRenderingIn({ '/src/features/wiki/x.tsx': snippet }), snippet).toEqual([]);
    }
  });
});
