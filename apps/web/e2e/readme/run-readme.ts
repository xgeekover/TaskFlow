/**
 * `npm run readme:gifs` — records the README GIFs (e2e/readme/*.capture.ts → docs/images/readme/*.gif, README-01). Not
 * part of `npm run e2e` and not a gate; the same launcher shape as `npm run e2e:render` (e2e/render/run-render.ts).
 *
 * - The stack is the one of `npm run e2e:preview` (e2e/support/run-preview.ts): `npm run build` → the E2E API, which
 *   recreates `taskflow_e2e` (D-058) and gets a temporary attachment store (D-076) → `vite preview` on 4175 → Playwright
 *   with `E2E_BASE_URL`/`E2E_STACK=e2e`, so globalSetup/globalTeardown make the same isolation checks — here with the
 *   README config (e2e/readme/playwright.readme.config.ts) instead of the suite's.
 * - Afterwards the demo data is removed: once nothing listens on 8091 any more, `taskflow_e2e` is recreated empty by
 *   the launcher's own guarded reset (only that name — the TypeScript and in-container checks of start-api.ts). With
 *   8091 still in use nothing is reset (D-058: never under a running server) and the exit code says so.
 * - Arguments after `--` go to `playwright test` (`npm run readme:gifs -- -g wiki` records one GIF again). The exit
 *   code is Playwright's.
 *
 * Runs with Node's built-in TypeScript type stripping, like the other launchers; start-api.ts is loaded at run time
 * (its `main` runs only when it is the entry point).
 */
import { type ChildProcess, spawn } from 'node:child_process';
import { createConnection } from 'node:net';
import { dirname, resolve } from 'node:path';
import { fileURLToPath } from 'node:url';

type StartApi = typeof import('../support/start-api');

const WEB_DIR = resolve(dirname(fileURLToPath(import.meta.url)), '../..');
const README_CONFIG = 'e2e/readme/playwright.readme.config.ts';

function log(message: string): void {
  process.stderr.write(`[readme-gifs] ${message}\n`);
}

/** Resolves when nothing accepts connections on the port (IPv4 and IPv6 loopback). */
async function portIsFree(port: number): Promise<boolean> {
  const answers = (host: string) =>
    new Promise<boolean>((resolveConnect) => {
      const socket = createConnection({ port, host });
      socket.once('connect', () => {
        socket.destroy();
        resolveConnect(true);
      });
      socket.once('error', () => resolveConnect(false));
    });
  const [ipv4, ipv6] = await Promise.all([answers('127.0.0.1'), answers('::1')]);
  return !ipv4 && !ipv6;
}

function exitOf(child: ChildProcess): Promise<number> {
  return new Promise((resolveExit) => {
    child.once('exit', (code, signal) => resolveExit(code ?? (signal ? 1 : 0)));
  });
}

async function main(): Promise<number> {
  const preview = spawn(
    process.execPath,
    ['e2e/support/run-preview.ts', `--config=${README_CONFIG}`, ...process.argv.slice(2)],
    { cwd: WEB_DIR, stdio: 'inherit' },
  );
  const code = await exitOf(preview);
  const { E2E_API_PORT, E2E_DATABASE, resetE2eDatabase } = (await import(
    new URL('../support/start-api.ts', import.meta.url).href
  )) as StartApi;
  if (!(await portIsFree(E2E_API_PORT))) {
    log(`port ${E2E_API_PORT} is still in use: ${E2E_DATABASE} is left as it is (never reset under a running server).`);
    return code === 0 ? 1 : code;
  }
  try {
    const charset = resetE2eDatabase();
    log(`the demo data is removed: database ${E2E_DATABASE} recreated empty (${charset}).`);
  } catch (error) {
    log(`could not recreate ${E2E_DATABASE}: ${error instanceof Error ? error.message : String(error)}`);
    return code === 0 ? 1 : code;
  }
  return code;
}

void main().then((code) => process.exit(code));
