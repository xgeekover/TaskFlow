/**
 * Where the E2E suite's MariaDB and Mailpit come from (testing-strategy §3.4, D-137) — the one place that turns the
 * environment into a compose project, a compose file, the API settings to force and the Mailpit URL, plus the pure
 * guards around them. start-api.ts, mail.ts, playwright.config.ts and sandbox.ts all read it from here.
 *
 * - **local** (default — `E2E_SERVICES` unset, empty or `local`): exactly what the suite always used — the compose
 *   project `taskflow` of the repository-root `docker-compose.yml` (`docker compose up -d --wait`), Mailpit at
 *   `E2E_MAILPIT_URL` or http://localhost:8025, and no API setting forced (the API's own localhost defaults). CI runs
 *   this mode.
 * - **sandbox** (`E2E_SERVICES=sandbox`): the compose project `sbx-taskflow` of `deploy/docker/e2e-sandbox/compose.yml`
 *   on the docker CLI's current context (a remote Docker host), started with `npm run sandbox:e2e -- up`. MariaDB and
 *   Mailpit are reached at `E2E_SANDBOX_HOST` on the ports `E2E_SANDBOX_DB_PORT` / `E2E_SANDBOX_SMTP_PORT` /
 *   `E2E_SANDBOX_MAILPIT_PORT` (18000-18999 only), and the API gets `TASKFLOW_DB_HOST`/`_PORT` and
 *   `TASKFLOW_MAIL_HOST`/`_PORT` forced to them. No address of a real machine is written down anywhere in the
 *   repository: it only comes from the environment.
 * - ⚠ Only two compose projects can ever be addressed: `taskflow` and `sbx-taskflow` (`requireComposeProject`), each
 *   with its own constant file. A free-form project name would let a run inspect, exec into or drop any other compose
 *   project on that Docker daemon, which may be shared with other work.
 *
 * Runs with Node's built-in TypeScript type stripping, so it only imports `node:` built-ins; everything below is pure
 * except the two path constants.
 */
import { dirname, join, resolve } from 'node:path';
import { fileURLToPath } from 'node:url';

export const REPOSITORY_ROOT = resolve(dirname(fileURLToPath(import.meta.url)), '../../../..');

/** The compose project of the repository-root docker-compose.yml (its `name:`). */
export const LOCAL_COMPOSE_PROJECT = 'taskflow';
export const LOCAL_COMPOSE_FILE = join(REPOSITORY_ROOT, 'docker-compose.yml');
/** Mailpit of the local compose project (D-003) — `E2E_MAILPIT_URL` overrides it in local mode only. */
export const LOCAL_MAILPIT_URL = 'http://localhost:8025';

/** The sandbox compose project (its `name:` and every container's name prefix). */
export const SANDBOX_COMPOSE_PROJECT = 'sbx-taskflow';
export const SANDBOX_COMPOSE_FILE = join(REPOSITORY_ROOT, 'deploy', 'docker', 'e2e-sandbox', 'compose.yml');
/** The label every sandbox container, built image, volume and network carries (`docker … --filter label=…`). */
export const SANDBOX_LABEL_KEY = 'sandbox';
export const SANDBOX_LABEL_VALUE = 'claude';
export const SANDBOX_LABEL = `${SANDBOX_LABEL_KEY}=${SANDBOX_LABEL_VALUE}`;
/** Host ports a sandbox may publish (a band apart from well-known service ports such as 3306 and common app ports). */
export const SANDBOX_PORT_MIN = 18000;
export const SANDBOX_PORT_MAX = 18999;
/** Port defaults — the same numbers as the `${E2E_SANDBOX_*:-…}` defaults of the sandbox compose file (a test checks). */
export const SANDBOX_DEFAULT_PORTS: Readonly<SandboxPorts> = { db: 18316, smtp: 18125, mailpit: 18025 };
/** Memory limits of the sandbox's containers — the `mem_limit` values of the sandbox compose file (a test checks). */
export const SANDBOX_MEMORY_LIMITS: Readonly<Record<'mariadb' | 'mailpit', number>> = {
  mariadb: 1024 ** 3,
  mailpit: 256 * 1024 ** 2,
};
/** All running sandboxes on the Docker host together (every container labelled `sandbox=claude`) stay within this. */
export const SANDBOX_MEMORY_BUDGET_BYTES = 4 * 1024 ** 3;

/** The server settings of D-035 and D-007 — `deploy/docker/mariadb/conf.d/taskflow.cnf`, which both modes must load. */
export const EXPECTED_SERVER_SETTINGS: Readonly<ServerSettings> = {
  characterSet: 'utf8mb4',
  collation: 'utf8mb4_uca1400_ai_ci',
  timeZone: '+00:00',
};

/** The compose service with the database (the same name in both compose files). */
export const MARIADB_SERVICE = 'mariadb';

export type E2eServicesMode = 'local' | 'sandbox';

export interface SandboxPorts {
  db: number;
  smtp: number;
  mailpit: number;
}

export interface E2eServices {
  mode: E2eServicesMode;
  composeProject: string;
  composeFile: string;
  /** Where the suite reads the mail the API sent (password reset links). */
  mailpitUrl: string;
  /**
   * Set on the API after the environment, so these TASKFLOW_* variables in the environment cannot point it elsewhere;
   * SPRING_DATASOURCE_URL / SPRING_MAIL_* would still override them (relaxed binding) — the D-058 isolation probe of
   * globalSetup catches a redirected database. Empty in local mode.
   */
  apiEnv: Readonly<Record<string, string>>;
  /** Set for `docker compose` (the sandbox compose file interpolates them). Empty in local mode. */
  composeEnv: Readonly<Record<string, string>>;
  /** The sandbox host and ports; null in local mode. */
  sandbox: { host: string; ports: SandboxPorts } | null;
  /** The command that starts these services, for messages. */
  startHint: string;
}

export interface ServerSettings {
  characterSet: string;
  collation: string;
  timeZone: string;
}

/** Thrown for a setting that must be fixed before anything runs; the message names the variable. */
export class E2eServicesError extends Error {
  override name = 'E2eServicesError';
}

const HOST_PATTERN = /^[A-Za-z0-9](?:[A-Za-z0-9.-]*[A-Za-z0-9])?$/;
const HOST_MAX_LENGTH = 253;

/** Letters, digits, dots and hyphens only — no scheme, port, path, user, quote or space. */
export function requireSandboxHost(value: string | undefined): string {
  if (value === undefined || value === '') {
    throw new E2eServicesError(
      'E2E_SANDBOX_HOST is not set: with E2E_SERVICES=sandbox it must name the Docker host that runs the sandbox ' +
        '(a host name or IPv4 address — letters, digits, dots and hyphens).',
    );
  }
  if (value.length > HOST_MAX_LENGTH || !HOST_PATTERN.test(value)) {
    throw new E2eServicesError(
      `E2E_SANDBOX_HOST=${JSON.stringify(value)} is not a plain host name or IPv4 address: only letters, digits, dots ` +
        'and hyphens (no scheme, port, slash, quote or space).',
    );
  }
  return value;
}

/** An integer in 18000-18999, or the default when the variable is unset or empty. */
export function requireSandboxPort(name: string, value: string | undefined, fallback: number): number {
  if (value === undefined || value === '') {
    return fallback;
  }
  const port = /^[0-9]{1,5}$/.test(value) ? Number(value) : Number.NaN;
  if (!Number.isInteger(port) || port < SANDBOX_PORT_MIN || port > SANDBOX_PORT_MAX) {
    throw new E2eServicesError(
      `${name}=${JSON.stringify(value)} is not a sandbox port: only ${SANDBOX_PORT_MIN}-${SANDBOX_PORT_MAX}.`,
    );
  }
  return port;
}

/** Accepts exactly `taskflow` and `sbx-taskflow` — the guard in front of every `docker compose` of the E2E tooling. */
export function requireComposeProject(name: string): string {
  if (name !== LOCAL_COMPOSE_PROJECT && name !== SANDBOX_COMPOSE_PROJECT) {
    throw new E2eServicesError(
      `refusing to address the compose project ${JSON.stringify(name)}: the E2E tooling only uses ` +
        `${LOCAL_COMPOSE_PROJECT} and ${SANDBOX_COMPOSE_PROJECT}`,
    );
  }
  return name;
}

/** The project and file of one `docker compose` call, but only as one of the two constant pairs. */
export function requireComposeTarget(project: string, file: string): { project: string; file: string } {
  const expected = requireComposeProject(project) === LOCAL_COMPOSE_PROJECT ? LOCAL_COMPOSE_FILE : SANDBOX_COMPOSE_FILE;
  if (file !== expected) {
    throw new E2eServicesError(`refusing to use ${JSON.stringify(file)} for the compose project ${project}`);
  }
  return { project, file };
}

/**
 * The services the environment asks for (see the header). Throws an `E2eServicesError` naming the variable for an
 * unknown `E2E_SERVICES`, a missing or malformed `E2E_SANDBOX_HOST`, a port outside 18000-18999, two equal ports, or an
 * `E2E_MAILPIT_URL` that is not the sandbox's own Mailpit.
 */
export function resolveE2eServices(env: NodeJS.ProcessEnv = process.env): E2eServices {
  const mode = env['E2E_SERVICES'] ?? '';
  if (mode === '' || mode === 'local') {
    return {
      mode: 'local',
      composeProject: LOCAL_COMPOSE_PROJECT,
      composeFile: LOCAL_COMPOSE_FILE,
      mailpitUrl: env['E2E_MAILPIT_URL'] ?? LOCAL_MAILPIT_URL,
      apiEnv: {},
      composeEnv: {},
      sandbox: null,
      startHint: '`docker compose up -d --wait` in the repository root',
    };
  }
  if (mode !== 'sandbox') {
    throw new E2eServicesError(
      `E2E_SERVICES=${JSON.stringify(mode)} is not known: leave it unset (or \`local\`) for the local compose project ` +
        `${LOCAL_COMPOSE_PROJECT}, or set \`sandbox\` for ${SANDBOX_COMPOSE_PROJECT} on a Docker host.`,
    );
  }
  const host = requireSandboxHost(env['E2E_SANDBOX_HOST']);
  const ports: SandboxPorts = {
    db: requireSandboxPort('E2E_SANDBOX_DB_PORT', env['E2E_SANDBOX_DB_PORT'], SANDBOX_DEFAULT_PORTS.db),
    smtp: requireSandboxPort('E2E_SANDBOX_SMTP_PORT', env['E2E_SANDBOX_SMTP_PORT'], SANDBOX_DEFAULT_PORTS.smtp),
    mailpit: requireSandboxPort(
      'E2E_SANDBOX_MAILPIT_PORT',
      env['E2E_SANDBOX_MAILPIT_PORT'],
      SANDBOX_DEFAULT_PORTS.mailpit,
    ),
  };
  if (new Set([ports.db, ports.smtp, ports.mailpit]).size !== 3) {
    throw new E2eServicesError(
      `E2E_SANDBOX_DB_PORT (${ports.db}), E2E_SANDBOX_SMTP_PORT (${ports.smtp}) and E2E_SANDBOX_MAILPIT_PORT ` +
        `(${ports.mailpit}) must be three different ports.`,
    );
  }
  const mailpitUrl = `http://${host}:${ports.mailpit}`;
  const givenMailpit = env['E2E_MAILPIT_URL'];
  if (givenMailpit !== undefined && givenMailpit !== '' && givenMailpit !== mailpitUrl) {
    throw new E2eServicesError(
      `E2E_MAILPIT_URL=${JSON.stringify(givenMailpit)} is not the sandbox's Mailpit (${mailpitUrl}): the suite must ` +
        'read the mail where the API sends it — unset E2E_MAILPIT_URL.',
    );
  }
  return {
    mode: 'sandbox',
    composeProject: SANDBOX_COMPOSE_PROJECT,
    composeFile: SANDBOX_COMPOSE_FILE,
    mailpitUrl,
    apiEnv: {
      TASKFLOW_DB_HOST: host,
      TASKFLOW_DB_PORT: String(ports.db),
      TASKFLOW_MAIL_HOST: host,
      TASKFLOW_MAIL_PORT: String(ports.smtp),
    },
    composeEnv: {
      E2E_SANDBOX_HOST: host,
      E2E_SANDBOX_DB_PORT: String(ports.db),
      E2E_SANDBOX_SMTP_PORT: String(ports.smtp),
      E2E_SANDBOX_MAILPIT_PORT: String(ports.mailpit),
    },
    sandbox: { host, ports },
    startHint: '`npm run sandbox:e2e -- up` in apps/web (with E2E_SANDBOX_HOST set)',
  };
}

/**
 * The services `npm run sandbox:e2e -- up|status|down` manages (sandbox.ts): always the sandbox, whatever
 * `E2E_SERVICES` says for test runs, and without `E2E_MAILPIT_URL` — the lifecycle never reads mail, so a URL exported
 * for local runs (http://localhost:8025) must not stop `status` or `down`. The host and port checks still apply.
 */
export function resolveSandboxLifecycle(env: NodeJS.ProcessEnv = process.env): E2eServices {
  return resolveE2eServices({ ...env, E2E_SERVICES: 'sandbox', E2E_MAILPIT_URL: undefined });
}

/** `local taskflow/mariadb` or `sandbox sbx-taskflow/mariadb` — for log lines. */
export function describeE2eServices(services: E2eServices): string {
  return `${services.mode} ${services.composeProject}/${MARIADB_SERVICE}`;
}

/** Whether a `k=v,k=v` label list (`docker compose ps --format json` → `Labels`) holds exactly this label. */
export function hasLabel(labels: string | undefined, label: string): boolean {
  return (labels ?? '').split(',').some((entry) => entry.trim() === label);
}

/** Parses `character_set \t collation \t time_zone` (one row of `mariadb --batch`). */
export function parseServerSettings(row: string): ServerSettings {
  const [characterSet = '', collation = '', timeZone = ''] = row.split('\t').map((value) => value.trim());
  return { characterSet, collation, timeZone };
}

/**
 * Throws unless the server runs with D-035 / D-007 — a server that did not load taskflow.cnf (for example a remote
 * Docker host where a bind mount of the repository arrives as an empty directory) would create tables in another
 * collation and store server times in its own zone. Returns `utf8mb4 / utf8mb4_uca1400_ai_ci / +00:00`.
 */
export function requireServerSettings(settings: ServerSettings): string {
  const problems = (Object.keys(EXPECTED_SERVER_SETTINGS) as (keyof ServerSettings)[])
    .filter((key) => settings[key] !== EXPECTED_SERVER_SETTINGS[key])
    .map((key) => `${key} ${JSON.stringify(settings[key])} (expected ${EXPECTED_SERVER_SETTINGS[key]})`);
  if (problems.length > 0) {
    throw new E2eServicesError(
      `the database server does not run with taskflow.cnf (D-035, D-007): ${problems.join(', ')}`,
    );
  }
  return `${settings.characterSet} / ${settings.collation} / ${settings.timeZone}`;
}

export interface SandboxContainerMemory {
  name: string;
  /** `HostConfig.Memory` — 0 means no limit. */
  memoryBytes: number;
}

/**
 * Throws unless the other running sandboxes (containers labelled `sandbox=claude` outside `sbx-taskflow`) plus this one
 * stay within the shared budget; a labelled container without a memory limit is refused, since it could take all of
 * the host's memory. Returns the total in bytes.
 */
export function checkSandboxMemoryBudget(
  others: readonly SandboxContainerMemory[],
  own: number = SANDBOX_MEMORY_LIMITS.mariadb + SANDBOX_MEMORY_LIMITS.mailpit,
  budget: number = SANDBOX_MEMORY_BUDGET_BYTES,
): number {
  const unlimited = others.filter((container) => !(container.memoryBytes > 0));
  if (unlimited.length > 0) {
    throw new E2eServicesError(
      `running sandbox containers without a memory limit: ${unlimited.map((c) => c.name).join(', ')} — every ` +
        `container labelled ${SANDBOX_LABEL} needs one before ${SANDBOX_COMPOSE_PROJECT} starts next to it`,
    );
  }
  const total = others.reduce((sum, container) => sum + container.memoryBytes, own);
  if (total > budget) {
    throw new E2eServicesError(
      `the sandboxes would need ${formatGiB(total)} GiB of memory limits together (budget ${formatGiB(budget)} GiB; ` +
        `others: ${others.map((c) => `${c.name} ${formatGiB(c.memoryBytes)}`).join(', ') || 'none'}) — stop one first`,
    );
  }
  return total;
}

export function formatGiB(bytes: number): string {
  return (bytes / 1024 ** 3).toFixed(2);
}
