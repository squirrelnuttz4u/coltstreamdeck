import { randomBytes, randomUUID } from 'node:crypto';
import { existsSync, mkdirSync, readFileSync, writeFileSync } from 'node:fs';
import { homedir, hostname } from 'node:os';
import { join } from 'node:path';
import { createLogger } from './logger.js';

const log = createLogger('config');

export interface HostConfig {
  /** Stable id for this machine, sent in `welcome` so the phone can tell hosts apart. */
  hostId: string;
  /** Friendly name shown on the deck. */
  hostName: string;
  /** Shared secret the phone must present in `hello`. */
  token: string;
  /** WebSocket + HTTP port. `adb reverse` maps the same number on the phone. */
  port: number;
  /** Bind address. 127.0.0.1 is USB-only; 0.0.0.0 also allows LAN clients. */
  bind: string;
  /** Answer UDP discovery probes so phones can find this host on the LAN. */
  discovery: boolean;
  discoveryPort: number;
  /** Poll `adb devices` and install reverse port forwards automatically. */
  adb: {
    enabled: boolean;
    /** Explicit adb binary path; auto-detected when null. */
    path: string | null;
    pollMs: number;
  };
  claude: {
    /** Default delivery route for claude.* actions. */
    route: 'tmux' | 'keyboard' | 'headless' | 'auto';
    /** tmux target for the pane running Claude Code, e.g. "claude:0.0". */
    tmuxTarget: string;
    /** Window title / app name used by the `keyboard` route. */
    terminal: { app?: string; match?: string };
    /** Working directory for headless jobs and git actions. */
    defaultCwd: string;
    /** claude binary. */
    bin: string;
    /** Ask the phone to approve tool use via the PreToolUse hook. */
    remotePermissions: boolean;
    /** How long the hook blocks waiting for the phone before deferring to the terminal. */
    permissionTimeoutMs: number;
    /** Tools that never need remote approval (already-safe reads). */
    permissionAllowlist: string[];
  };
  /** Extra delay after focusing a window before sending input, in ms. */
  focusSettleMs: number;
  logLevel: 'debug' | 'info' | 'warn' | 'error';
}

export function configDir(): string {
  const override = process.env.COLTDECK_HOME;
  if (override) return override;
  if (process.platform === 'win32') {
    const base = process.env.APPDATA ?? join(homedir(), 'AppData', 'Roaming');
    return join(base, 'coltdeck');
  }
  if (process.platform === 'darwin') {
    return join(homedir(), 'Library', 'Application Support', 'coltdeck');
  }
  const xdg = process.env.XDG_CONFIG_HOME ?? join(homedir(), '.config');
  return join(xdg, 'coltdeck');
}

export function configPath(): string {
  return join(configDir(), 'config.json');
}

export function profilesDir(): string {
  return join(configDir(), 'profiles');
}

function defaults(): HostConfig {
  return {
    hostId: randomUUID(),
    hostName: hostname().replace(/\.local$/, ''),
    token: randomBytes(16).toString('hex'),
    port: 8765,
    bind: '127.0.0.1',
    discovery: false,
    discoveryPort: 8767,
    adb: { enabled: true, path: null, pollMs: 2000 },
    claude: {
      route: 'auto',
      tmuxTarget: 'claude',
      terminal:
        process.platform === 'darwin'
          ? { app: 'Terminal' }
          : { match: 'Claude' },
      defaultCwd: homedir(),
      bin: 'claude',
      remotePermissions: true,
      permissionTimeoutMs: 25_000,
      permissionAllowlist: ['Read', 'Glob', 'Grep', 'TodoWrite', 'NotebookRead'],
    },
    focusSettleMs: 140,
    logLevel: 'info',
  };
}

/** Shallow-merge persisted values over defaults so new keys appear automatically. */
function merge(base: HostConfig, patch: Record<string, unknown>): HostConfig {
  const out: Record<string, unknown> = { ...base };
  for (const [k, v] of Object.entries(patch)) {
    const cur = out[k];
    if (v && typeof v === 'object' && !Array.isArray(v) && cur && typeof cur === 'object' && !Array.isArray(cur)) {
      out[k] = { ...(cur as object), ...(v as object) };
    } else if (v !== undefined) {
      out[k] = v;
    }
  }
  return out as unknown as HostConfig;
}

export function loadConfig(): HostConfig {
  const dir = configDir();
  const file = configPath();
  mkdirSync(dir, { recursive: true });
  mkdirSync(profilesDir(), { recursive: true });

  if (!existsSync(file)) {
    const fresh = defaults();
    writeFileSync(file, JSON.stringify(fresh, null, 2) + '\n', { mode: 0o600 });
    log.info(`created ${file}`);
    return applyEnv(fresh);
  }

  let parsed: Record<string, unknown> = {};
  try {
    parsed = JSON.parse(readFileSync(file, 'utf8')) as Record<string, unknown>;
  } catch (err) {
    log.error(`config at ${file} is not valid JSON, falling back to defaults:`, err);
    return applyEnv(defaults());
  }

  let cfg = merge(defaults(), parsed);
  // Keep identity stable across upgrades; persist anything we had to invent.
  if (!parsed['hostId'] || !parsed['token']) {
    saveConfig(cfg);
  }
  return applyEnv(cfg);
}

function applyEnv(cfg: HostConfig): HostConfig {
  const port = process.env.COLTDECK_PORT;
  if (port && Number.isFinite(Number(port))) cfg.port = Number(port);
  if (process.env.COLTDECK_BIND) cfg.bind = process.env.COLTDECK_BIND;
  if (process.env.COLTDECK_TOKEN) cfg.token = process.env.COLTDECK_TOKEN;
  if (process.env.COLTDECK_LOG) cfg.logLevel = process.env.COLTDECK_LOG as HostConfig['logLevel'];
  return cfg;
}

export function saveConfig(cfg: HostConfig): void {
  mkdirSync(configDir(), { recursive: true });
  writeFileSync(configPath(), JSON.stringify(cfg, null, 2) + '\n', { mode: 0o600 });
}
