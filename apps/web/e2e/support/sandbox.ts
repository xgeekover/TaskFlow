/**
 * `npm run sandbox:e2e -- up|status|down` — the E2E sandbox on a Docker host (testing-strategy §3.4.2, D-137): MariaDB
 * and Mailpit of the compose project `sbx-taskflow` (deploy/docker/e2e-sandbox/compose.yml), which
 * `E2E_SERVICES=sandbox npm run e2e` then uses instead of the local compose project `taskflow`.
 *
 * - The settings are checked before any `docker` call (e2e-services.ts): `E2E_SANDBOX_HOST` (the Docker host's name or
 *   address as this machine reaches it — letters, digits, dots, hyphens) and the ports `E2E_SANDBOX_DB_PORT` /
 *   `E2E_SANDBOX_SMTP_PORT` / `E2E_SANDBOX_MAILPIT_PORT` (18000-18999, defaults 18316 / 18125 / 18025, all different).
 * - It talks to the docker CLI's current context (`DOCKER_CONTEXT` or the default) and never names a context, host or
 *   SSH alias itself. Every call is `docker compose --project-name sbx-taskflow --file <the sandbox file>` — no other
 *   compose project can be started, inspected or removed from here (the same two-project guard as the launcher).
 * - `up` first checks the memory budget of the Docker host's sandboxes: the limits of the other running containers
 *   labelled `sandbox=claude` plus this sandbox's (1 GiB + 256 MiB) stay within 4 GiB, and a labelled container
 *   without a limit is refused. Then `up -d --wait --build` — idempotent: a sandbox that is already up stays as it is.
 *   It is meant to stay up between runs; `restart: "no"` means a host reboot does not bring it back (run `up` again).
 * - `status` is `docker compose ps`; `down` is `down -v --rmi local` — the containers, the data volume, the network
 *   and the image built from taskflow.cnf go; nothing else.
 *
 * Runs with Node's built-in TypeScript type stripping, like the other launchers (node: built-ins and e2e-services.ts).
 * Not a test run: the script name does not start with `test` or `e2e`.
 */
import { spawnSync } from 'node:child_process';

import {
  checkSandboxMemoryBudget,
  type E2eServices,
  formatGiB,
  requireComposeTarget,
  resolveSandboxLifecycle,
  SANDBOX_COMPOSE_PROJECT,
  SANDBOX_LABEL,
  SANDBOX_MEMORY_BUDGET_BYTES,
  type SandboxContainerMemory,
} from './e2e-services.ts';

const COMMANDS = ['up', 'status', 'down'] as const;
type Command = (typeof COMMANDS)[number];
const USAGE = 'usage: E2E_SANDBOX_HOST=<Docker host> npm run sandbox:e2e -- up|status|down';

function log(message: string): void {
  process.stderr.write(`[e2e-sandbox] ${message}\n`);
}

function isCommand(value: string | undefined): value is Command {
  return COMMANDS.some((command) => command === value);
}

/** `docker …` with its output captured (for the budget check). */
function dockerOutput(args: readonly string[]): string {
  const result = spawnSync('docker', args, { encoding: 'utf8', stdio: ['ignore', 'pipe', 'pipe'] });
  if (result.error) {
    throw new Error(`could not run \`docker\` (${result.error.message})`);
  }
  if (result.status !== 0) {
    throw new Error(`\`docker ${args[0] ?? ''}\` failed (exit ${result.status}): ${(result.stderr ?? '').trim()}`);
  }
  return result.stdout ?? '';
}

/** The memory limits of running containers labelled `sandbox=claude` that are not part of `sbx-taskflow`. */
function otherSandboxes(): SandboxContainerMemory[] {
  const ids = dockerOutput(['ps', '--quiet', '--filter', `label=${SANDBOX_LABEL}`])
    .split('\n')
    .map((id) => id.trim())
    .filter((id) => id !== '');
  if (ids.length === 0) {
    return [];
  }
  const format = '{{.Name}}\t{{.HostConfig.Memory}}\t{{index .Config.Labels "com.docker.compose.project"}}';
  return dockerOutput(['inspect', '--format', format, ...ids])
    .split('\n')
    .filter((line) => line.trim() !== '')
    .map((line) => {
      const [name = '?', memory = '0', project = ''] = line.split('\t');
      return { name: name.replace(/^\//, ''), memoryBytes: Number(memory) || 0, project };
    })
    .filter((container) => container.project !== SANDBOX_COMPOSE_PROJECT)
    .map(({ name, memoryBytes }) => ({ name, memoryBytes }));
}

/** `docker compose` of the sandbox only, with the terminal attached; resolves its exit code. */
function compose(services: E2eServices, args: readonly string[]): number {
  const { project, file } = requireComposeTarget(services.composeProject, services.composeFile);
  const result = spawnSync('docker', ['compose', '--project-name', project, '--file', file, ...args], {
    stdio: 'inherit',
    env: { ...process.env, ...services.composeEnv },
  });
  if (result.error) {
    log(`could not run \`docker compose\` (${result.error.message})`);
    return 1;
  }
  return result.status ?? 1;
}

function main(): number {
  const command = process.argv[2];
  if (!isCommand(command)) {
    log(USAGE);
    return 2;
  }
  let services: E2eServices;
  try {
    // Always the sandbox, whatever E2E_SERVICES says for test runs; E2E_MAILPIT_URL is not used here (e2e-services.ts).
    services = resolveSandboxLifecycle(process.env);
  } catch (error) {
    log(error instanceof Error ? error.message : String(error));
    log(USAGE);
    return 1;
  }
  const sandbox = services.sandbox;
  if (!sandbox) {
    return 1;
  }
  log(
    `${command}: compose project ${services.composeProject} — host ${sandbox.host}, MariaDB ${sandbox.ports.db}, ` +
      `SMTP ${sandbox.ports.smtp}, Mailpit ${sandbox.ports.mailpit}`,
  );

  if (command === 'status') {
    return compose(services, ['ps']);
  }
  if (command === 'down') {
    return compose(services, ['down', '--volumes', '--rmi', 'local']);
  }

  try {
    const others = otherSandboxes();
    const total = checkSandboxMemoryBudget(others);
    log(
      `memory budget: ${formatGiB(total)} GiB of ${formatGiB(SANDBOX_MEMORY_BUDGET_BYTES)} GiB with ` +
        `${others.length} other running sandbox container(s)`,
    );
  } catch (error) {
    log(error instanceof Error ? error.message : String(error));
    return 1;
  }
  const code = compose(services, ['up', '--detach', '--wait', '--build']);
  if (code === 0) {
    log(
      `up. Run the suite against it with: E2E_SERVICES=sandbox E2E_SANDBOX_HOST=${sandbox.host} npm run e2e ` +
        '(and the same port variables, if you set any)',
    );
  }
  return code;
}

process.exitCode = main();
