/**
 * The README GIFs' encoder (README-01, part A1) — Node built-ins only: the machine and CI have no ffmpeg, gifski or
 * ImageMagick, and the repository takes no new dependency for a documentation tool. Used by the capture specs
 * (e2e/readme/recorder.ts) and unit-tested by tests/e2e-readme/gif.test.ts, which decodes what it writes.
 *
 * - PNG in: Chromium's screencast frames (8-bit RGB or RGBA, not interlaced), inflated with node:zlib and unfiltered
 *   (the five PNG filters). Alpha is ignored — a page screenshot is opaque.
 * - One global palette per clip: a 6-bit-per-channel colour histogram of every frame, split by median cut (the box
 *   with the largest squared error first) into at most {@link PALETTE_COLOURS} colours — or the exact colours when a
 *   clip has no more than that. Nearest colour by a weighted RGB distance, cached per colour, no dithering (flat UI and
 *   text stay crisp). Index {@link TRANSPARENT} is reserved for "unchanged".
 * - Frame differencing: a pixel whose palette index equals the one already on screen becomes transparent, and each
 *   frame is cropped to the bounding box of its changed pixels (disposal "do not dispose"). A frame that changes
 *   nothing only lengthens the previous frame's delay.
 * - GIF89a with the NETSCAPE2.0 loop extension, LZW with a minimum code size of 8 (a clear code when the table holds
 *   4,096 codes), per-frame delays in hundredths of a second.
 *
 * Runs with Node's type stripping as well as under Playwright and Vitest, so it uses erasable TypeScript only.
 */
import { crc32, deflateSync, inflateSync } from 'node:zlib';

export interface RgbaImage {
  readonly width: number;
  readonly height: number;
  /** `width × height × 4` bytes, row by row, R G B A. */
  readonly data: Uint8Array;
}

/** One frame for {@link encodeGif}: decoded on demand (twice — palette pass and encoding pass — to save memory). */
export interface GifFrame {
  readonly delayCs: number;
  load(): RgbaImage;
}

export interface GifOptions {
  /** NETSCAPE2.0 loop count; 0 = forever. */
  readonly loop?: number;
}

/** Palette entries for colours; the last index of the 256-entry table is the transparent "unchanged" one. */
export const PALETTE_COLOURS = 255;
export const TRANSPARENT = 255;

const PNG_SIGNATURE = Uint8Array.of(137, 80, 78, 71, 13, 10, 26, 10);
const MAX_GIF_DELAY_CS = 0xffff;

// ── PNG ──────────────────────────────────────────────────────────────────────────────────────────────────────────

function readUint32(bytes: Uint8Array, offset: number): number {
  return ((bytes[offset]! << 24) | (bytes[offset + 1]! << 16) | (bytes[offset + 2]! << 8) | bytes[offset + 3]!) >>> 0;
}

/** Width and height from a PNG's IHDR without decoding it (null when it is not a PNG). */
export function pngSize(png: Uint8Array): { width: number; height: number } | null {
  if (png.length < 24 || PNG_SIGNATURE.some((byte, index) => png[index] !== byte)) {
    return null;
  }
  return { width: readUint32(png, 16), height: readUint32(png, 20) };
}

function paeth(a: number, b: number, c: number): number {
  const p = a + b - c;
  const pa = Math.abs(p - a);
  const pb = Math.abs(p - b);
  const pc = Math.abs(p - c);
  if (pa <= pb && pa <= pc) {
    return a;
  }
  return pb <= pc ? b : c;
}

/** Decodes an 8-bit RGB or RGBA, non-interlaced PNG into RGBA. */
export function decodePng(png: Uint8Array): RgbaImage {
  if (pngSize(png) === null) {
    throw new Error('not a PNG');
  }
  let width = 0;
  let height = 0;
  let colourType = -1;
  const idat: Uint8Array[] = [];
  let offset = PNG_SIGNATURE.length;
  while (offset + 8 <= png.length) {
    const length = readUint32(png, offset);
    const type = String.fromCharCode(png[offset + 4]!, png[offset + 5]!, png[offset + 6]!, png[offset + 7]!);
    const data = png.subarray(offset + 8, offset + 8 + length);
    offset += 12 + length;
    if (type === 'IHDR') {
      width = readUint32(data, 0);
      height = readUint32(data, 4);
      const [bitDepth, colour, , , interlace] = data.subarray(8, 13);
      if (bitDepth !== 8 || (colour !== 2 && colour !== 6) || interlace !== 0) {
        throw new Error(`unsupported PNG: bit depth ${bitDepth}, colour type ${colour}, interlace ${interlace}`);
      }
      colourType = colour;
    } else if (type === 'IDAT') {
      idat.push(data);
    } else if (type === 'IEND') {
      break;
    }
  }
  if (colourType < 0 || width === 0 || height === 0) {
    throw new Error('PNG without a usable IHDR');
  }
  const channels = colourType === 6 ? 4 : 3;
  const stride = width * channels;
  const raw = inflateSync(Buffer.concat(idat));
  if (raw.length < (stride + 1) * height) {
    throw new Error(`PNG data too short: ${raw.length} bytes for ${width}×${height}`);
  }
  const out = new Uint8Array(width * height * 4);
  let previous = new Uint8Array(stride);
  let current = new Uint8Array(stride);
  for (let y = 0; y < height; y += 1) {
    const start = y * (stride + 1);
    const filter = raw[start]!;
    for (let i = 0; i < stride; i += 1) {
      const x = raw[start + 1 + i]!;
      const left = i >= channels ? current[i - channels]! : 0;
      const up = previous[i]!;
      const upLeft = i >= channels ? previous[i - channels]! : 0;
      switch (filter) {
        case 0:
          current[i] = x;
          break;
        case 1:
          current[i] = x + left;
          break;
        case 2:
          current[i] = x + up;
          break;
        case 3:
          current[i] = x + ((left + up) >> 1);
          break;
        case 4:
          current[i] = x + paeth(left, up, upLeft);
          break;
        default:
          throw new Error(`unknown PNG filter ${filter} in row ${y}`);
      }
    }
    let o = y * width * 4;
    for (let i = 0; i < stride; i += channels) {
      out[o] = current[i]!;
      out[o + 1] = current[i + 1]!;
      out[o + 2] = current[i + 2]!;
      out[o + 3] = channels === 4 ? current[i + 3]! : 255;
      o += 4;
    }
    [previous, current] = [current, previous];
  }
  return { width, height, data: out };
}

function chunk(type: string, data: Uint8Array): Buffer {
  const head = Buffer.alloc(8);
  head.writeUInt32BE(data.length, 0);
  head.write(type, 4, 'latin1');
  const crc = Buffer.alloc(4);
  crc.writeUInt32BE(crc32(Buffer.concat([head.subarray(4), data])) >>> 0, 0);
  return Buffer.concat([head, data, crc]);
}

/**
 * Encodes RGBA as a PNG (colour type 6). `filterOf(row)` picks each row's filter (0–4, default 0 — none); the unit test
 * uses it to exercise every filter of {@link decodePng}. Also handy to look at one frame of a clip.
 */
export function encodePng(image: RgbaImage, filterOf: (row: number) => number = () => 0): Buffer {
  const { width, height, data } = image;
  const stride = width * 4;
  const raw = Buffer.alloc((stride + 1) * height);
  for (let y = 0; y < height; y += 1) {
    const filter = filterOf(y);
    const row = y * stride;
    const start = y * (stride + 1);
    raw[start] = filter;
    for (let i = 0; i < stride; i += 1) {
      const x = data[row + i]!;
      const left = i >= 4 ? data[row + i - 4]! : 0;
      const up = y > 0 ? data[row - stride + i]! : 0;
      const upLeft = y > 0 && i >= 4 ? data[row - stride + i - 4]! : 0;
      const predictor = [0, left, up, (left + up) >> 1, paeth(left, up, upLeft)][filter];
      if (predictor === undefined) {
        throw new Error(`unknown PNG filter ${filter}`);
      }
      raw[start + 1 + i] = (x - predictor) & 0xff;
    }
  }
  const header = Buffer.alloc(13);
  header.writeUInt32BE(width, 0);
  header.writeUInt32BE(height, 4);
  header[8] = 8;
  header[9] = 6;
  return Buffer.concat([
    Buffer.from(PNG_SIGNATURE),
    chunk('IHDR', header),
    chunk('IDAT', deflateSync(raw)),
    chunk('IEND', new Uint8Array(0)),
  ]);
}

// ── Palette ──────────────────────────────────────────────────────────────────────────────────────────────────────

const BITS = 6;
const SHIFT = 8 - BITS;
const BINS = 1 << (3 * BITS);
/** Channel weights of the colour distance (green counts most, blue least — a cheap stand-in for perception). */
const WEIGHT_R = 3;
const WEIGHT_G = 4;
const WEIGHT_B = 2;

/** A clip's palette: up to {@link PALETTE_COLOURS} RGB colours and a cached nearest-colour lookup. */
export class Palette {
  readonly colours: Uint8Array;
  readonly size: number;
  /** Nearest index per 24-bit colour; {@link TRANSPARENT} = not looked up yet. */
  private readonly cache = new Uint8Array(1 << 24).fill(TRANSPARENT);

  constructor(colours: readonly number[]) {
    if (colours.length === 0 || colours.length > PALETTE_COLOURS) {
      throw new Error(`a palette holds 1–${PALETTE_COLOURS} colours, not ${colours.length}`);
    }
    this.size = colours.length;
    this.colours = new Uint8Array(256 * 3);
    colours.forEach((rgb, index) => {
      this.colours[index * 3] = (rgb >> 16) & 0xff;
      this.colours[index * 3 + 1] = (rgb >> 8) & 0xff;
      this.colours[index * 3 + 2] = rgb & 0xff;
      this.cache[rgb] = index;
    });
  }

  nearest(rgb: number): number {
    const cached = this.cache[rgb]!;
    if (cached !== TRANSPARENT) {
      return cached;
    }
    const r = (rgb >> 16) & 0xff;
    const g = (rgb >> 8) & 0xff;
    const b = rgb & 0xff;
    let best = 0;
    let bestDistance = Infinity;
    for (let index = 0; index < this.size; index += 1) {
      const dr = r - this.colours[index * 3]!;
      const dg = g - this.colours[index * 3 + 1]!;
      const db = b - this.colours[index * 3 + 2]!;
      const distance = WEIGHT_R * dr * dr + WEIGHT_G * dg * dg + WEIGHT_B * db * db;
      if (distance < bestDistance) {
        bestDistance = distance;
        best = index;
      }
    }
    this.cache[rgb] = best;
    return best;
  }

  /** The palette index of every pixel. */
  map(image: RgbaImage): Uint8Array {
    const { data } = image;
    const indices = new Uint8Array(image.width * image.height);
    let lastRgb = -1;
    let lastIndex = 0;
    for (let p = 0, o = 0; p < indices.length; p += 1, o += 4) {
      const rgb = (data[o]! << 16) | (data[o + 1]! << 8) | data[o + 2]!;
      if (rgb !== lastRgb) {
        lastRgb = rgb;
        lastIndex = this.nearest(rgb);
      }
      indices[p] = lastIndex;
    }
    return indices;
  }
}

interface Box {
  start: number;
  end: number;
  error: number;
  channel: number;
}

/** Collects the colours of a clip's frames, then builds its {@link Palette}. */
export class PaletteBuilder {
  private readonly count = new Float64Array(BINS);
  private readonly sums = new Float64Array(BINS * 3);
  /** The clip's exact colours while there are few enough of them (null once there are more). */
  private exact: Set<number> | null = new Set();

  add(image: RgbaImage): void {
    const { data } = image;
    let lastRgb = -1;
    for (let o = 0; o < data.length; o += 4) {
      const r = data[o]!;
      const g = data[o + 1]!;
      const b = data[o + 2]!;
      const bin = ((r >> SHIFT) << (2 * BITS)) | ((g >> SHIFT) << BITS) | (b >> SHIFT);
      this.count[bin]! += 1;
      this.sums[bin * 3]! += r;
      this.sums[bin * 3 + 1]! += g;
      this.sums[bin * 3 + 2]! += b;
      const rgb = (r << 16) | (g << 8) | b;
      if (this.exact && rgb !== lastRgb) {
        this.exact.add(rgb);
        if (this.exact.size > PALETTE_COLOURS) {
          this.exact = null;
        }
      }
      lastRgb = rgb;
    }
  }

  build(): Palette {
    if (this.exact && this.exact.size > 0) {
      return new Palette([...this.exact]);
    }
    // Every used bin is a point: its mean colour, weighted by its pixel count.
    const points: number[] = [];
    for (let bin = 0; bin < BINS; bin += 1) {
      if (this.count[bin]! > 0) {
        points.push(bin);
      }
    }
    if (points.length === 0) {
      throw new Error('no frame was added to the palette');
    }
    const n = points.length;
    const weight = new Float64Array(n);
    const channels = [new Float64Array(n), new Float64Array(n), new Float64Array(n)] as const;
    points.forEach((bin, index) => {
      const count = this.count[bin]!;
      weight[index] = count;
      for (let c = 0; c < 3; c += 1) {
        channels[c]![index] = this.sums[bin * 3 + c]! / count;
      }
    });
    const order = new Int32Array(n).map((_, index) => index);
    const weights = [WEIGHT_R, WEIGHT_G, WEIGHT_B];

    const measure = (start: number, end: number): Box => {
      let total = 0;
      const sum = [0, 0, 0];
      const square = [0, 0, 0];
      for (let i = start; i < end; i += 1) {
        const point = order[i]!;
        const w = weight[point]!;
        total += w;
        for (let c = 0; c < 3; c += 1) {
          const value = channels[c]![point]!;
          sum[c]! += w * value;
          square[c]! += w * value * value;
        }
      }
      let error = 0;
      let channel = 0;
      let largest = -1;
      for (let c = 0; c < 3; c += 1) {
        const channelError = weights[c]! * (square[c]! - (sum[c]! * sum[c]!) / total);
        error += channelError;
        if (channelError > largest) {
          largest = channelError;
          channel = c;
        }
      }
      return { start, end, error: end - start > 1 ? Math.max(error, 0) : 0, channel };
    };

    const boxes: Box[] = [measure(0, n)];
    while (boxes.length < PALETTE_COLOURS) {
      let pick = -1;
      for (let index = 0; index < boxes.length; index += 1) {
        if (boxes[index]!.error > 0 && (pick < 0 || boxes[index]!.error > boxes[pick]!.error)) {
          pick = index;
        }
      }
      if (pick < 0) {
        break;
      }
      const box = boxes[pick]!;
      const values = channels[box.channel]!;
      order.subarray(box.start, box.end).sort((a, b) => values[a]! - values[b]!);
      let half = 0;
      for (let i = box.start; i < box.end; i += 1) {
        half += weight[order[i]!]!;
      }
      half /= 2;
      let split = box.start + 1;
      for (let i = box.start, running = 0; i < box.end - 1; i += 1) {
        running += weight[order[i]!]!;
        if (running >= half) {
          split = i + 1;
          break;
        }
        split = i + 2;
      }
      split = Math.min(Math.max(split, box.start + 1), box.end - 1);
      boxes.splice(pick, 1, measure(box.start, split), measure(split, box.end));
    }

    const colours = boxes.map(({ start, end }) => {
      let total = 0;
      const sum = [0, 0, 0];
      for (let i = start; i < end; i += 1) {
        const point = order[i]!;
        total += weight[point]!;
        for (let c = 0; c < 3; c += 1) {
          sum[c]! += weight[point]! * channels[c]![point]!;
        }
      }
      const [r, g, b] = sum.map((value) => Math.min(255, Math.max(0, Math.round(value / total))));
      return (r! << 16) | (g! << 8) | b!;
    });
    return new Palette([...new Set(colours)]);
  }
}

// ── GIF ──────────────────────────────────────────────────────────────────────────────────────────────────────────

/** A growing byte buffer. */
class Bytes {
  private buffer = new Uint8Array(1 << 16);
  length = 0;

  private reserve(extra: number): void {
    if (this.length + extra > this.buffer.length) {
      const next = new Uint8Array(Math.max(this.buffer.length * 2, this.length + extra));
      next.set(this.buffer.subarray(0, this.length));
      this.buffer = next;
    }
  }

  byte(value: number): void {
    this.reserve(1);
    this.buffer[this.length++] = value & 0xff;
  }

  uint16(value: number): void {
    this.byte(value);
    this.byte(value >> 8);
  }

  bytes(values: ArrayLike<number>): void {
    this.reserve(values.length);
    this.buffer.set(values, this.length);
    this.length += values.length;
  }

  ascii(text: string): void {
    for (let i = 0; i < text.length; i += 1) {
      this.byte(text.charCodeAt(i));
    }
  }

  result(): Uint8Array {
    return this.buffer.slice(0, this.length);
  }
}

const MIN_CODE_SIZE = 8;
const CLEAR_CODE = 1 << MIN_CODE_SIZE;
const END_CODE = CLEAR_CODE + 1;
const MAX_CODES = 4096;
const MAX_CODE_SIZE = 12;

/** GIF LZW of palette indices (minimum code size 8), packed LSB first. */
export function lzwEncode(indices: Uint8Array): Uint8Array {
  const out = new Bytes();
  let bits = 0;
  let bitCount = 0;
  let codeSize = MIN_CODE_SIZE + 1;
  const emit = (code: number) => {
    bits |= code << bitCount;
    bitCount += codeSize;
    while (bitCount >= 8) {
      out.byte(bits & 0xff);
      bits >>>= 8;
      bitCount -= 8;
    }
  };
  // (prefix code << 8 | next index) → code; -1 = not in the table.
  const table = new Int16Array(MAX_CODES << 8).fill(-1);
  let nextCode = END_CODE + 1;
  emit(CLEAR_CODE);
  if (indices.length === 0) {
    emit(END_CODE);
  } else {
    let prefix = indices[0]!;
    for (let i = 1; i < indices.length; i += 1) {
      const k = indices[i]!;
      const key = (prefix << 8) | k;
      const code = table[key]!;
      if (code >= 0) {
        prefix = code;
        continue;
      }
      emit(prefix);
      if (nextCode === MAX_CODES) {
        emit(CLEAR_CODE);
        table.fill(-1);
        nextCode = END_CODE + 1;
        codeSize = MIN_CODE_SIZE + 1;
      } else {
        if (nextCode >= 1 << codeSize) {
          codeSize += 1;
        }
        table[key] = nextCode;
        nextCode += 1;
      }
      prefix = k;
    }
    emit(prefix);
    // A decoder adds a table entry after this last code too and widens its code size the way the loop above does before
    // an entry (never past 12 bits), so END is written at the width the decoder then reads.
    if (nextCode >= 1 << codeSize && codeSize < MAX_CODE_SIZE) {
      codeSize += 1;
    }
    emit(END_CODE);
  }
  if (bitCount > 0) {
    out.byte(bits & 0xff);
  }
  return out.result();
}

interface PendingFrame {
  left: number;
  top: number;
  width: number;
  height: number;
  pixels: Uint8Array;
  delayCs: number;
  transparent: boolean;
}

function writeFrame(out: Bytes, frame: PendingFrame): void {
  // Graphic control extension: disposal 1 (do not dispose), transparency for every frame after the first.
  out.bytes([0x21, 0xf9, 0x04, (1 << 2) | (frame.transparent ? 1 : 0)]);
  out.uint16(Math.min(Math.max(Math.round(frame.delayCs), 2), MAX_GIF_DELAY_CS));
  out.bytes([TRANSPARENT, 0x00]);
  // Image descriptor: no local colour table, not interlaced.
  out.byte(0x2c);
  out.uint16(frame.left);
  out.uint16(frame.top);
  out.uint16(frame.width);
  out.uint16(frame.height);
  out.byte(0x00);
  out.byte(MIN_CODE_SIZE);
  const data = lzwEncode(frame.pixels);
  for (let offset = 0; offset < data.length; offset += 255) {
    const block = data.subarray(offset, Math.min(offset + 255, data.length));
    out.byte(block.length);
    out.bytes(block);
  }
  out.byte(0x00);
}

/** Encodes the frames (all of the first frame's size) as one looping GIF89a. */
export function encodeGif(frames: readonly GifFrame[], options: GifOptions = {}): Uint8Array {
  if (frames.length === 0) {
    throw new Error('a GIF needs at least one frame');
  }
  const builder = new PaletteBuilder();
  let width = 0;
  let height = 0;
  frames.forEach((frame, index) => {
    const image = frame.load();
    if (index === 0) {
      ({ width, height } = image);
    } else if (image.width !== width || image.height !== height) {
      throw new Error(`frame ${index} is ${image.width}×${image.height}, the clip is ${width}×${height}`);
    }
    builder.add(image);
  });
  const palette = builder.build();

  const out = new Bytes();
  out.ascii('GIF89a');
  out.uint16(width);
  out.uint16(height);
  // Global colour table of 256 entries (size field 7), colour resolution 8 bits, background index 0, no aspect ratio.
  out.bytes([0xf7, 0x00, 0x00]);
  out.bytes(palette.colours);
  out.bytes([0x21, 0xff, 0x0b]);
  out.ascii('NETSCAPE2.0');
  out.bytes([0x03, 0x01]);
  out.uint16(options.loop ?? 0);
  out.byte(0x00);

  let screen: Uint8Array | null = null;
  let pending: PendingFrame | null = null;
  for (const frame of frames) {
    const indices = palette.map(frame.load());
    if (screen === null) {
      pending = { left: 0, top: 0, width, height, pixels: indices, delayCs: frame.delayCs, transparent: false };
      screen = indices;
      continue;
    }
    let minX = width;
    let minY = height;
    let maxX = -1;
    let maxY = -1;
    for (let y = 0, p = 0; y < height; y += 1) {
      for (let x = 0; x < width; x += 1, p += 1) {
        if (indices[p] !== screen[p]) {
          if (x < minX) minX = x;
          if (x > maxX) maxX = x;
          if (y < minY) minY = y;
          maxY = y;
        }
      }
    }
    if (maxX < 0) {
      pending!.delayCs += frame.delayCs;
      continue;
    }
    writeFrame(out, pending!);
    const cropWidth = maxX - minX + 1;
    const cropHeight = maxY - minY + 1;
    const pixels = new Uint8Array(cropWidth * cropHeight);
    for (let y = 0; y < cropHeight; y += 1) {
      const row = (minY + y) * width + minX;
      for (let x = 0; x < cropWidth; x += 1) {
        const index = indices[row + x]!;
        pixels[y * cropWidth + x] = index === screen[row + x] ? TRANSPARENT : index;
      }
    }
    pending = { left: minX, top: minY, width: cropWidth, height: cropHeight, pixels, delayCs: frame.delayCs, transparent: true };
    screen = indices;
  }
  writeFrame(out, pending!);
  out.byte(0x3b);
  return out.result();
}

// ── Timing ───────────────────────────────────────────────────────────────────────────────────────────────────────

/**
 * Turns timestamped screen updates into GIF frames: updates closer than `minInterval` seconds to the frame on show
 * replace its content (so the newest state is never lost, and the clip never exceeds 1 / minInterval frames per
 * second); a quiet screen sends no updates, so idle time becomes the previous frame's delay. {@link finish} closes
 * the clip at `end` and holds the last frame `holdLast` seconds longer.
 */
export class FrameCollector<T> {
  private readonly frames: { at: number; image: T }[] = [];
  private readonly minInterval: number;

  constructor(minInterval = 0.1) {
    this.minInterval = minInterval;
  }

  get count(): number {
    return this.frames.length;
  }

  get first(): number | null {
    return this.frames[0]?.at ?? null;
  }

  add(at: number, image: T): void {
    const last = this.frames.at(-1);
    if (last && at - last.at < this.minInterval) {
      last.image = image;
      return;
    }
    this.frames.push({ at, image });
  }

  finish(end: number, holdLast = 2): { image: T; delayCs: number }[] {
    const origin = this.frames[0]?.at ?? end;
    const centis = (at: number) => Math.round((at - origin) * 100);
    return this.frames.map((frame, index) => {
      const next = this.frames[index + 1];
      const until = next ? centis(next.at) : Math.max(centis(end), centis(frame.at)) + Math.round(holdLast * 100);
      return { image: frame.image, delayCs: Math.max(until - centis(frame.at), 1) };
    });
  }
}
