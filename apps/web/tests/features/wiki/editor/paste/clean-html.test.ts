import { describe, expect, it } from 'vitest';

import { cleanPastedHtml } from '@/features/wiki/editor/paste/clean-html';

import { excelClipboard, webPageClipboard } from '../../../../support/wiki-paste';

/**
 * The `transformPastedHTML` step of the wiki paste (FR-360, ADR-013 §3.10, AC-372): comments, `<style>`, Office
 * namespaces, `class` and `style` go before the schema reads the HTML.
 */
describe('pasted HTML cleaner (FR-360, AC-372)', () => {
  it('cleans the Excel fixture: no comment, style, class, Office namespace — the table structure stays', () => {
    const cleaned = cleanPastedHtml(excelClipboard().html ?? '');
    for (const gone of ['<!--', '-->', 'StartFragment', '<style', 'mso-', 'class=', 'style=', 'xmlns', 'x:num', 'x:fmla', '.xl65']) {
      expect(cleaned, gone).not.toContain(gone);
    }
    for (const kept of ['<table', '<th colspan=2', '<td rowspan=2', '<td colspan=2', '첫 줄<br>', '상반<font>기</font>', 'width=96']) {
      expect(cleaned, kept).toContain(kept);
    }
  });

  it('cleans the web page fixture link down to href and its text attributes', () => {
    const cleaned = cleanPastedHtml(webPageClipboard().html ?? '');
    expect(cleaned).toContain(
      '<a href="https://example.com/docs/tables?from=wiki#paste" rel="nofollow ugc" target="_self" title="표 문서">표 붙여넣기 문서</a>',
    );
    expect(cleaned).not.toMatch(/style=|class=|StartFragment/);
  });

  it('removes comments, conditional comments and the downlevel-revealed markers (keeping what is between them)', () => {
    expect(cleanPastedHtml('<p>a<!--StartFragment-->b<!--EndFragment--></p>')).toBe('<p>ab</p>');
    expect(cleanPastedHtml('<!--[if gte mso 9]><xml><x:ExcelWorkbook/></xml><![endif]--><p>x</p>')).toBe('<p>x</p>');
    expect(cleanPastedHtml('<p><![if !supportLists]>1.<![endif]>item</p>')).toBe('<p>1.item</p>');
    expect(cleanPastedHtml('<p>open<!-- never closed')).toBe('<p>open');
  });

  it('removes style, script, title and xml elements with their content', () => {
    expect(cleanPastedHtml('<style>\n<!--td {color:red}-->\n</style><p>x</p>')).toBe('<p>x</p>');
    expect(cleanPastedHtml('<STYLE type="text/css">p{}</STYLE><script>alert(1)</script><title>t</title><p>x</p>')).toBe('<p>x</p>');
  });

  it('unwraps Office namespace elements and drops namespace attributes', () => {
    expect(cleanPastedHtml('<p class=MsoNormal>Word<o:p></o:p> text<o:p>&nbsp;</o:p></p>')).toBe('<p>Word text&nbsp;</p>');
    expect(cleanPastedHtml('<v:shape id="s" style="width:1pt"><v:imagedata src="x.png"/></v:shape><p>x</p>')).toBe('<p>x</p>');
    expect(cleanPastedHtml('<html xmlns:o="urn:schemas-microsoft-com:office:office" xmlns="http://www.w3.org/TR/REC-html40"><td x:num="1" x:str>1</td>')).toBe(
      '<html><td>1</td>',
    );
  });

  it('removes class and style in any case and quoting, keeps the other attributes', () => {
    expect(cleanPastedHtml(`<td CLASS=xl65 Style='a:b' colspan="2" rowspan=3>x</td>`)).toBe('<td colspan="2" rowspan=3>x</td>');
    expect(cleanPastedHtml('<a href="/x" style="content: \'>\'" class="a b">y</a>')).toBe('<a href="/x">y</a>');
    expect(cleanPastedHtml('<img src="/p.png" alt="a" class="i" />')).toBe('<img src="/p.png" alt="a" />');
    expect(cleanPastedHtml('<br class=x>')).toBe('<br>');
  });

  it('keeps language-* class tokens on pre and code only', () => {
    expect(cleanPastedHtml('<pre class="hl"><code class="hljs language-JSON x">{}</code></pre>')).toBe(
      '<pre><code class="language-JSON">{}</code></pre>',
    );
    expect(cleanPastedHtml('<p class="language-ts">x</p>')).toBe('<p>x</p>');
  });

  it('leaves a tag it cannot read for the schema to judge', () => {
    expect(cleanPastedHtml('<p title="unbalanced>x</p>')).toBe('<p title="unbalanced>x</p>');
  });

  it('removes each dropped element up to its own end tag, and leaves one whose end tag never comes', () => {
    expect(cleanPastedHtml('<style>a</style><p>1</p><STYLE>b<p>2</p></style ><p>3</p>')).toBe('<p>1</p><p>3</p>');
    expect(cleanPastedHtml('<script>c</style>d</script><p>1</p>')).toBe('<p>1</p>');
    // An unclosed <style> stays (the browser reads the rest as its text and the schema ignores it); others still go.
    expect(cleanPastedHtml('<style>x<p>1</p><script>c</script><p>2</p><style>y')).toBe('<style>x<p>1</p><p>2</p><style>y');
    expect(cleanPastedHtml('<xml>keep<p>x</p>')).toBe('<xml>keep<p>x</p>');
  });
});

/**
 * W11 review R1: a crafted clipboard (a page's copy handler can write any text/html) must not freeze the tab. Each
 * pattern below made a step of the old cleaner quadratic — '<style ' at 280k characters took 8.8 s, so about 1 MB
 * would take minutes. Linear, about 1 MB is cleaned in a few to some tens of milliseconds (measured 2–60 ms). The bound
 * leaves room for a loaded machine — the gate runs two suites at once, with jsdom workers and garbage collection (W11
 * review L1) — and is still about 76 times below the 76 s the old cleaner took on 1 MB of '<![if '. The best of two
 * runs is taken, so a garbage collection or the first compilation does not decide the result.
 */
describe('pasted HTML cleaner — linear time on adversarial input (W11 review R1)', () => {
  const SIZE = 1_000_000;
  const BOUND_MS = 1000;

  function bestTime(html: string): number {
    let best = Number.POSITIVE_INFINITY;
    for (let run = 0; run < 2; run++) {
      const started = performance.now();
      cleanPastedHtml(html);
      best = Math.min(best, performance.now() - started);
    }
    return best;
  }

  it.each([
    ['a <style start tag that never closes', '<style '],
    ['an Office namespace tag that never closes', '<o:p '],
    ['a namespace tag with an unclosed quoted attribute', '<a:b c="'],
    ['a downlevel conditional that never closes', '<![if '],
    ['quoted attributes that alternate quotes across tags', `<a:b "'`],
    ['<style> elements without an end tag', '<style>'],
    ['<script> elements without an end tag', '<script>'],
    ['a start tag with an unclosed quoted attribute', '<a b="'],
    ['<xml> elements holding a <title>, neither ever closed', '<xml><title>'],
  ])(`cleans about 1 MB of %s in under ${BOUND_MS} ms`, (_name, unit) => {
    const html = unit.repeat(Math.ceil(SIZE / unit.length));
    expect(html.length).toBeGreaterThanOrEqual(SIZE);
    expect(bestTime(html)).toBeLessThan(BOUND_MS);
  });

  it(`cleans the realistic Excel shape (500 rows × 50 cells, about 930 KB) in under ${BOUND_MS} ms`, () => {
    const cell = '<td class=xl65 width=96 style="mso-number-format:General;width:72pt" x:num>1,200</td>';
    const html = `<table>${`<tr height=20 style="height:15.0pt">${cell.repeat(50)}</tr>`.repeat(500)}</table>`;
    expect(bestTime(html)).toBeLessThan(BOUND_MS);
    expect(cleanPastedHtml(html)).toBe(`<table>${`<tr height=20>${'<td width=96>1,200</td>'.repeat(50)}</tr>`.repeat(500)}</table>`);
  });
});
