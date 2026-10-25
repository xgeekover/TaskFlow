/**
 * Starts the Spring Boot API for the E2E suite (testing-strategy §3.4): `playwright.config.ts` runs it as a `webServer`
 * when nothing answers on :8090 yet, and `npm run e2e:api` runs it in the foreground for repeated local runs.
 *
 * - The server runs from a **copy of the boot jar on a plain JDK 21**, not `./gradlew bootRun`: Gradle is busy only for
 *   the short `bootJar` step, so other `./gradlew` builds of the same project are not blocked for the whole E2E run,
 *   and a later `./gradlew build`/`clean` cannot pull the jar out from under the running server.
 * - Rate limits stay **on** with raised limits (D-047 defaults are for real users; one E2E machine registers dozens of
 *   users from one IP). Values already set in the environment win.
 * - The database and Mailpit are not started here: `docker compose up -d --wait` (repository root) comes first.
 *
 * Environment:
 *   JAVA21_HOME    JDK 21 to run the jar (otherwise: JAVA_HOME or `java` on PATH if it is 21, macOS java_home, then the
 *                  JDK the Gradle toolchain provisioned under ~/.gradle/jdks — never a personal path written down here)
 *   E2E_API_JAR    an already built boot jar (CI builds it in its own step); otherwise `./gradlew bootJar` runs first
 *   E2E_API_LOG    log file of the server (default: <os tmp>/taskflow-e2e/api.log)
 *
 * Runs with Node's built-in TypeScript type stripping (Node >= 22.18), so it only imports `node:` built-ins.
 */
import { spawn, spawnSync } from 'node:child_process';
import {
  copyFileSync,
  existsSync,
  mkdirSync,
  openSync,
  readdirSync,
  readFileSync,
  renameSync,
  statSync,
} from 'node:fs';
import { homedir, tmpdir } from 'node:os';
import { dirname, join, resolve } from 'node:path';
import { fileURLToPath } from 'node:url';

const JAVA_MAJOR = 21;
const API_PORT = '8090'; // vite.config.ts proxies /api here (D-003) and playwright.config.ts waits on it.
const API_DIR = resolve(dirname(fileURLToPath(import.meta.url)), '../../../api');
const WORK_DIR = join(tmpdir(), 'taskflow-e2e');
const LOG_TAIL_LINES = 60;

/**
 * D-047 keys (`taskflow.rate-limit.<key>.limit`, Spring relaxed binding of environment variables). High enough for any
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
};

function log(message: string): void {
  process.stderr.write(`[e2e-api] ${message}\n`);
}

function fail(message: string): never {
  log(message);
  process.exit(1);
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
  const url = `http://localhost:${API_PORT}/actuator/health`;
  while (child.exitCode === null) {
    try {
      const response = await fetch(url);
      if (response.ok) {
        log(`ready: ${url}`);
        return;
      }
    } catch {
      // not listening yet
    }
    await new Promise((resolveDelay) => setTimeout(resolveDelay, 1000));
  }
}

function main(): void {
  const { java, source } = findJava();
  const jar = privateCopy(bootJar());
  const logFile = resolve(process.env['E2E_API_LOG'] ?? join(WORK_DIR, 'api.log'));
  mkdirSync(dirname(logFile), { recursive: true });
  const output = openSync(logFile, 'w');

  log(`JDK ${JAVA_MAJOR} from ${source}: ${java}`);
  log(`jar: ${jar}`);
  log(`log: ${logFile}`);

  // Reset links point at the web origin under test (default http://localhost:5173 = the API's own default).
  const webOrigin = process.env['E2E_BASE_URL'] ? { TASKFLOW_APP_BASE_URL: process.env['E2E_BASE_URL'] } : {};
  const child = spawn(java, ['-jar', jar], {
    // Relative paths the API writes to (TASKFLOW_STORAGE_DIR=./data/attachments by default) stay out of the repository.
    cwd: WORK_DIR,
    env: { ...E2E_RATE_LIMITS, ...webOrigin, ...process.env, SERVER_PORT: API_PORT },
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
  child.on('error', (error) => fail(`could not start ${java}: ${error.message}`));
  child.on('exit', (code, signal) => {
    if (!stopping) {
      log(`the API exited unexpectedly (${signal ?? `exit ${code}`}). Last ${LOG_TAIL_LINES} log lines:`);
      process.stderr.write(`${logTail(logFile)}\n`);
      log('It needs MariaDB and Mailpit from `docker compose up -d --wait` (repository root) and a free port 8090.');
      process.exit(code === 0 || code === null ? 1 : code);
    }
    process.exit(0);
  });
  void announceWhenHealthy(child);
}

main();
