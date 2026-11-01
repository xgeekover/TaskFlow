/**
 * `npm run e2e:preview` — the E2E suite against the **production build** (testing-strategy §3.4 "preview" mode, §13.6):
 * `npm run build` → `vite preview` on a port of its own (4175 — not the E2E dev server's 5174, not the developer's
 * 5173 or `vite preview`'s default 4173) forwarding `/api` to the E2E API on 8091 (`TASKFLOW_API_PROXY_TARGET`;
 * `vite preview` inherits `server.proxy` — vite.config.ts) → `playwright test` with `E2E_BASE_URL` set to it.
 *
 * - The E2E API is started here (e2e/support/start-api.ts — it recreates `taskflow_e2e`, D-058) with `E2E_BASE_URL`
 *   too, so the password reset links it mails point at the preview origin (E2E-01). Both ports must be free: a server
 *   already listening there may have been started with other settings, and the database must not be recreated under it.
 *   The launcher sets up everything else the same way as for `npm run e2e`: a new, temporary attachment store removed
 *   when it stops (D-076 — stopping it below with SIGTERM lets it do that), the due-date reminder job off (D-074).
 * - `E2E_STACK=e2e` tells globalSetup/globalTeardown that the external base URL is this E2E stack: they run the same
 *   isolation checks as the default run — before the tests, a session made on the E2E API is the one the preview
 *   origin's `/api` sees and its account is a row of `taskflow_e2e`; after them, none of the run's accounts is in the
 *   development database `taskflow`. (A plain `E2E_BASE_URL` run against some other stack skips both.)
 * - Arguments after `--` go to `playwright test` (`npm run e2e:preview -- --project=ko`). The exit code is Playwright's.
 *
 * Like start-api.ts it runs with Node's built-in TypeScript type stripping, so it imports `node:` built-ins only;
 * e2e-isolation.spec.ts keeps its ports in step with start-api.ts.
 */
import { type ChildProcess, spawn } from 'node:child_process';
import { existsSync, realpathSync } from 'node:fs';
import { createConnection } from 'node:net';
import { dirname, join, resolve } from 'node:path';
import { fileURLToPath } from 'node:url';

/** The E2E API (start-api.ts `E2E_API_PORT`, D-058). */
export const PREVIEW_API_PORT = 8091;
/** `vite preview` of the build under test — a port no other TaskFlow server uses. */
export const PREVIEW_WEB_PORT = 4175;
export const PREVIEW_WEB_ORIGIN = `http://localhost:${PREVIEW_WEB_PORT}`;
/** The value of `E2E_STACK` that makes globalSetup/globalTeardown check an external base URL like the E2E stack. */
export const E2E_STACK_E2E = 'e2e';

const API_URL = `http://localhost:${PREVIEW_API_PORT}`;
const WEB_DIR = resolve(dirname(fileURLToPath(import.meta.url)), '../..');
const API_READY_MS = 300_000;
const WEB_READY_MS = 60_000;

function log(message: string): void {
  process.stderr.write(`[e2e-preview] ${message}\n`);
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

function run(command: string, args: readonly string[], env: NodeJS.ProcessEnv = process.env): ChildProcess {
  return spawn(command, args, { cwd: WEB_DIR, env, stdio: ['ignore', 'inherit', 'inherit'] });
}

function exitOf(child: ChildProcess): Promise<number> {
  return new Promise((resolveExit) => {
    if (child.exitCode !== null) {
      resolveExit(child.exitCode);
      return;
    }
    child.once('exit', (code, signal) => resolveExit(code ?? (signal ? 1 : 0)));
  });
}

/** Waits until `url` answers 2xx; fails when `child` exits first or the time is up. */
async function waitFor(url: string, child: ChildProcess, timeoutMs: number, what: string): Promise<void> {
  const deadline = Date.now() + timeoutMs;
  while (Date.now() < deadline) {
    if (child.exitCode !== null) {
      throw new Error(`${what} exited (${child.exitCode}) before ${url} answered`);
    }
    try {
      if ((await fetch(url)).ok) {
        return;
      }
    } catch {
      // not listening yet
    }
    await new Promise((resolveDelay) => setTimeout(resolveDelay, 500));
  }
  throw new Error(`${what}: ${url} did not answer within ${timeoutMs / 1000} s`);
}

async function stop(child: ChildProcess | undefined, what: string): Promise<void> {
  if (!child || child.exitCode !== null) {
    return;
  }
  child.kill('SIGTERM');
  const stopped = await Promise.race([
    exitOf(child).then(() => true),
    new Promise<boolean>((resolveDelay) => setTimeout(() => resolveDelay(false), 30_000)),
  ]);
  if (!stopped) {
    log(`${what} did not stop on SIGTERM within 30 s — killing it`);
    child.kill('SIGKILL');
  }
}

async function main(): Promise<number> {
  for (const port of [PREVIEW_API_PORT, PREVIEW_WEB_PORT]) {
    if (!(await portIsFree(port))) {
      log(`port ${port} is already in use — stop that server first (it may be one with other settings; D-058).`);
      return 1;
    }
  }
  const vite = join(WEB_DIR, 'node_modules', 'vite', 'bin', 'vite.js');
  const playwright = join(WEB_DIR, 'node_modules', '@playwright', 'test', 'cli.js');
  for (const file of [vite, playwright]) {
    if (!existsSync(file)) {
      log(`${file} is missing — run \`npm ci\` first.`);
      return 1;
    }
  }

  log('building the web app: npm run build');
  const build = await exitOf(run('npm', ['run', 'build']));
  if (build !== 0) {
    log(`npm run build failed (exit ${build}).`);
    return build;
  }

  let api: ChildProcess | undefined;
  let web: ChildProcess | undefined;
  const stopAll = async () => {
    await stop(web, 'vite preview');
    await stop(api, 'the E2E API');
  };
  const onSignal = (signal: NodeJS.Signals) => {
    log(`${signal}: stopping the servers`);
    void stopAll().then(() => process.exit(130));
  };
  process.once('SIGINT', onSignal);
  process.once('SIGTERM', onSignal);

  try {
    // The E2E API (recreates taskflow_e2e); reset links point at the preview origin.
    api = run(process.execPath, ['e2e/support/start-api.ts'], { ...process.env, E2E_BASE_URL: PREVIEW_WEB_ORIGIN });
    await waitFor(`${API_URL}/actuator/health`, api, API_READY_MS, 'the E2E API');
    log(`E2E API ready on ${API_URL}`);

    web = run(process.execPath, [vite, 'preview', '--port', String(PREVIEW_WEB_PORT), '--strictPort'], {
      ...process.env,
      TASKFLOW_API_PROXY_TARGET: API_URL,
    });
    await waitFor(PREVIEW_WEB_ORIGIN, web, WEB_READY_MS, 'vite preview');
    log(`vite preview of the build on ${PREVIEW_WEB_ORIGIN} → /api → ${API_URL}`);

    const tests = run(process.execPath, [playwright, 'test', ...process.argv.slice(2)], {
      ...process.env,
      E2E_BASE_URL: PREVIEW_WEB_ORIGIN,
      E2E_STACK: E2E_STACK_E2E,
    });
    return await exitOf(tests);
  } catch (error) {
    log(error instanceof Error ? error.message : String(error));
    return 1;
  } finally {
    await stopAll();
  }
}

/** True when Node runs this file, false when a spec imports its constants. */
function isEntryPoint(): boolean {
  const entry = process.argv[1];
  if (!entry) {
    return false;
  }
  try {
    return realpathSync(entry) === realpathSync(fileURLToPath(import.meta.url));
  } catch {
    return false;
  }
}

if (isEntryPoint()) {
  void main().then((code) => process.exit(code));
}
