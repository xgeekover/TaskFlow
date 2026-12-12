/**
 * Files for the attachment flows (E2E-10, E2E-12): real bytes of the kinds the server allows — it judges the bytes by
 * their signature and the name's extension (ADR-008 §3.4, D-050), never the part's Content-Type — and of kinds it
 * refuses. Built here instead of checked in, so the flows say exactly what they upload.
 */
import { readFileSync } from 'node:fs';
import { crc32, deflateSync } from 'node:zlib';

/** A file as a file chooser or a multipart part carries it (Playwright `FilePayload`). */
export interface SampleFile {
  name: string;
  mimeType: string;
  buffer: Buffer;
}

function pngChunk(type: string, data: Buffer): Buffer {
  const length = Buffer.alloc(4);
  length.writeUInt32BE(data.length);
  const body = Buffer.concat([Buffer.from(type, 'ascii'), data]);
  const checksum = Buffer.alloc(4);
  checksum.writeUInt32BE(crc32(body) >>> 0);
  return Buffer.concat([length, body, checksum]);
}

/** A `width` × `height` PNG of one colour (8-bit RGB, no interlace) that every browser decodes. */
export function pngBytes(width: number, height: number, [red, green, blue]: readonly [number, number, number]): Buffer {
  const header = Buffer.alloc(13);
  header.writeUInt32BE(width, 0);
  header.writeUInt32BE(height, 4);
  header.writeUInt8(8, 8); // bit depth
  header.writeUInt8(2, 9); // colour type: truecolour
  const row = Buffer.alloc(1 + width * 3); // filter byte 0, then the pixels
  for (let x = 0; x < width; x += 1) {
    row.writeUInt8(red, 1 + x * 3);
    row.writeUInt8(green, 2 + x * 3);
    row.writeUInt8(blue, 3 + x * 3);
  }
  const pixels = Buffer.concat(Array.from({ length: height }, () => row));
  return Buffer.concat([
    Buffer.from([0x89, 0x50, 0x4e, 0x47, 0x0d, 0x0a, 0x1a, 0x0a]),
    pngChunk('IHDR', header),
    pngChunk('IDAT', deflateSync(pixels)),
    pngChunk('IEND', Buffer.alloc(0)),
  ]);
}

/** A well-formed one-page PDF (`%PDF-` signature, cross-reference table with the real offsets). */
export function pdfBytes(text: string): Buffer {
  const content = `BT /F1 14 Tf 20 60 Td (${text}) Tj ET`;
  const objects = [
    '<< /Type /Catalog /Pages 2 0 R >>',
    '<< /Type /Pages /Kids [3 0 R] /Count 1 >>',
    '<< /Type /Page /Parent 2 0 R /MediaBox [0 0 320 120] /Contents 4 0 R /Resources << /Font << /F1 5 0 R >> >> >>',
    `<< /Length ${Buffer.byteLength(content, 'latin1')} >>\nstream\n${content}\nendstream`,
    '<< /Type /Font /Subtype /Type1 /BaseFont /Helvetica >>',
  ];
  let body = '%PDF-1.4\n';
  const offsets: number[] = [];
  objects.forEach((object, index) => {
    offsets.push(Buffer.byteLength(body, 'latin1'));
    body += `${index + 1} 0 obj\n${object}\nendobj\n`;
  });
  const xref = Buffer.byteLength(body, 'latin1');
  body += `xref\n0 ${objects.length + 1}\n0000000000 65535 f \n`;
  body += offsets.map((offset) => `${String(offset).padStart(10, '0')} 00000 n \n`).join('');
  body += `trailer\n<< /Size ${objects.length + 1} /Root 1 0 R >>\nstartxref\n${xref}\n%%EOF\n`;
  return Buffer.from(body, 'latin1');
}

export function pngFile(name: string, size = 48): SampleFile {
  return { name, mimeType: 'image/png', buffer: pngBytes(size, size, [32, 96, 160]) };
}

export function pdfFile(name: string, text = 'TaskFlow E2E'): SampleFile {
  return { name, mimeType: 'application/pdf', buffer: pdfBytes(text) };
}

export function textFile(name: string, text: string): SampleFile {
  return { name, mimeType: 'text/plain', buffer: Buffer.from(text, 'utf8') };
}

/** An HTML page with a script — refused by its bytes and its extension (415 `FILE_TYPE_NOT_ALLOWED`, U-04). */
export function htmlFile(name: string): SampleFile {
  return {
    name,
    mimeType: 'text/html',
    buffer: Buffer.from('<!doctype html><html><body><script>alert(1)</script></body></html>\n', 'utf8'),
  };
}

/** An SVG with an event handler — refused (415 `FILE_TYPE_NOT_ALLOWED`, U-03). */
export function svgFile(name: string): SampleFile {
  return {
    name,
    mimeType: 'image/svg+xml',
    buffer: Buffer.from('<svg xmlns="http://www.w3.org/2000/svg" onload="alert(1)"><rect width="8" height="8"/></svg>\n'),
  };
}

/** Two clipboard flavours of one copy, as a paste event carries them (`text/html` and `text/plain`). */
export interface ClipboardFlavours {
  html: string;
  text: string;
}

/**
 * The Excel range of the unit tests (tests/features/wiki/editor/paste/fixtures — README there): Excel's own `text/html`
 * with a `colspan=2` header, a `rowspan=2` cell and a `colspan=2` total, and the TSV `text/plain` of the same cells.
 * Read from there so the E2E pastes exactly what the unit tests pin (AC-372, AC-375).
 */
export function excelClipboard(): ClipboardFlavours {
  const fixtures = new URL('../../tests/features/wiki/editor/paste/fixtures/', import.meta.url);
  return {
    html: readFileSync(new URL('excel-range.html', fixtures), 'utf8'),
    text: readFileSync(new URL('excel-range.txt', fixtures), 'utf8'),
  };
}

/**
 * The same range as Excel itself writes it: every cell a `<td>`, the header row included (the fixture's `<th>` row is
 * the unit tests' addition — fixtures/README.md). Pasted into a page it makes a new table whose first row becomes the
 * header row (D-136, FR-360).
 */
export function excelClipboardAsExcelWritesIt(): ClipboardFlavours {
  const { html, text } = excelClipboard();
  return { html: html.replace(/<th\b/g, '<td').replace(/<\/th>/g, '</td>'), text };
}
