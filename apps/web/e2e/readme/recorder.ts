/**
 * Records a README GIF of what a capture spec does on the page (README-01): Chromium's screencast (CDP
 * `Page.startScreencast`, PNG frames, every frame acknowledged) while the scene runs, then e2e/readme/gif.ts encodes the
 * frames into docs/images/readme/<name>.gif. Chromium sends a frame only when the screen changes, so idle time becomes
 * the previous frame's delay; at most {@link FPS} frames per second are kept (the newest state of a burst wins) and the
 * last frame is held {@link HOLD_LAST_S} s.
 */
import { mkdirSync, writeFileSync } from 'node:fs';
import { dirname, join, relative, resolve } from 'node:path';
import { fileURLToPath } from 'node:url';

import type { Page, TestInfo } from '@playwright/test';

import { decodePng, encodeGif, FrameCollector, pngSize } from './gif';

const FPS = 10;
const HOLD_LAST_S = 2;
/** Time for the last change of a scene to reach a frame before the screencast stops. */
const SETTLE_MS = 600;

const REPOSITORY = resolve(dirname(fileURLToPath(import.meta.url)), '../../../..');
/** Where the README's GIFs live (README.md links them by this path). */
export const GIF_DIRECTORY = join(REPOSITORY, 'docs', 'images', 'readme');

export interface GifRecord {
  file: string;
  /** Frames kept from the screencast (the GIF may have fewer: a frame that changes nothing is merged). */
  frames: number;
  seconds: number;
  bytes: number;
}

interface ScreencastFrame {
  data: string;
  sessionId: number;
  metadata: { timestamp?: number };
}

/** Records `scene` on `page` as docs/images/readme/`name`.gif and attaches its numbers to the test. */
export async function recordGif(
  page: Page,
  testInfo: TestInfo,
  name: string,
  scene: () => Promise<void>,
): Promise<GifRecord> {
  const viewport = page.viewportSize();
  if (!viewport) {
    throw new Error('the capture needs a fixed viewport');
  }
  const cdp = await page.context().newCDPSession(page);
  const collector = new FrameCollector<Buffer>(1 / FPS);
  // The screencast's timestamps are the compositor's (seconds); the offset to the wall clock closes the clip.
  let clockOffset = 0;
  let dropped = 0;
  cdp.on('Page.screencastFrame', (event: ScreencastFrame) => {
    void cdp.send('Page.screencastFrameAck', { sessionId: event.sessionId }).catch(() => undefined);
    const png = Buffer.from(event.data, 'base64');
    const size = pngSize(png);
    if (!size || size.width !== viewport.width || size.height !== viewport.height) {
      dropped += 1;
      return;
    }
    const wall = Date.now() / 1000;
    const at = event.metadata.timestamp ?? wall;
    if (collector.count === 0) {
      clockOffset = at - wall;
    }
    collector.add(at, png);
  });
  await cdp.send('Page.startScreencast', {
    format: 'png',
    everyNthFrame: 1,
    maxWidth: viewport.width,
    maxHeight: viewport.height,
  });
  const deadline = Date.now() + 5_000;
  while (collector.count === 0 && Date.now() < deadline) {
    await page.waitForTimeout(50);
  }
  if (collector.count === 0) {
    throw new Error('the screencast sent no frame within 5 s');
  }
  try {
    await scene();
    await page.waitForTimeout(SETTLE_MS);
  } finally {
    await cdp.send('Page.stopScreencast').catch(() => undefined);
  }
  const end = Date.now() / 1000 + clockOffset;
  await cdp.detach().catch(() => undefined);

  const frames = collector.finish(end, HOLD_LAST_S);
  const gif = encodeGif(frames.map(({ image, delayCs }) => ({ delayCs, load: () => decodePng(image) })));
  mkdirSync(GIF_DIRECTORY, { recursive: true });
  const file = join(GIF_DIRECTORY, `${name}.gif`);
  writeFileSync(file, gif);
  const record: GifRecord = {
    file: relative(REPOSITORY, file),
    frames: frames.length,
    seconds: frames.reduce((sum, frame) => sum + frame.delayCs, 0) / 100,
    bytes: gif.length,
  };
  const line =
    `${record.file}: ${record.frames} captured frames, ${record.seconds.toFixed(1)} s, ${(record.bytes / 1024).toFixed(0)} KiB` +
    (dropped > 0 ? ` (${dropped} screencast frames of another size dropped)` : '');
  console.log(`[readme-gif] ${line}`);
  testInfo.annotations.push({ type: 'gif', description: line });
  return record;
}
