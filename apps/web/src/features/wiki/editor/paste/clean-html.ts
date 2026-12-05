/**
 * The `transformPastedHTML` step of the wiki paste plugin (FR-360, ADR-013 §3.10). Before ProseMirror reads pasted
 * HTML into the schema, the parts that only carry presentation or Office bookkeeping are removed:
 * - comments: the clipboard's `<!--StartFragment-->`/`<!--EndFragment-->` markers, Excel's `<style>` body wrapped in a
 *   comment, and Office conditional comments (`<!--[if gte mso 9]>…<![endif]-->`, and the downlevel-revealed
 *   `<![if …]>`/`<![endif]>` markers — the content between those stays);
 * - `<style>` elements (Excel's `.xl65 {…}` cell classes), and `<script>`, `<title>` and Office `<xml>` islands;
 * - Office namespace elements (`<o:p>`, `<v:shape>` … — the tags go, text inside stays) and namespace attributes
 *   (`xmlns`, `xmlns:o`, `x:num`, `x:str` …);
 * - every `class` and `style` attribute. One exception: `language-*` tokens on `<pre>`/`<code>` stay, because the code
 *   block reads its language from them and normalises it (§3.5 — `language-JSON` → `json`).
 *
 * It works on the string: the wiki sources never build DOM from an HTML string (the tripwire in
 * `tests/features/wiki/no-html-rendering.test.ts`). It is hygiene, not the safety boundary — ProseMirror parses the
 * result in a detached document and the schema keeps only its own nodes, marks and attributes (§3.5, §3.7). A tag it
 * cannot read (an unbalanced quote) is left as it is for the schema to judge.
 *
 * Every step is linear in the length of the HTML (W11 review R1 — a crafted clipboard must not freeze the tab): no
 * pattern's unquoted run crosses a `<` or `>`, so a tag that never closes stops its match at the next tag, and the
 * body of a `<style>`/`<script>`/`<title>`/`<xml>` element is found with one forward search for its end tag. An
 * element whose end tag never comes is left as it is (as before — the browser reads the rest as its raw text anyway),
 * and later start tags of that name are not searched again.
 */

const COMMENT = /<!--[\s\S]*?(?:-->|$)/g;
const DOWNLEVEL_CONDITIONAL = /<!\[(?:if\b[^\]<>]*|endif)\]>/gi;
const DROPPED_NAMES = ['style', 'script', 'title', 'xml'];
const NAMESPACED_TAG = /<\/?[a-z][\w.-]*:[\w.-]+(?:\s(?:[^<>"']|"[^"]*"|'[^']*')*)?\/?>/gi;
const START_TAG = /<([a-z][\w-]*)((?:\s+[^\s"'<>/=]+(?:\s*=\s*(?:"[^"]*"|'[^']*'|[^\s"'<>`=]+))?)*)\s*(\/?)>/gi;
const ATTRIBUTE = /\s+([^\s"'<>/=]+)(?:\s*=\s*("[^"]*"|'[^']*'|[^\s"'<>`=]+))?/g;
const LANGUAGE_TOKEN = /^language-[^\s"'<>&]*$/i;
const CODE_TAGS = new Set(['pre', 'code']);

function unquote(value: string): string {
  const first = value.charAt(0);
  return (first === '"' || first === "'") && value.endsWith(first) ? value.slice(1, -1) : value;
}

/** The attributes of one start tag without `class` (but its `language-*` on pre/code), `style` and namespaces. */
function keptAttributes(tag: string, attributes: string): string {
  let kept = '';
  for (const [, name = '', value] of attributes.matchAll(ATTRIBUTE)) {
    const lower = name.toLowerCase();
    if (lower === 'style' || lower === 'xmlns' || lower.includes(':')) {
      continue;
    }
    if (lower === 'class') {
      const languages = CODE_TAGS.has(tag.toLowerCase())
        ? unquote(value ?? '')
            .split(/\s+/)
            .filter((token) => LANGUAGE_TOKEN.test(token))
        : [];
      if (languages.length > 0) {
        kept += ` class="${languages.join(' ')}"`;
      }
      continue;
    }
    kept += value === undefined ? ` ${name}` : ` ${name}=${value}`;
  }
  return kept;
}

/**
 * `<style>`, `<script>`, `<title>` and `<xml>` elements removed with their content, up to the first end tag of the same
 * name. One pass: the search for an end tag starts where the start tag ends, and the next start tag is looked for
 * after the end tag found; a name whose end tag is missing is not searched for again.
 */
function withoutDroppedElements(html: string): string {
  const start = new RegExp(`<(${DROPPED_NAMES.join('|')})\\b[^<>]*>`, 'gi');
  const ends = new Map(DROPPED_NAMES.map((name) => [name, new RegExp(`</${name}\\s*>`, 'gi')]));
  const unclosed = new Set<string>();
  let out = '';
  let from = 0;
  for (let found = start.exec(html); found !== null; found = start.exec(html)) {
    const name = (found[1] ?? '').toLowerCase();
    const end = ends.get(name);
    if (end === undefined || unclosed.has(name)) {
      continue;
    }
    end.lastIndex = start.lastIndex;
    if (end.exec(html) === null) {
      unclosed.add(name);
      continue;
    }
    out += html.slice(from, found.index);
    from = end.lastIndex;
    start.lastIndex = from;
  }
  return out + html.slice(from);
}

/** Pasted HTML without comments, `<style>`, Office namespaces, `class` and `style`. */
export function cleanPastedHtml(html: string): string {
  return withoutDroppedElements(html.replace(COMMENT, '').replace(DOWNLEVEL_CONDITIONAL, ''))
    .replace(NAMESPACED_TAG, '')
    .replace(
      START_TAG,
      (_tag: string, name: string, attributes: string, selfClosing: string) =>
        `<${name}${keptAttributes(name, attributes)}${selfClosing === '' ? '' : ' /'}>`,
    );
}
