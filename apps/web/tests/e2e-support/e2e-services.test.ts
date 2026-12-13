/// <reference types="node" />
import { readFileSync } from 'node:fs';
import { join } from 'node:path';

import { describe, expect, it } from 'vitest';

import {
  checkSandboxMemoryBudget,
  E2eServicesError,
  EXPECTED_SERVER_SETTINGS,
  hasLabel,
  LOCAL_COMPOSE_FILE,
  LOCAL_COMPOSE_PROJECT,
  parseServerSettings,
  REPOSITORY_ROOT,
  requireComposeProject,
  requireComposeTarget,
  requireServerSettings,
  resolveE2eServices,
  resolveSandboxLifecycle,
  SANDBOX_COMPOSE_FILE,
  SANDBOX_COMPOSE_PROJECT,
  SANDBOX_DEFAULT_PORTS,
  SANDBOX_LABEL,
  SANDBOX_MEMORY_BUDGET_BYTES,
  SANDBOX_MEMORY_LIMITS,
} from '../../e2e/support/e2e-services';

/**
 * The E2E services switch (e2e/support/e2e-services.ts, D-137): which compose project, file, Mailpit and forced API
 * settings the E2E tooling uses, and the guards that keep it to `taskflow` / `sbx-taskflow` with sandbox ports in
 * 18000-18999 only. Pure functions — no Docker here; the sandbox itself is checked by `docker compose config` and the
 * live E2E run (testing-strategy §3.4.2).
 */

const HOST = 'sandbox.example.invalid';
const GiB = 1024 ** 3;
const MiB = 1024 ** 2;

function sandboxEnv(extra: Record<string, string> = {}): NodeJS.ProcessEnv {
  return { E2E_SERVICES: 'sandbox', E2E_SANDBOX_HOST: HOST, ...extra };
}

function refusal(run: () => unknown): string {
  try {
    run();
  } catch (error) {
    expect(error).toBeInstanceOf(E2eServicesError);
    return (error as Error).message;
  }
  throw new Error('expected a refusal');
}

describe('local mode (default — CI)', () => {
  it.each([
    ['unset', {}],
    ['empty', { E2E_SERVICES: '' }],
    ['local', { E2E_SERVICES: 'local' }],
  ])('E2E_SERVICES %s resolves to the repository-root compose project taskflow', (_name, env) => {
    const services = resolveE2eServices(env);
    expect(services.mode).toBe('local');
    expect(services.composeProject).toBe('taskflow');
    expect(services.composeFile).toBe(join(REPOSITORY_ROOT, 'docker-compose.yml'));
    expect(services.mailpitUrl).toBe('http://localhost:8025');
    expect(services.apiEnv).toEqual({});
    expect(services.composeEnv).toEqual({});
    expect(services.sandbox).toBeNull();
    expect(services.startHint).toContain('docker compose up -d --wait');
  });

  it('keeps E2E_MAILPIT_URL as before and ignores sandbox variables', () => {
    const services = resolveE2eServices({
      E2E_MAILPIT_URL: 'http://localhost:9025',
      E2E_SANDBOX_HOST: 'has space',
      E2E_SANDBOX_DB_PORT: '8083',
    });
    expect(services.mode).toBe('local');
    expect(services.mailpitUrl).toBe('http://localhost:9025');
    expect(services.apiEnv).toEqual({});
  });

  it('the repository root holds the compose files', () => {
    expect(readFileSync(LOCAL_COMPOSE_FILE, 'utf8')).toMatch(/^name: taskflow$/m);
    expect(readFileSync(SANDBOX_COMPOSE_FILE, 'utf8')).toMatch(/^name: sbx-taskflow$/m);
  });
});

describe('sandbox mode', () => {
  it('derives the compose project, file, forced API settings and Mailpit from the host and the default ports', () => {
    const services = resolveE2eServices(sandboxEnv());
    expect(services.mode).toBe('sandbox');
    expect(services.composeProject).toBe('sbx-taskflow');
    expect(services.composeFile).toBe(join(REPOSITORY_ROOT, 'deploy', 'docker', 'e2e-sandbox', 'compose.yml'));
    expect(SANDBOX_DEFAULT_PORTS).toEqual({ db: 18316, smtp: 18125, mailpit: 18025 });
    expect(services.apiEnv).toEqual({
      TASKFLOW_DB_HOST: HOST,
      TASKFLOW_DB_PORT: '18316',
      TASKFLOW_MAIL_HOST: HOST,
      TASKFLOW_MAIL_PORT: '18125',
    });
    expect(services.mailpitUrl).toBe(`http://${HOST}:18025`);
    expect(services.composeEnv).toEqual({
      E2E_SANDBOX_HOST: HOST,
      E2E_SANDBOX_DB_PORT: '18316',
      E2E_SANDBOX_SMTP_PORT: '18125',
      E2E_SANDBOX_MAILPIT_PORT: '18025',
    });
    expect(services.startHint).toContain('npm run sandbox:e2e -- up');
  });

  it('uses the port variables and an IPv4 address', () => {
    const services = resolveE2eServices({
      E2E_SERVICES: 'sandbox',
      E2E_SANDBOX_HOST: '192.0.2.10',
      E2E_SANDBOX_DB_PORT: '18000',
      E2E_SANDBOX_SMTP_PORT: '18999',
      E2E_SANDBOX_MAILPIT_PORT: '18500',
      E2E_MAILPIT_URL: 'http://192.0.2.10:18500',
    });
    expect(services.sandbox).toEqual({ host: '192.0.2.10', ports: { db: 18000, smtp: 18999, mailpit: 18500 } });
    expect(services.apiEnv['TASKFLOW_DB_PORT']).toBe('18000');
    expect(services.apiEnv['TASKFLOW_MAIL_PORT']).toBe('18999');
    expect(services.mailpitUrl).toBe('http://192.0.2.10:18500');
  });
});

describe('refusals', () => {
  it('an unknown E2E_SERVICES value', () => {
    for (const value of ['bogus', 'Sandbox', 'LOCAL', 'sandbox ', 'remote']) {
      expect(refusal(() => resolveE2eServices({ E2E_SERVICES: value, E2E_SANDBOX_HOST: HOST }))).toContain(
        'E2E_SERVICES=',
      );
    }
  });

  it('a missing or empty host', () => {
    expect(refusal(() => resolveE2eServices({ E2E_SERVICES: 'sandbox' }))).toContain('E2E_SANDBOX_HOST');
    expect(refusal(() => resolveE2eServices(sandboxEnv({ E2E_SANDBOX_HOST: '' })))).toContain('E2E_SANDBOX_HOST');
  });

  it.each([
    ['a space', 'sandbox host'],
    ['a slash', 'sandbox/x'],
    ['a scheme', 'http://sandbox'],
    ['a colon (port)', 'sandbox:18316'],
    ['a double quote', 'sandbox"x'],
    ['a single quote', "sandbox'x"],
    ['a user', 'me@sandbox'],
    ['a leading hyphen', '-sandbox'],
    ['a trailing dot', 'sandbox.'],
    ['a semicolon', 'sandbox;rm'],
  ])('a host with %s', (_name, host) => {
    expect(refusal(() => resolveE2eServices(sandboxEnv({ E2E_SANDBOX_HOST: host })))).toContain('E2E_SANDBOX_HOST');
  });

  it.each(['E2E_SANDBOX_DB_PORT', 'E2E_SANDBOX_SMTP_PORT', 'E2E_SANDBOX_MAILPIT_PORT'])(
    '%s outside 18000-18999 or not a number',
    (name) => {
      for (const port of ['8083', '3306', '17999', '19000', '0', '-18100', '18100.5', '1e4', ' 18100', 'abc']) {
        expect(refusal(() => resolveE2eServices(sandboxEnv({ [name]: port })))).toContain(name);
      }
    },
  );

  it('two equal ports', () => {
    expect(refusal(() => resolveE2eServices(sandboxEnv({ E2E_SANDBOX_SMTP_PORT: '18316' })))).toMatch(
      /three different ports/,
    );
    expect(
      refusal(() =>
        resolveE2eServices(sandboxEnv({ E2E_SANDBOX_DB_PORT: '18400', E2E_SANDBOX_MAILPIT_PORT: '18400' })),
      ),
    ).toMatch(/three different ports/);
  });

  it('an E2E_MAILPIT_URL that is not the sandbox Mailpit', () => {
    for (const url of ['http://localhost:8025', `http://${HOST}:18026`, `https://${HOST}:18025`]) {
      expect(refusal(() => resolveE2eServices(sandboxEnv({ E2E_MAILPIT_URL: url })))).toContain('E2E_MAILPIT_URL');
    }
    // The sandbox's own URL (or none) is fine.
    expect(resolveE2eServices(sandboxEnv({ E2E_MAILPIT_URL: `http://${HOST}:18025` })).mailpitUrl).toBe(
      `http://${HOST}:18025`,
    );
  });
});

describe('sandbox lifecycle (npm run sandbox:e2e)', () => {
  it('always resolves the sandbox and ignores an E2E_MAILPIT_URL exported for local runs', () => {
    for (const mode of [undefined, '', 'local', 'sandbox', 'bogus']) {
      const env: NodeJS.ProcessEnv = { E2E_SANDBOX_HOST: HOST, E2E_MAILPIT_URL: 'http://localhost:8025' };
      if (mode !== undefined) {
        env['E2E_SERVICES'] = mode;
      }
      const services = resolveSandboxLifecycle(env);
      expect(services.mode).toBe('sandbox');
      expect(services.composeProject).toBe(SANDBOX_COMPOSE_PROJECT);
      expect(services.composeFile).toBe(SANDBOX_COMPOSE_FILE);
      expect(services.mailpitUrl).toBe(`http://${HOST}:18025`);
      // The caller's environment is not changed.
      expect(env['E2E_MAILPIT_URL']).toBe('http://localhost:8025');
    }
    // The same URL makes a test run in sandbox mode refuse (it must read the mail where the API sends it).
    expect(refusal(() => resolveE2eServices(sandboxEnv({ E2E_MAILPIT_URL: 'http://localhost:8025' })))).toContain(
      'E2E_MAILPIT_URL',
    );
  });

  it('still refuses a missing or malformed host and a port outside 18000-18999', () => {
    expect(refusal(() => resolveSandboxLifecycle({}))).toContain('E2E_SANDBOX_HOST');
    expect(refusal(() => resolveSandboxLifecycle({ E2E_SANDBOX_HOST: 'http://sandbox' }))).toContain(
      'E2E_SANDBOX_HOST',
    );
    expect(refusal(() => resolveSandboxLifecycle({ E2E_SANDBOX_HOST: HOST, E2E_SANDBOX_DB_PORT: '3306' }))).toContain(
      'E2E_SANDBOX_DB_PORT',
    );
  });
});

describe('compose-project guard', () => {
  it('accepts exactly taskflow and sbx-taskflow', () => {
    expect(requireComposeProject('taskflow')).toBe('taskflow');
    expect(requireComposeProject('sbx-taskflow')).toBe('sbx-taskflow');
  });

  it.each(['taskflow-prod', 'TASKFLOW', 'sbx-taskflow ', 'sbx-taskflow2', ' taskflow', 'sbx-other', '', 'taskflow\n'])(
    'refuses %j',
    (name) => {
      expect(refusal(() => requireComposeProject(name))).toContain('refusing to address the compose project');
    },
  );

  it('pairs each project with its own file only', () => {
    expect(requireComposeTarget(LOCAL_COMPOSE_PROJECT, LOCAL_COMPOSE_FILE).file).toBe(LOCAL_COMPOSE_FILE);
    expect(requireComposeTarget(SANDBOX_COMPOSE_PROJECT, SANDBOX_COMPOSE_FILE).file).toBe(SANDBOX_COMPOSE_FILE);
    expect(refusal(() => requireComposeTarget(LOCAL_COMPOSE_PROJECT, SANDBOX_COMPOSE_FILE))).toContain('refusing');
    expect(refusal(() => requireComposeTarget(SANDBOX_COMPOSE_PROJECT, LOCAL_COMPOSE_FILE))).toContain('refusing');
    expect(refusal(() => requireComposeTarget('taskflow-prod', LOCAL_COMPOSE_FILE))).toContain('taskflow-prod');
  });

  it('reads the sandbox label from a compose ps label list', () => {
    expect(hasLabel('com.docker.compose.project=sbx-taskflow,sandbox=claude', SANDBOX_LABEL)).toBe(true);
    expect(hasLabel('sandbox=claude', SANDBOX_LABEL)).toBe(true);
    expect(hasLabel('com.docker.compose.project=sbx-taskflow', SANDBOX_LABEL)).toBe(false);
    expect(hasLabel('sandbox=claude2,x=sandbox=claude-not', SANDBOX_LABEL)).toBe(false);
    expect(hasLabel(undefined, SANDBOX_LABEL)).toBe(false);
  });
});

describe('server-settings check (D-035, D-007)', () => {
  it('accepts utf8mb4 / utf8mb4_uca1400_ai_ci / +00:00', () => {
    expect(EXPECTED_SERVER_SETTINGS).toEqual({
      characterSet: 'utf8mb4',
      collation: 'utf8mb4_uca1400_ai_ci',
      timeZone: '+00:00',
    });
    expect(requireServerSettings(parseServerSettings('utf8mb4\tutf8mb4_uca1400_ai_ci\t+00:00'))).toBe(
      'utf8mb4 / utf8mb4_uca1400_ai_ci / +00:00',
    );
  });

  it.each([
    ['the image default character set', 'latin1\tutf8mb4_uca1400_ai_ci\t+00:00', 'characterSet'],
    ['the image default collation', 'utf8mb4\tutf8mb4_general_ci\t+00:00', 'collation'],
    ['a binary collation', 'utf8mb4\tutf8mb4_bin\t+00:00', 'collation'],
    ['the server zone', 'utf8mb4\tutf8mb4_uca1400_ai_ci\tSYSTEM', 'timeZone'],
    ['another offset', 'utf8mb4\tutf8mb4_uca1400_ai_ci\t+09:00', 'timeZone'],
    ['an empty row', '', 'characterSet'],
  ])('refuses %s', (_name, row, field) => {
    expect(refusal(() => requireServerSettings(parseServerSettings(row)))).toContain(field);
  });
});

describe('sandbox memory budget (4 GiB of sandbox limits on the Docker host)', () => {
  const own = SANDBOX_MEMORY_LIMITS.mariadb + SANDBOX_MEMORY_LIMITS.mailpit;

  it('counts this sandbox with no others, and others up to exactly the budget', () => {
    expect(SANDBOX_MEMORY_BUDGET_BYTES).toBe(4 * GiB);
    expect(checkSandboxMemoryBudget([])).toBe(own);
    const rest = SANDBOX_MEMORY_BUDGET_BYTES - own;
    expect(checkSandboxMemoryBudget([{ name: 'sbx-other-db', memoryBytes: rest }])).toBe(4 * GiB);
  });

  it('refuses a total above 4 GiB', () => {
    const message = refusal(() =>
      checkSandboxMemoryBudget([
        { name: 'sbx-other-db', memoryBytes: 2 * GiB },
        { name: 'sbx-other-app', memoryBytes: 1 * GiB },
      ]),
    );
    expect(message).toContain('budget 4.00 GiB');
    expect(refusal(() => checkSandboxMemoryBudget([{ name: 'x', memoryBytes: 4 * GiB - own + 1 }]))).toContain(
      'stop one first',
    );
  });

  it('refuses a labelled container without a memory limit', () => {
    expect(refusal(() => checkSandboxMemoryBudget([{ name: 'sbx-unlimited', memoryBytes: 0 }]))).toContain(
      'sbx-unlimited',
    );
    expect(
      refusal(() => checkSandboxMemoryBudget([{ name: 'sbx-nan', memoryBytes: Number.NaN }])),
    ).toContain('without a memory limit');
  });
});

describe('the sandbox compose file agrees with the module', () => {
  const compose = readFileSync(SANDBOX_COMPOSE_FILE, 'utf8');

  function defaultOf(variable: string): number {
    const match = new RegExp(`\\$\\{${variable}:-(\\d+)\\}`).exec(compose);
    if (!match?.[1]) {
      throw new Error(`no default for ${variable} in the sandbox compose file`);
    }
    return Number(match[1]);
  }

  function bytes(value: string): number {
    const match = /^(\d+)([mg])$/.exec(value);
    if (!match?.[1] || !match[2]) {
      throw new Error(`unexpected mem_limit ${value}`);
    }
    return Number(match[1]) * (match[2] === 'g' ? GiB : MiB);
  }

  it('port defaults equal the module constants', () => {
    expect(defaultOf('E2E_SANDBOX_DB_PORT')).toBe(SANDBOX_DEFAULT_PORTS.db);
    expect(defaultOf('E2E_SANDBOX_SMTP_PORT')).toBe(SANDBOX_DEFAULT_PORTS.smtp);
    expect(defaultOf('E2E_SANDBOX_MAILPIT_PORT')).toBe(SANDBOX_DEFAULT_PORTS.mailpit);
  });

  it('memory limits equal the module constants, and nothing is bind-mounted', () => {
    const limits = [...compose.matchAll(/^\s+mem_limit: (\S+)$/gm)].map((match) => bytes(match[1] ?? ''));
    expect(limits).toEqual([SANDBOX_MEMORY_LIMITS.mariadb, SANDBOX_MEMORY_LIMITS.mailpit]);
    expect(compose).not.toMatch(/type: bind|^\s+- \.{0,2}\//m);
    expect(compose).toMatch(/^name: sbx-taskflow$/m);
  });

  it('keeps MariaDB root local to the container (the DB port is published on every interface)', () => {
    // Only the mariadb service block counts — the same key under mailpit would not configure MariaDB at all.
    const start = compose.indexOf('\n  mariadb:\n');
    const end = compose.indexOf('\n  mailpit:\n', start);
    expect(start).toBeGreaterThan(-1);
    expect(end).toBeGreaterThan(start);
    const mariadb = compose.slice(start, end);
    // Exactly one root-host setting there, and it is localhost — not the image default '%' nor a wildcard or an address.
    const rootHosts = [...mariadb.matchAll(/^\s+MARIADB_ROOT_HOST:\s*(.*)$/gm)].map((match) => match[1]?.trim());
    expect(rootHosts).toEqual(['localhost']);
    expect(compose).not.toMatch(/^\s+MYSQL_ROOT_HOST:/m);
  });
});
