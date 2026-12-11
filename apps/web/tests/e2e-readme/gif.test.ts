/// <reference types="node" />
import { deflateSync } from 'node:zlib';

import { describe, expect, it } from 'vitest';

import {
  decodePng,
  encodeGif,
  encodePng,
  FrameCollector,
  type GifFrame,
  lzwEncode,
  type RgbaImage,
  TRANSPARENT,
} from '../../e2e/readme/gif';

/**
 * The README GIF encoder (e2e/readme/gif.ts, README-01). Every GIF the encoder writes is read back here by an
 * independent decoder (blocks, LZW, transparency compositing), so a broken LZW, palette or frame differencing shows as
 * wrong pixels, not only as a different byte count.
 */

interface DecodedFrame {
  left: number;
  top: number;
  width: number;
  height: number;
  delayCs: number;
  disposal: number;
  transparentIndex: number | null;
  /** Pixels of this frame left transparent (the screen shows through). */
  transparentPixels: number;
  /** The whole screen after this frame, RGB per pixel. */
  screen: Uint8Array;
}

interface DecodedGif {
  header: string;
  width: number;
  height: number;
  loop: number | null;
  frames: DecodedFrame[];
  /** Clear codes seen after the first one of each frame's data (the 4,096-code table reset). */
  midStreamClears: number;
}

/** Where the decoder widened its code size: after the data code that made `indices` indices, ending at bit `bitEnd`. */
interface Widening {
  indices: number;
  from: number;
  bitEnd: number;
}

/**
 * Strict about the end: END is read at the decoder's own code width, and after it only the zero bits that fill the
 * last byte may follow — so an encoder that writes END narrower than the decoder reads it fails whenever no padding bit
 * is left to make up the difference.
 */
function lzwDecode(
  data: Uint8Array,
  minCodeSize: number,
  expected: number,
  onWiden?: (widening: Widening) => void,
): { indices: Uint8Array; clears: number } {
  const clear = 1 << minCodeSize;
  const end = clear + 1;
  const prefix = new Int32Array(4096);
  const suffix = new Uint8Array(4096);
  const lengths = new Int32Array(4096);
  for (let code = 0; code < clear; code += 1) {
    suffix[code] = code;
    lengths[code] = 1;
    prefix[code] = -1;
  }
  const out: number[] = [];
  let codeSize = minCodeSize + 1;
  let next = end + 1;
  let previous = -1;
  let clears = -1;
  let bitPosition = 0;
  const read = (): number => {
    let code = 0;
    for (let bit = 0; bit < codeSize; bit += 1, bitPosition += 1) {
      const byte = data[bitPosition >> 3];
      if (byte === undefined) {
        throw new Error('LZW data ended without an end code');
      }
      code |= ((byte >> (bitPosition & 7)) & 1) << bit;
    }
    return code;
  };
  const sequence = (code: number): number[] => {
    const values = new Array<number>(lengths[code]!);
    for (let c = code, i = lengths[code]! - 1; c >= 0; c = prefix[c]!, i -= 1) {
      values[i] = suffix[c]!;
    }
    return values;
  };
  for (;;) {
    const code = read();
    if (code === clear) {
      clears += 1;
      codeSize = minCodeSize + 1;
      next = end + 1;
      previous = -1;
      continue;
    }
    if (code === end) {
      break;
    }
    if (previous < 0) {
      if (code >= clear) {
        throw new Error(`first code after a clear is ${code}`);
      }
      out.push(code);
      previous = code;
      continue;
    }
    let values: number[];
    if (code < next) {
      values = sequence(code);
    } else if (code === next) {
      const before = sequence(previous);
      values = [...before, before[0]!];
    } else {
      throw new Error(`LZW code ${code} beyond the table (${next})`);
    }
    out.push(...values);
    if (next < 4096) {
      prefix[next] = previous;
      suffix[next] = values[0]!;
      lengths[next] = lengths[previous]! + 1;
      next += 1;
      if (next >= 1 << codeSize && codeSize < 12) {
        onWiden?.({ indices: out.length, from: codeSize, bitEnd: bitPosition });
        codeSize += 1;
      }
    }
    previous = code;
  }
  if (data.length !== Math.ceil(bitPosition / 8) || (data[bitPosition >> 3] ?? 0) >> (bitPosition & 7) !== 0) {
    throw new Error(`LZW data goes on after the end code (bit ${bitPosition} of ${data.length * 8})`);
  }
  if (out.length !== expected) {
    throw new Error(`LZW gave ${out.length} indices, the frame has ${expected}`);
  }
  return { indices: Uint8Array.from(out), clears: Math.max(clears, 0) };
}

function decodeGif(gif: Uint8Array): DecodedGif {
  let p = 0;
  const byte = () => {
    const value = gif[p];
    if (value === undefined) {
      throw new Error('GIF ended early');
    }
    p += 1;
    return value;
  };
  const uint16 = () => byte() | (byte() << 8);
  const subBlocks = (): Uint8Array => {
    const parts: number[] = [];
    for (let size = byte(); size > 0; size = byte()) {
      for (let i = 0; i < size; i += 1) {
        parts.push(byte());
      }
    }
    return Uint8Array.from(parts);
  };
  const header = String.fromCharCode(...gif.subarray(0, 6));
  p = 6;
  const width = uint16();
  const height = uint16();
  const packed = byte();
  byte(); // background
  byte(); // aspect
  const tableSize = packed & 0x80 ? 2 << (packed & 7) : 0;
  const palette = gif.subarray(p, p + tableSize * 3);
  p += tableSize * 3;
  const screen = new Uint8Array(width * height * 3);
  const frames: DecodedFrame[] = [];
  let loop: number | null = null;
  let control = { delayCs: 0, disposal: 0, transparentIndex: null as number | null };
  let midStreamClears = 0;
  for (;;) {
    const introducer = byte();
    if (introducer === 0x3b) {
      break;
    }
    if (introducer === 0x21) {
      const label = byte();
      const data = subBlocks();
      if (label === 0xf9) {
        control = {
          disposal: (data[0]! >> 2) & 7,
          delayCs: data[1]! | (data[2]! << 8),
          transparentIndex: data[0]! & 1 ? data[3]! : null,
        };
      } else if (label === 0xff && String.fromCharCode(...data.subarray(0, 11)) === 'NETSCAPE2.0') {
        loop = data[13]! | (data[14]! << 8);
      }
      continue;
    }
    if (introducer !== 0x2c) {
      throw new Error(`unexpected block 0x${introducer.toString(16)} at ${p - 1}`);
    }
    const left = uint16();
    const top = uint16();
    const frameWidth = uint16();
    const frameHeight = uint16();
    if (byte() !== 0) {
      throw new Error('local colour tables and interlacing are not expected');
    }
    const minCodeSize = byte();
    const { indices, clears } = lzwDecode(subBlocks(), minCodeSize, frameWidth * frameHeight);
    midStreamClears += clears;
    let transparentPixels = 0;
    for (let y = 0; y < frameHeight; y += 1) {
      for (let x = 0; x < frameWidth; x += 1) {
        const index = indices[y * frameWidth + x]!;
        if (index === control.transparentIndex) {
          transparentPixels += 1;
          continue;
        }
        const target = ((top + y) * width + left + x) * 3;
        screen.set(palette.subarray(index * 3, index * 3 + 3), target);
      }
    }
    frames.push({
      left,
      top,
      width: frameWidth,
      height: frameHeight,
      ...control,
      transparentPixels,
      screen: screen.slice(),
    });
  }
  return { header, width, height, loop, frames, midStreamClears };
}

/** RGB of an RGBA image. */
function rgbOf(image: RgbaImage): Uint8Array {
  const rgb = new Uint8Array(image.width * image.height * 3);
  for (let i = 0, o = 0; i < image.data.length; i += 4, o += 3) {
    rgb[o] = image.data[i]!;
    rgb[o + 1] = image.data[i + 1]!;
    rgb[o + 2] = image.data[i + 2]!;
  }
  return rgb;
}

/** A deterministic pseudo-random sequence (no Math.random — a failure must be reproducible). */
function random(seed: number): () => number {
  let state = seed >>> 0;
  return () => {
    state = (Math.imul(state, 1664525) + 1013904223) >>> 0;
    return state / 2 ** 32;
  };
}

function image(width: number, height: number, colourAt: (x: number, y: number) => number): RgbaImage {
  const data = new Uint8Array(width * height * 4);
  for (let y = 0; y < height; y += 1) {
    for (let x = 0; x < width; x += 1) {
      const rgb = colourAt(x, y);
      data.set([(rgb >> 16) & 0xff, (rgb >> 8) & 0xff, rgb & 0xff, 255], (y * width + x) * 4);
    }
  }
  return { width, height, data };
}

const frame = (img: RgbaImage, delayCs: number): GifFrame => ({ delayCs, load: () => img });

/** 100 distinct colours in a pattern — few enough for the exact palette. */
const patternColour = (x: number, y: number) => (((x * 7 + y * 3) % 100) * 0x020305) & 0xffffff;

describe('PNG decoding', () => {
  it('reads back RGBA rows written with each of the five filters', () => {
    const next = random(7);
    const original = image(13, 10, () => Math.floor(next() * 0xffffff));
    const decoded = decodePng(encodePng(original, (row) => row % 5));
    expect(decoded.width).toBe(13);
    expect(decoded.height).toBe(10);
    expect(Buffer.from(decoded.data).equals(Buffer.from(original.data))).toBe(true);
  });

  it('reads an RGB PNG (colour type 2) as opaque RGBA', () => {
    // Colour type 2, unfiltered rows; the decoder does not check CRCs, so they are left zero here.
    const width = 3;
    const height = 2;
    const raw = Buffer.alloc((width * 3 + 1) * height);
    const pixels = [
      [0, 0, 0, 0x40, 0, 0, 0x80, 0, 0],
      [0, 0, 0x80, 0x40, 0, 0x80, 0x80, 0, 0x80],
    ];
    pixels.forEach((row, y) => {
      raw[y * (width * 3 + 1)] = 0;
      raw.set(row, y * (width * 3 + 1) + 1);
    });
    const ihdr = Buffer.alloc(13);
    ihdr.writeUInt32BE(width, 0);
    ihdr.writeUInt32BE(height, 4);
    ihdr[8] = 8;
    ihdr[9] = 2;
    const chunks = (type: string, data: Buffer) => {
      const length = Buffer.alloc(4);
      length.writeUInt32BE(data.length);
      return Buffer.concat([length, Buffer.from(type, 'latin1'), data, Buffer.alloc(4)]);
    };
    const rgbPng = Buffer.concat([
      Buffer.from([137, 80, 78, 71, 13, 10, 26, 10]),
      chunks('IHDR', ihdr),
      chunks('IDAT', deflateSync(raw)),
      chunks('IEND', Buffer.alloc(0)),
    ]);
    const decoded = decodePng(rgbPng);
    expect(Array.from(decoded.data.subarray(0, 8))).toEqual([0, 0, 0, 255, 0x40, 0, 0, 255]);
    expect(Array.from(decoded.data.subarray(12, 16))).toEqual([0, 0, 0x80, 255]);
  });

  it('refuses what is not a PNG', () => {
    expect(() => decodePng(Uint8Array.of(1, 2, 3))).toThrow('not a PNG');
  });
});

describe('GIF encoding', () => {
  it('writes a looping GIF89a whose second frame is cropped to the changed pixels, the rest transparent', () => {
    const first = image(40, 30, patternColour);
    const second = image(40, 30, (x, y) =>
      x >= 10 && x < 15 && y >= 7 && y < 11 && (x + y) % 2 === 0 ? 0xff00aa : patternColour(x, y),
    );
    const gif = decodeGif(encodeGif([frame(first, 50), frame(second, 120)]));

    expect(gif.header).toBe('GIF89a');
    expect([gif.width, gif.height]).toEqual([40, 30]);
    expect(gif.loop).toBe(0);
    expect(gif.frames).toHaveLength(2);
    const [one, two] = gif.frames;
    expect(one).toMatchObject({ left: 0, top: 0, width: 40, height: 30, delayCs: 50, disposal: 1, transparentIndex: null });
    // Only the checkerboard pixels changed: their bounding box, and "do not dispose" so the rest stays.
    expect(two).toMatchObject({ left: 10, top: 7, width: 5, height: 4, delayCs: 120, disposal: 1, transparentIndex: TRANSPARENT });
    // Inside the box, the 10 pixels that did not change are transparent; the 10 that did are drawn.
    expect(two!.transparentPixels).toBe(10);
    expect(Buffer.from(one!.screen).equals(Buffer.from(rgbOf(first)))).toBe(true);
    expect(Buffer.from(two!.screen).equals(Buffer.from(rgbOf(second)))).toBe(true);
  });

  it('adds an unchanged frame to the previous delay instead of writing it, and finds changes at the edges', () => {
    const still = image(8, 8, patternColour);
    const moved = image(8, 8, (x, y) => (x === 3 && y === 5 ? 0x123456 : patternColour(x, y)));
    const corners = image(8, 8, (x, y) => (x === y && (x === 0 || x === 7) ? 0xabcdef : x === 3 && y === 5 ? 0x123456 : patternColour(x, y)));
    const gif = decodeGif(encodeGif([frame(still, 10), frame(still, 30), frame(moved, 200), frame(corners, 70)]));
    expect(gif.frames.map((f) => f.delayCs)).toEqual([40, 200, 70]);
    expect(gif.frames[1]).toMatchObject({ left: 3, top: 5, width: 1, height: 1, transparentPixels: 0 });
    expect(gif.frames[2]).toMatchObject({ left: 0, top: 0, width: 8, height: 8, transparentPixels: 62 });
    expect(Buffer.from(gif.frames[2]!.screen).equals(Buffer.from(rgbOf(corners)))).toBe(true);
  });

  it('survives the 4,096-code table reset on a large noisy frame (exact colours)', () => {
    const next = random(42);
    const colours = Array.from({ length: 250 }, () => Math.floor(next() * 0xffffff));
    const noisy = image(160, 120, () => colours[Math.floor(next() * colours.length)]!);
    const at = (x: number, y: number) => (y * 160 + x) * 4;
    const noisyAt = (x: number, y: number) =>
      (noisy.data[at(x, y)]! << 16) | (noisy.data[at(x, y) + 1]! << 8) | noisy.data[at(x, y) + 2]!;
    const shifted = image(160, 120, (x, y) => (y > 60 ? colours[(x * y) % 250]! : noisyAt(x, y)));
    const gif = decodeGif(encodeGif([frame(noisy, 10), frame(shifted, 10)]));
    expect(gif.midStreamClears).toBeGreaterThan(0);
    expect(Buffer.from(gif.frames[0]!.screen).equals(Buffer.from(rgbOf(noisy)))).toBe(true);
    expect(Buffer.from(gif.frames[1]!.screen).equals(Buffer.from(rgbOf(shifted)))).toBe(true);
  });

  it('round-trips long runs through LZW (codes that reference themselves)', () => {
    const indices = new Uint8Array(100_000);
    indices.fill(7, 0, 60_000);
    indices.fill(TRANSPARENT, 60_000);
    indices[99_999] = 0;
    const { indices: decoded } = lzwDecode(lzwEncode(indices), 8, indices.length);
    expect(Buffer.from(decoded).equals(Buffer.from(indices))).toBe(true);
  });

  it('writes END at the widened code size when the data ends on a code-size boundary', () => {
    // Noise over all 256 indices: mostly one- and two-index codes, so the table fills and resets (12-bit clears) often.
    const next = random(2026);
    const noise = Uint8Array.from({ length: 60_000 }, () => Math.floor(next() * 256));
    const widenings: Widening[] = [];
    lzwDecode(lzwEncode(noise), 8, noise.length, (widening) => widenings.push(widening));
    // A prefix that ends where a widening happened is encoded with the same codes up to that point, so its last data
    // code is the one after which the decoder reads one bit more. Every such prefix must decode, END included.
    expect(widenings.length).toBeGreaterThan(9);
    for (const widening of widenings) {
      const prefix = noise.subarray(0, widening.indices);
      const { indices } = lzwDecode(lzwEncode(prefix), 8, prefix.length);
      expect(Buffer.from(indices).equals(Buffer.from(prefix))).toBe(true);
    }
    // Among them a 9 → 10 boundary where an END of the old width would end exactly on a byte: no padding bit is left,
    // so an END written one bit too narrow runs the decoder past the data (checked by breaking the encoder, README-01).
    expect(widenings.some((w) => w.from === 9 && (w.bitEnd + 9) % 8 === 0)).toBe(true);
  });

  it('quantises more than 255 colours into the palette with a small error', () => {
    const gradient = image(256, 4, (x, y) => (x << 16) | ((255 - x) << 8) | (y * 60));
    const gif = decodeGif(encodeGif([frame(gradient, 100)]));
    const expected = rgbOf(gradient);
    const actual = gif.frames[0]!.screen;
    let worst = 0;
    for (let i = 0; i < expected.length; i += 1) {
      worst = Math.max(worst, Math.abs(expected[i]! - actual[i]!));
    }
    expect(worst).toBeLessThanOrEqual(12);
  });
});

describe('frame timing', () => {
  it('keeps the newest update within the minimum interval, turns idle time into delay and holds the last frame', () => {
    const collector = new FrameCollector<string>(0.1);
    collector.add(100.0, 'a');
    collector.add(100.05, 'b');
    collector.add(100.12, 'c');
    collector.add(100.5, 'd');
    expect(collector.finish(101.0, 2)).toEqual([
      { image: 'b', delayCs: 12 },
      { image: 'c', delayCs: 38 },
      { image: 'd', delayCs: 250 },
    ]);
  });
});
