/**
 * Starts the Spring Boot API for the E2E suite (testing-strategy §3.4): `playwright.config.ts` runs it as a `webServer`
 * when nothing answers on the E2E API port yet, and `npm run e2e:api` runs it in the foreground for repeated local runs.
 *
 * - **Isolated from development (D-058)**: the E2E API listens on its own port **8091** (the development API keeps 8090,
 *   D-003) and uses its own database **`taskflow_e2e`** (P-10), recreated empty right before every start — so every
 *   launch is also a fresh-install check of all Flyway migrations, and E2E accounts never land in the development
 *   database `taskflow`. A run that reuses a server already listening on 8091 does not come here, so it keeps that
 *   server's database (DI-9: the run id prefix tells the runs' data apart).
 * - ⚠ The only database this file ever drops is the constant `E2E_DATABASE`, checked for an exact match right before
 *   the statement is built and again inside the container; nothing outside the `mariadb` service of the compose project
 *   `taskflow` (or, with `E2E_SERVICES=sandbox`, `sbx-taskflow`) is touched — the Docker daemon may be shared with other
 *   work, and every `docker compose` here goes through the two-project guard of e2e-services.ts.
 * - **Where MariaDB and Mailpit come from (D-137)**: by default the local compose project `taskflow`, exactly as before.
 *   With `E2E_SERVICES=sandbox` the compose project `sbx-taskflow` on the docker CLI's current context
 *   (`npm run sandbox:e2e -- up`), reached at `E2E_SANDBOX_HOST`; then the API's `TASKFLOW_DB_HOST`/`_PORT` and
 *   `TASKFLOW_MAIL_HOST`/`_PORT` are forced to it and its MariaDB container must carry the label `sandbox=claude`. The
 *   settings are checked before anything else runs (e2e-services.ts), and after the reset the server must report the
 *   settings of taskflow.cnf (D-035, D-007) in either mode.
 * - The server runs from a **copy of the boot jar on a plain JDK 21**, not `./gradlew bootRun`: Gradle is busy only for
 *   the short `bootJar` step, so other `./gradlew` builds of the same project are not blocked for the whole E2E run,
 *   and a later `./gradlew build`/`clean` cannot pull the jar out from under the running server.
 * - Rate limits stay **on** with raised limits (D-047 defaults are for real users; one E2E machine registers dozens of
 *   users from one IP). Values already set in the environment win.
 * - **Attachments go to a store of this launch (D-076)**: a new, empty directory `<os tmp>/taskflow-e2e/attachments-*`
 *   is the API's `TASKFLOW_STORAGE_DIR` — never the development path (`./data/attachments`) or anything in the
 *   repository — and it is removed when the launcher stops (after the JVM has exited). A store left behind by a launcher
 *   that was killed is removed at the next start, once port 8091 is known to be free. Its path is in
 *   `<os tmp>/taskflow-e2e/attachment-store.json` while the launcher runs, so globalTeardown can say what the run stored.
 * - **The due-date reminder job is off (D-074)**: on, it would add `TASK_DUE_SOON`/`TASK_OVERDUE` notifications in the
 *   middle of a run (a minute after start) to any assigned task due within three days, and the header badge would count
 *   them. Its own rules are proven by integration tests that call the service directly (testing-strategy E-14).
 * - The database and Mailpit are not started here: `docker compose up -d --wait` (repository root) comes first — or
 *   `npm run sandbox:e2e -- up` for the sandbox.
 *
 * Environment:
 *   E2E_SERVICES   unset/`local` (default) or `sandbox`; with `sandbox` also E2E_SANDBOX_HOST and optionally
 *                  E2E_SANDBOX_DB_PORT / E2E_SANDBOX_SMTP_PORT / E2E_SANDBOX_MAILPIT_PORT (e2e-services.ts)
 *   JAVA21_HOME    JDK 21 to run the jar (otherwise: JAVA_HOME or `java` on PATH if it is 21, macOS java_home, then the
 *                  JDK the Gradle toolchain provisioned under ~/.gradle/jdks — never a personal path written down here)
 *   E2E_API_JAR    an already built boot jar (CI builds it in its own step); otherwise `./gradlew bootJar` runs first
 *   E2E_API_LOG    log file of the server (default: <os tmp>/taskflow-e2e/api.log)
 *   E2E_BASE_URL   the web origin under test; password reset links point there (default http://localhost:5174)
 *
 * Runs with Node's built-in TypeScript type stripping (Node >= 22.18), so it only imports `node:` built-ins and
 * e2e-services.ts (which does the same). The suite imports the constants and database helpers below; `main()` runs only
 * when this file is the entry point.
 */
import { spawn, spawnSync } from 'node:child_process';
import {
  copyFileSync,
  existsSync,
  mkdirSync,
  mkdtempSync,
  openSync,
  readdirSync,
  readFileSync,
  realpathSync,
  renameSync,
  rmSync,
  statSync,
  writeFileSync,
} from 'node:fs';
import { createConnection } from 'node:net';
import { homedir, tmpdir } from 'node:os';
import { basename, dirname, join, resolve } from 'node:path';
import { fileURLToPath } from 'node:url';

import {
  describeE2eServices,
  type E2eServices,
  hasLabel,
  MARIADB_SERVICE,
  parseServerSettings,
  REPOSITORY_ROOT,
  requireComposeTarget,
  requireServerSettings,
  resolveE2eServices,
  SANDBOX_LABEL,
} from './e2e-services.ts';

// ── The E2E stack (D-058) ─────────────────────────────────────────────────────────────────────────────────────────

/** The E2E API port. The development API keeps 8090 (D-003); an E2E run never talks to it. */
export const E2E_API_PORT = 8091;
/** The E2E web (Vite dev server) port. The development server keeps 5173. */
export const E2E_WEB_PORT = 5174;
export const E2E_API_URL = `http://localhost:${E2E_API_PORT}`;
export const E2E_WEB_ORIGIN = `http://localhost:${E2E_WEB_PORT}`;
/** Ports the browser must never call directly: it only uses the relative `/api/v1` of its own origin (D-012). */
export const API_PORTS: readonly number[] = [8090, E2E_API_PORT];

/** The E2E database (testing-strategy P-10). ⚠ The only database the E2E tooling ever drops. */
export const E2E_DATABASE = 'taskflow_e2e';
const E2E_DATABASE_PATTERN = /^taskflow_e2e$/;
/** The development database (D-036) — read only, to prove that a run left nothing in it. */
export const DEVELOPMENT_DATABASE = 'taskflow';

/**
 * The system administrators of the E2E API (D-147 — `TASKFLOW_SYSTEM_ADMIN_EMAILS`): one fixed address per language
 * project, so the ko and en runs of E2E-17 never share the account. On the reserved `.test` domain like every E2E
 * account (no mail can be delivered). deploy/docker/fullstack/compose.e2e.yml sets the same list — change both together.
 */
export const E2E_SYSTEM_ADMINS = {
  ko: 'e2e-sysadmin-ko@taskflow.test',
  en: 'e2e-sysadmin-en@taskflow.test',
} as const;

const COMPOSE_SERVICE = MARIADB_SERVICE;

let resolvedServices: E2eServices | undefined;

/**
 * The MariaDB and Mailpit this process uses (local compose project `taskflow`, or the sandbox — e2e-services.ts),
 * resolved from the environment once. Throws for a wrong setting, naming the variable.
 */
export function e2eServices(): E2eServices {
  resolvedServices ??= resolveE2eServices(process.env);
  return resolvedServices;
}

/** `local taskflow/mariadb` or `sandbox sbx-taskflow/mariadb`, for log lines. */
export function e2eServicesLabel(): string {
  return describeE2eServices(e2eServices());
}

const JAVA_MAJOR = 21;
const API_DIR = join(REPOSITORY_ROOT, 'apps', 'api');
/** The launcher's own directory: the jar copy, the log, and the attachment store of the running launch. */
export const E2E_WORK_DIR = join(tmpdir(), 'taskflow-e2e');
const WORK_DIR = E2E_WORK_DIR;
const LOG_TAIL_LINES = 60;

/**
 * D-047 keys and the four D-093 per-user write keys (P8-T02 — comment create, attachment upload, task create, project
 * create) (`taskflow.rate-limit.<key>.limit`, Spring relaxed binding of environment variables). High enough for any
 * number of E2E runs within one window, still finite: the limiter itself stays in the request path.
 */
const E2E_RATE_LIMITS: Readonly<Record<string, string>> = {
  TASKFLOW_RATELIMIT_LOGINIP_LIMIT: '100000',
  TASKFLOW_RATELIMIT_LOGINACCOUNT_LIMIT: '100000',
  TASKFLOW_RATELIMIT_REGISTERIP_LIMIT: '100000',
  TASKFLOW_RATELIMIT_RESETIP_LIMIT: '100000',
  TASKFLOW_RATELIMIT_RESETACCOUNT_LIMIT: '100000',
  TASKFLOW_RATELIMIT_PASSWORDCHANGEACCOUNT_LIMIT: '100000',
  TASKFLOW_RATELIMIT_MEMBERADDACTOR_LIMIT: '100000',
  TASKFLOW_RATELIMIT_COMMENTCREATEUSER_LIMIT: '100000',
  TASKFLOW_RATELIMIT_ATTACHMENTUPLOADUSER_LIMIT: '100000',
  TASKFLOW_RATELIMIT_TASKCREATEUSER_LIMIT: '100000',
  TASKFLOW_RATELIMIT_PROJECTCREATEUSER_LIMIT: '100000',
};

function log(message: string): void {
  process.stderr.write(`[e2e-api] ${message}\n`);
}

function fail(message: string): never {
  log(message);
  process.exit(1);
}

// ── The E2E database (P-10, D-058) ────────────────────────────────────────────────────────────────────────────────

/**
 * The database name, but only if it is exactly `taskflow_e2e` — the guard in front of `DROP DATABASE`. Anything else
 * (the development database, another project's, a name with spaces, quotes or SQL in it) is refused.
 */
export function requireE2eDatabaseName(name: string): string {
  if (!E2E_DATABASE_PATTERN.test(name)) {
    throw new Error(`refusing to touch database ${JSON.stringify(name)}: only ${E2E_DATABASE} may be recreated`);
  }
  return name;
}

/**
 * Recreates the database, run with `sh -c` inside the compose `mariadb` container — `$1` is the database name, checked
 * again here independently of the TypeScript guard. Credentials are the container's own environment (the official
 * image's `MARIADB_ROOT_PASSWORD`, `MARIADB_USER`); the password goes through `MYSQL_PWD`, so it is on no command line
 * and is never printed. Same character set and collation as the development database (D-035).
 */
const RESET_SCRIPT = [
  'set -eu',
  'db="$1"',
  '[ "$db" = "taskflow_e2e" ] || { echo "refusing to drop database: $db" >&2; exit 64; }',
  'case "${MARIADB_USER:-}" in',
  "  ''|*[!A-Za-z0-9_]*) echo 'MARIADB_USER is empty or not a plain name' >&2; exit 65 ;;",
  'esac',
  '[ -n "${MARIADB_ROOT_PASSWORD:-}" ] || { echo "MARIADB_ROOT_PASSWORD is not set in the container" >&2; exit 66; }',
  'MYSQL_PWD="$MARIADB_ROOT_PASSWORD" mariadb --user=root --batch --skip-column-names <<SQL',
  'DROP DATABASE IF EXISTS $db;',
  'CREATE DATABASE $db CHARACTER SET utf8mb4 COLLATE utf8mb4_uca1400_ai_ci;',
  "GRANT ALL PRIVILEGES ON $db.* TO '$MARIADB_USER'@'%';",
  "SELECT CONCAT_WS(' / ', DEFAULT_CHARACTER_SET_NAME, DEFAULT_COLLATION_NAME) FROM information_schema.SCHEMATA",
  "  WHERE SCHEMA_NAME = '$db';",
  'SQL',
].join('\n');

/** A read-only query as the application account (`MARIADB_USER`) — `$1` is the database, `$2` the SQL. */
const QUERY_SCRIPT = [
  'set -eu',
  'MYSQL_PWD="$MARIADB_PASSWORD" mariadb --user="$MARIADB_USER" --batch --skip-column-names --database="$1" -e "$2"',
].join('\n');

function compose(args: readonly string[]): { status: number | null; stdout: string; stderr: string; error?: Error } {
  const services = e2eServices();
  // The project name and file are explicit and one of the two constant pairs (`taskflow` + docker-compose.yml, or
  // `sbx-taskflow` + the sandbox file): COMPOSE_PROJECT_NAME or another directory must not redirect the command.
  const { project, file } = requireComposeTarget(services.composeProject, services.composeFile);
  const result = spawnSync('docker', ['compose', '--project-name', project, '--file', file, ...args], {
    cwd: REPOSITORY_ROOT,
    encoding: 'utf8',
    stdio: ['ignore', 'pipe', 'pipe'],
    // The sandbox file interpolates the checked host and ports; local mode inherits the environment as before.
    ...(services.mode === 'sandbox' ? { env: { ...process.env, ...services.composeEnv } } : {}),
  });
  return { status: result.status, stdout: result.stdout ?? '', stderr: result.stderr ?? '', error: result.error };
}

function lastLines(text: string, count = 5): string {
  return text.trimEnd().split('\n').slice(-count).join('\n');
}

/**
 * Throws unless the compose project (`taskflow`, or `sbx-taskflow` in sandbox mode) has a running, healthy `mariadb`
 * service — in sandbox mode also labelled `sandbox=claude`.
 */
export function requireHealthyMariadb(): void {
  const services = e2eServices();
  const project = services.composeProject;
  const result = compose(['ps', '--format', 'json', COMPOSE_SERVICE]);
  if (result.error) {
    throw new Error(`could not run \`docker compose\` (${result.error.message}). Docker is needed for the database.`);
  }
  if (result.status !== 0) {
    throw new Error(`\`docker compose ps\` failed (exit ${result.status}): ${lastLines(result.stderr)}`);
  }
  const containers = result.stdout
    .split('\n')
    .filter((line) => line.trim() !== '')
    .map(
      (line) =>
        JSON.parse(line) as { Project?: string; Service?: string; State?: string; Health?: string; Labels?: string },
    );
  const mariadb = containers.find((c) => c.Project === project && c.Service === COMPOSE_SERVICE);
  if (!mariadb || mariadb.State !== 'running' || mariadb.Health !== 'healthy') {
    const state = mariadb ? `${mariadb.State ?? '?'}, ${mariadb.Health || 'no health status'}` : 'not running';
    throw new Error(
      `the ${COMPOSE_SERVICE} service of the compose project "${project}" is not healthy (${state}). ` +
        `Start it with ${services.startHint}.`,
    );
  }
  if (services.mode === 'sandbox' && !hasLabel(mariadb.Labels, SANDBOX_LABEL)) {
    throw new Error(
      `the ${COMPOSE_SERVICE} container of the compose project "${project}" does not carry the label ${SANDBOX_LABEL}: ` +
        `it was not started by ${services.startHint} — refusing to use it.`,
    );
  }
}

/** Drops and recreates the (only) E2E database and grants it to the application account. */
export function resetE2eDatabase(name: string = E2E_DATABASE): string {
  const database = requireE2eDatabaseName(name);
  requireHealthyMariadb();
  const result = compose(['exec', '-T', COMPOSE_SERVICE, 'sh', '-c', RESET_SCRIPT, 'taskflow-e2e-reset', database]);
  if (result.error || result.status !== 0) {
    throw new Error(
      `could not recreate the database ${database} (exit ${result.status ?? result.error?.message ?? '?'}): ` +
        lastLines(result.stderr),
    );
  }
  return result.stdout.trim();
}

/**
 * Runs a read-only SQL statement in the E2E or the development database as the application account and returns the
 * tab-separated rows. Only fixed statements of the E2E support code go through here — never values from a page.
 */
export function queryDatabase(database: typeof E2E_DATABASE | typeof DEVELOPMENT_DATABASE, sql: string): string[] {
  if ((database !== E2E_DATABASE && database !== DEVELOPMENT_DATABASE) || !/^\s*SELECT\s/i.test(sql)) {
    throw new Error(`only SELECT statements on ${E2E_DATABASE} or ${DEVELOPMENT_DATABASE} go through queryDatabase`);
  }
  const result = compose(['exec', '-T', COMPOSE_SERVICE, 'sh', '-c', QUERY_SCRIPT, 'taskflow-e2e-query', database, sql]);
  if (result.error || result.status !== 0) {
    throw new Error(
      `query on ${database} failed (exit ${result.status ?? result.error?.message ?? '?'}): ${lastLines(result.stderr)}`,
    );
  }
  return result.stdout.split('\n').filter((line) => line !== '');
}

/**
 * Throws unless the server of the compose `mariadb` runs with taskflow.cnf (D-035 character set and collation, D-007
 * time zone) — a server that did not get the file (a remote Docker host where the repository's bind mount arrives
 * empty) would fail the run here, not in some later comparison. Returns `utf8mb4 / utf8mb4_uca1400_ai_ci / +00:00`.
 */
export function requireServerSettingsOfMariadb(): string {
  const [row] = queryDatabase(
    E2E_DATABASE,
    'SELECT @@character_set_server, @@collation_server, @@global.time_zone',
  );
  return requireServerSettings(parseServerSettings(row ?? ''));
}

// ── The attachment store of a launch (D-076) ──────────────────────────────────────────────────────────────────────

/** `mkdtemp` adds six letters or digits to this prefix. */
const ATTACHMENT_STORE_PREFIX = 'attachments-';
const ATTACHMENT_STORE_PATTERN = /^attachments-[A-Za-z0-9]{6}$/;
/** Names the store of the launch that is running (`{ "dir": …, "pid": … }`); removed with the store. */
export const ATTACHMENT_STORE_MARKER = join(WORK_DIR, 'attachment-store.json');

/**
 * The directory, but only if it is an attachment store of a launch: `attachments-XXXXXX` directly inside the launcher's
 * own directory — the guard in front of the recursive removal. The development store, the repository, a parent
 * directory or anything nested is refused.
 */
export function requireAttachmentStore(directory: string): string {
  const absolute = resolve(directory);
  if (dirname(absolute) !== resolve(WORK_DIR) || !ATTACHMENT_STORE_PATTERN.test(basename(absolute))) {
    throw new Error(
      `refusing to remove ${JSON.stringify(directory)}: only an attachment store of a launch ` +
        `(${join(WORK_DIR, `${ATTACHMENT_STORE_PREFIX}XXXXXX`)}) is removed`,
    );
  }
  return absolute;
}

/** The server's temporary area inside its store (attachment.infrastructure.storage.LocalFileStorage). */
export const STORE_STAGING_DIRECTORY = '.staging';

/**
 * Regular files under a directory, at any depth (the server keeps `<aa>/<bb>/<id>` and a `.staging` area); with
 * `skip`, the entries of that name directly inside `directory` are left out.
 */
export function countFiles(directory: string, skip?: string): number {
  if (!existsSync(directory)) {
    return 0;
  }
  let count = 0;
  for (const entry of readdirSync(directory, { withFileTypes: true })) {
    if (entry.name === skip) {
      continue;
    }
    const path = join(directory, entry.name);
    if (entry.isDirectory()) {
      count += countFiles(path);
    } else if (entry.isFile()) {
      count += 1;
    }
  }
  return count;
}

/** Removes a store (and its marker when it names that store); resolves the number of files it held. */
export function removeAttachmentStore(directory: string): number {
  const store = requireAttachmentStore(directory);
  const files = countFiles(store);
  rmSync(store, { recursive: true, force: true });
  try {
    const marker = JSON.parse(readFileSync(ATTACHMENT_STORE_MARKER, 'utf8')) as { dir?: string };
    if (marker.dir === store) {
      rmSync(ATTACHMENT_STORE_MARKER, { force: true });
    }
  } catch {
    // no marker, or another launch's
  }
  return files;
}

/** The store named by the marker — the running launch's — or null. */
export function currentAttachmentStore(): string | null {
  return currentLaunch()?.store ?? null;
}

/** The running launch as its marker names it: its attachment store and the API's log file. */
export function currentLaunch(): { store: string; log: string | null } | null {
  try {
    const { dir, log: logFile } = JSON.parse(readFileSync(ATTACHMENT_STORE_MARKER, 'utf8')) as {
      dir?: unknown;
      log?: unknown;
    };
    return typeof dir === 'string'
      ? { store: requireAttachmentStore(dir), log: typeof logFile === 'string' ? logFile : null }
      : null;
  } catch {
    return null;
  }
}

/**
 * The line the due-date reminder job logs after each run (notification.infrastructure.scheduling.DueReminderTrigger):
 * none may appear in the log of an E2E API (D-074). The job's first run is a minute after start.
 */
export const DUE_REMINDER_RUN_LOG = /due-reminder run /;

/** Whether a process with this id is alive (signal 0 only checks). */
function processIsAlive(pid: unknown): boolean {
  if (typeof pid !== 'number') {
    return false;
  }
  try {
    process.kill(pid, 0);
    return true;
  } catch (error) {
    return (error as NodeJS.ErrnoException).code === 'EPERM';
  }
}

/**
 * Removes stores of launches that did not stop on their own (killed). Only called while port 8091 is free; the store
 * the marker names is kept while its launcher is alive (one still building its jar has not taken the port yet).
 */
function removeLeftoverStores(): void {
  if (!existsSync(WORK_DIR)) {
    return;
  }
  let running: string | null = null;
  try {
    const marker = JSON.parse(readFileSync(ATTACHMENT_STORE_MARKER, 'utf8')) as { dir?: string; pid?: unknown };
    running = processIsAlive(marker.pid) && typeof marker.dir === 'string' ? marker.dir : null;
  } catch {
    // no marker
  }
  for (const entry of readdirSync(WORK_DIR, { withFileTypes: true })) {
    if (entry.isDirectory() && ATTACHMENT_STORE_PATTERN.test(entry.name) && join(WORK_DIR, entry.name) !== running) {
      const files = removeAttachmentStore(join(WORK_DIR, entry.name));
      log(`removed the attachment store of an earlier launch that did not stop on its own: ${entry.name} (${files} files)`);
    }
  }
}

/** A new, empty store for this launch, named in the marker (with the API's log file). */
function newAttachmentStore(logFile: string): string {
  mkdirSync(WORK_DIR, { recursive: true });
  const store = requireAttachmentStore(mkdtempSync(join(WORK_DIR, ATTACHMENT_STORE_PREFIX)));
  writeFileSync(ATTACHMENT_STORE_MARKER, `${JSON.stringify({ dir: store, pid: process.pid, log: logFile })}\n`);
  return store;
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

// ── JDK 21 ────────────────────────────────────────────────────────────────────────────────────────────────────────

function javaBinary(home: string): string {
  return join(home, 'bin', process.platform === 'win32' ? 'java.exe' : 'java');
}

/** The version in a JDK home's `release` file (`JAVA_VERSION="21.0.11"` → `21.0.11`), or null. */
function releaseVersion(home: string): string | null {
  try {
    return /^JAVA_VERSION="([^"]+)"/m.exec(readFileSync(join(home, 'release'), 'utf8'))?.[1] ?? null;
  } catch {
    return null;
  }
}

function majorOf(version: string | null): number | null {
  const major = version ? Number.parseInt(version, 10) : Number.NaN;
  return Number.isNaN(major) ? null : major;
}

/** Major version reported by a `java` binary (`openjdk version "21.0.11" …`), or null when it does not run. */
function binaryMajor(java: string): number | null {
  const result = spawnSync(java, ['-version'], { encoding: 'utf8' });
  if (result.error || result.status !== 0) {
    return null;
  }
  return majorOf(/version "([^"]+)"/.exec(result.stderr)?.[1] ?? null);
}

function compareVersions(a: string, b: string): number {
  const partsA = a.split(/[.+_-]/).map((part) => Number.parseInt(part, 10) || 0);
  const partsB = b.split(/[.+_-]/).map((part) => Number.parseInt(part, 10) || 0);
  for (let index = 0; index < Math.max(partsA.length, partsB.length); index += 1) {
    const difference = (partsA[index] ?? 0) - (partsB[index] ?? 0);
    if (difference !== 0) {
      return difference;
    }
  }
  return 0;
}

/** JDK homes the Gradle toolchain provisioned: `<jdks>/<name>` (Linux), `<jdks>/<name>/<jdk>/Contents/Home` (macOS). */
function gradleToolchainHomes(): string[] {
  const jdks = join(process.env['GRADLE_USER_HOME'] ?? join(homedir(), '.gradle'), 'jdks');
  if (!existsSync(jdks)) {
    return [];
  }
  const homes: string[] = [];
  const visit = (directory: string, depth: number) => {
    if (existsSync(join(directory, 'release'))) {
      homes.push(directory);
      return;
    }
    if (depth === 0) {
      return;
    }
    for (const entry of readdirSync(directory, { withFileTypes: true })) {
      if (entry.isDirectory()) {
        visit(join(directory, entry.name), depth - 1);
      }
    }
  };
  visit(jdks, 4);
  return homes;
}

function findJava(): { java: string; source: string } {
  const explicit = process.env['JAVA21_HOME'];
  if (explicit) {
    const java = javaBinary(explicit);
    if (binaryMajor(java) !== JAVA_MAJOR) {
      fail(`JAVA21_HOME=${explicit} is not a JDK ${JAVA_MAJOR} (${java} reports another version or does not run).`);
    }
    return { java, source: 'JAVA21_HOME' };
  }
  const javaHome = process.env['JAVA_HOME'];
  if (javaHome && majorOf(releaseVersion(javaHome)) === JAVA_MAJOR) {
    return { java: javaBinary(javaHome), source: 'JAVA_HOME' };
  }
  if (binaryMajor('java') === JAVA_MAJOR) {
    return { java: 'java', source: 'PATH' };
  }
  if (process.platform === 'darwin') {
    const result = spawnSync('/usr/libexec/java_home', ['-v', String(JAVA_MAJOR)], { encoding: 'utf8' });
    const home = result.status === 0 ? result.stdout.trim() : '';
    if (home && majorOf(releaseVersion(home)) === JAVA_MAJOR) {
      return { java: javaBinary(home), source: 'macOS java_home' };
    }
  }
  const provisioned = gradleToolchainHomes()
    .map((home) => ({ home, version: releaseVersion(home) }))
    .filter((candidate): candidate is { home: string; version: string } => majorOf(candidate.version) === JAVA_MAJOR)
    .sort((a, b) => compareVersions(b.version, a.version));
  const newest = provisioned[0];
  if (newest) {
    return { java: javaBinary(newest.home), source: `Gradle toolchain (${newest.version})` };
  }
  return fail(
    `No JDK ${JAVA_MAJOR} found. Set JAVA21_HOME, or run \`./gradlew bootJar\` in apps/api once so the Gradle ` +
      `toolchain downloads one (decision-log D-002).`,
  );
}

// ── Boot jar ──────────────────────────────────────────────────────────────────────────────────────────────────────

function builtJar(): string {
  const libs = join(API_DIR, 'build', 'libs');
  const jars = existsSync(libs)
    ? readdirSync(libs)
        .filter((name) => name.endsWith('.jar') && !name.endsWith('-plain.jar'))
        .map((name) => join(libs, name))
        .sort((a, b) => statSync(b).mtimeMs - statSync(a).mtimeMs)
    : [];
  return jars[0] ?? fail(`No boot jar in ${libs} after \`./gradlew bootJar\`.`);
}

function bootJar(): string {
  const given = process.env['E2E_API_JAR'];
  if (given) {
    return existsSync(given) ? resolve(given) : fail(`E2E_API_JAR=${given} does not exist.`);
  }
  log('building the API jar: ./gradlew bootJar (up to date in a second when nothing changed)');
  const gradlew = process.platform === 'win32' ? 'gradlew.bat' : './gradlew';
  // Gradle runs on whatever JDK the wrapper finds and its toolchain compiles for 21 (CLAUDE.md: JAVA_HOME untouched).
  const build = spawnSync(gradlew, ['bootJar', '--quiet'], {
    cwd: API_DIR,
    stdio: ['ignore', 'ignore', 'inherit'],
    shell: process.platform === 'win32',
  });
  if (build.error || build.status !== 0) {
    fail(`./gradlew bootJar failed (exit ${build.status ?? build.error?.message ?? 'unknown'}).`);
  }
  return builtJar();
}

/** The server runs from its own copy: rebuilding or cleaning apps/api meanwhile must not change the open jar. */
function privateCopy(jar: string): string {
  mkdirSync(WORK_DIR, { recursive: true });
  const target = join(WORK_DIR, 'taskflow-api-e2e.jar');
  const partial = `${target}.${process.pid}.partial`;
  copyFileSync(jar, partial);
  renameSync(partial, target); // atomic: a server still running from an older copy keeps its own file
  return target;
}

// ── Run ───────────────────────────────────────────────────────────────────────────────────────────────────────────

function logTail(file: string): string {
  try {
    return readFileSync(file, 'utf8').trimEnd().split('\n').slice(-LOG_TAIL_LINES).join('\n');
  } catch {
    return '(no log)';
  }
}

async function announceWhenHealthy(child: { exitCode: number | null }): Promise<void> {
  const url = `${E2E_API_URL}/actuator/health`;
  while (child.exitCode === null) {
    try {
      const response = await fetch(url);
      if (response.ok) {
        log(`ready: ${url} (database ${E2E_DATABASE})`);
        return;
      }
    } catch {
      // not listening yet
    }
    await new Promise((resolveDelay) => setTimeout(resolveDelay, 1000));
  }
}

async function main(): Promise<void> {
  // First, before the port check and the jar build: a wrong E2E_SERVICES / E2E_SANDBOX_* fails within a second.
  let services: E2eServices;
  try {
    services = e2eServices();
  } catch (error) {
    return fail(error instanceof Error ? error.message : String(error));
  }
  log(
    `services: ${describeE2eServices(services)}` +
      (services.sandbox
        ? ` (E2E_SERVICES=sandbox — database ${services.sandbox.host}:${services.sandbox.ports.db}, ` +
          `SMTP ${services.sandbox.host}:${services.sandbox.ports.smtp}, Mailpit ${services.mailpitUrl})`
        : ''),
  );
  // Recreating the database under a server that still uses it would break that server mid-run: refuse instead.
  if (!(await portIsFree(E2E_API_PORT))) {
    fail(
      `port ${E2E_API_PORT} is already in use — probably an E2E API from an earlier \`npm run e2e:api\`. ` +
        'Playwright reuses it as it is; to start afresh (and recreate the database), stop it first.',
    );
  }
  const { java, source } = findJava();
  const jar = privateCopy(bootJar());
  try {
    const charset = resetE2eDatabase();
    log(
      `database ${E2E_DATABASE} recreated empty (${charset}) in the compose service ` +
        `${services.composeProject}/${COMPOSE_SERVICE}`,
    );
    const settings = requireServerSettingsOfMariadb();
    log(`server settings checked (D-035, D-007): ${settings} in ${services.composeProject}/${COMPOSE_SERVICE}`);
  } catch (error) {
    fail(error instanceof Error ? error.message : String(error));
  }
  const logFile = resolve(process.env['E2E_API_LOG'] ?? join(WORK_DIR, 'api.log'));
  mkdirSync(dirname(logFile), { recursive: true });
  const output = openSync(logFile, 'w');

  // Port 8091 is free, so no launcher is running: any store still here belongs to one that was killed.
  removeLeftoverStores();
  const store = newAttachmentStore(logFile);
  /** Runs once, whatever ends the launch: the store goes with it (D-076). */
  let storeRemoved = false;
  const removeStore = () => {
    if (!storeRemoved) {
      storeRemoved = true;
      const files = removeAttachmentStore(store);
      log(`attachment store removed: ${store} (${files} files)`);
    }
  };

  // Reset links point at the web origin under test (D-044 — the API's own default is the development web 5173).
  const webOrigin = process.env['E2E_BASE_URL'] ?? E2E_WEB_ORIGIN;
  const env: NodeJS.ProcessEnv = {
    ...E2E_RATE_LIMITS,
    TASKFLOW_APP_BASE_URL: webOrigin,
    ...process.env,
    // Sandbox mode only (D-137): the database and SMTP of `sbx-taskflow` — these TASKFLOW_* values win over the same
    // TASKFLOW_* variables in the environment, so the API writes where the launcher reset and the suite reads.
    // SPRING_DATASOURCE_URL / SPRING_MAIL_* in the environment would still override them, the same as in local mode;
    // the D-058 isolation probe of globalSetup catches a redirected database. Local mode adds nothing here.
    ...services.apiEnv,
    // Never taken from the environment: a development value here would put E2E data into the development stack.
    SERVER_PORT: String(E2E_API_PORT),
    TASKFLOW_DB_NAME: E2E_DATABASE,
    // D-076: this launch's own, empty attachment store — not the development path, not the repository.
    TASKFLOW_STORAGE_DIR: store,
    // D-074: no due-date notifications appearing in the middle of a run (the job is proven by integration tests).
    TASKFLOW_NOTIFICATION_DUEREMINDER_ENABLED: 'false',
    TASKFLOW_ATTACHMENT_ORPHANCLEANUP_ENABLED: 'false',
    // D-147: E2E-17's administrators — fixed, so a development value cannot make other accounts administrators here.
    TASKFLOW_SYSTEM_ADMIN_EMAILS: Object.values(E2E_SYSTEM_ADMINS).join(','),
  };
  log(`JDK ${JAVA_MAJOR} from ${source}: ${java}`);
  log(`jar: ${jar}`);
  log(`log: ${logFile}`);
  log(
    `SERVER_PORT=${env['SERVER_PORT'] ?? ''} TASKFLOW_DB_NAME=${env['TASKFLOW_DB_NAME'] ?? ''} ` +
      `(${env['TASKFLOW_DB_HOST'] ?? 'localhost'}:${env['TASKFLOW_DB_PORT'] ?? '3306'}) ` +
      `TASKFLOW_APP_BASE_URL=${env['TASKFLOW_APP_BASE_URL'] ?? ''}`,
  );
  log(
    `TASKFLOW_STORAGE_DIR=${env['TASKFLOW_STORAGE_DIR'] ?? ''} ` +
      `TASKFLOW_NOTIFICATION_DUEREMINDER_ENABLED=${env['TASKFLOW_NOTIFICATION_DUEREMINDER_ENABLED'] ?? ''}`,
  );

  const child = spawn(java, ['-jar', jar], {
    // Relative paths the API might write to stay out of the repository.
    cwd: WORK_DIR,
    env,
    stdio: ['ignore', output, output],
  });

  let stopping = false;
  for (const signal of ['SIGINT', 'SIGTERM', 'SIGHUP'] as const) {
    process.on(signal, () => {
      stopping = true;
      // Playwright signals the whole process group, the JVM included; repeating it is harmless. Waiting for the JVM to
      // exit (below) lets Spring Boot shut down gracefully before this process — the one Playwright watches — ends.
      child.kill(signal === 'SIGHUP' ? 'SIGTERM' : signal);
    });
  }
  child.on('error', (error) => {
    removeStore();
    fail(`could not start ${java}: ${error.message}`);
  });
  child.on('exit', (code, signal) => {
    // The JVM is gone: nothing writes into the store any more.
    removeStore();
    if (!stopping) {
      log(`the API exited unexpectedly (${signal ?? `exit ${code}`}). Last ${LOG_TAIL_LINES} log lines:`);
      process.stderr.write(`${logTail(logFile)}\n`);
      log(`It needs MariaDB and Mailpit from ${services.startHint} and a free port ${E2E_API_PORT}.`);
      process.exit(code === 0 || code === null ? 1 : code);
    }
    process.exit(0);
  });
  void announceWhenHealthy(child);
}

/** True when Node runs this file (`node e2e/support/start-api.ts`), false when the suite imports its helpers. */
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
  void main();
}
