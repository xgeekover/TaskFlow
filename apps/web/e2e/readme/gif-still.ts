/**
 * `node e2e/readme/gif-still.ts <file.gif> <frame|last|0.5> <out.png>` — writes one frame of a README GIF, as the viewer
 * sees it (the frames before it composited, after quantisation), as a PNG: to check that text stays readable after
 * changing the capture settings (README-01). Prints the GIF's frame count and length. A developer tool, not a test —
 * the encoder's own test is tests/e2e-readme/gif.test.ts. Runs with Node's type stripping (Node built-ins only).
 */
import { readFileSync, writeFileSync } from 'node:fs';

type Gif = typeof import('./gif');

interface Still {
  frames: number;
  seconds: number;
  width: number;
  height: number;
  rgba: Uint8Array;
}

function lzw(data: Uint8Array, minCodeSize: number, count: number): Uint8Array {
  const clear = 1 << minCodeSize;
  const prefix = new Int32Array(4096);
  const suffix = new Uint8Array(4096);
  const first = new Uint8Array(4096);
  const length = new Int32Array(4096);
  for (let code = 0; code < clear; code += 1) {
    [prefix[code], suffix[code], first[code], length[code]] = [-1, code, code, 1];
  }
  const out = new Uint8Array(count);
  let written = 0;
  let size = minCodeSize + 1;
  let next = clear + 2;
  let previous = -1;
  let position = 0;
  const put = (code: number) => {
    const n = length[code]!;
    for (let c = code, i = written + n - 1; c >= 0; c = prefix[c]!, i -= 1) {
      if (i < count) out[i] = suffix[c]!;
    }
    written += n;
  };
  while (position + size <= data.length * 8 && written < count) {
    let code = 0;
    for (let bit = 0; bit < size; bit += 1, position += 1) {
      code |= ((data[position >> 3]! >> (position & 7)) & 1) << bit;
    }
    if (code === clear) {
      [size, next, previous] = [minCodeSize + 1, clear + 2, -1];
      continue;
    }
    if (code === clear + 1) break;
    if (previous >= 0 && next < 4096) {
      const head = code < next ? first[code]! : first[previous]!;
      [prefix[next], suffix[next], first[next], length[next]] = [previous, head, first[previous]!, length[previous]! + 1];
      next += 1;
    }
    put(code);
    if (next >= 1 << size && size < 12) size += 1;
    previous = code;
  }
  return out;
}

function still(gif: Uint8Array, pick: (frames: number) => number): Still {
  let p = 13;
  const width = gif[6]! | (gif[7]! << 8);
  const height = gif[8]! | (gif[9]! << 8);
  const palette = gif.subarray(p, p + (gif[10]! & 0x80 ? 3 * (2 << (gif[10]! & 7)) : 0));
  p += palette.length;
  const blocks = (): Uint8Array => {
    const parts: Uint8Array[] = [];
    for (let size = gif[p++]!; size > 0; size = gif[p++]!) {
      parts.push(gif.subarray(p, p + size));
      p += size;
    }
    return Buffer.concat(parts);
  };
  // First pass: the frame count and delays, to resolve "last" and fractions.
  const delays: number[] = [];
  const images: { at: number; transparent: number | null }[] = [];
  let transparent: number | null = null;
  let delay = 0;
  while (p < gif.length && gif[p] !== 0x3b) {
    const introducer = gif[p++]!;
    if (introducer === 0x21) {
      const label = gif[p++]!;
      const data = blocks();
      if (label === 0xf9) {
        delay = data[1]! | (data[2]! << 8);
        transparent = data[0]! & 1 ? data[3]! : null;
      }
    } else {
      images.push({ at: p, transparent });
      delays.push(delay);
      p += 10;
      blocks();
    }
  }
  const target = Math.min(images.length - 1, Math.max(0, pick(images.length)));
  const rgba = new Uint8Array(width * height * 4).fill(255);
  for (let index = 0; index <= target; index += 1) {
    p = images[index]!.at;
    const left = gif[p]! | (gif[p + 1]! << 8);
    const top = gif[p + 2]! | (gif[p + 3]! << 8);
    const w = gif[p + 4]! | (gif[p + 5]! << 8);
    const h = gif[p + 6]! | (gif[p + 7]! << 8);
    const minCodeSize = gif[p + 9]!;
    p += 10;
    const indices = lzw(blocks(), minCodeSize, w * h);
    for (let i = 0; i < w * h; i += 1) {
      const colour = indices[i]!;
      if (colour === images[index]!.transparent) continue;
      const o = ((top + Math.floor(i / w)) * width + left + (i % w)) * 4;
      rgba.set(palette.subarray(colour * 3, colour * 3 + 3), o);
    }
  }
  return { frames: images.length, seconds: delays.reduce((a, b) => a + b, 0) / 100, width, height, rgba };
}

async function main(): Promise<number> {
  const [file, which, out] = process.argv.slice(2);
  if (!file || !which || !out) {
    process.stderr.write('usage: node e2e/readme/gif-still.ts <file.gif> <frame|last|0.5> <out.png>\n');
    return 2;
  }
  const { encodePng } = (await import(new URL('./gif.ts', import.meta.url).href)) as Gif;
  const pick = (frames: number) =>
    which === 'last' ? frames - 1 : which.includes('.') ? Math.round(Number(which) * (frames - 1)) : Number(which);
  const result = still(readFileSync(file), pick);
  writeFileSync(out, encodePng({ width: result.width, height: result.height, data: result.rgba }));
  process.stdout.write(`${file}: ${result.frames} frames, ${result.seconds.toFixed(1)} s → ${out}\n`);
  return 0;
}

void main().then((code) => process.exit(code));
