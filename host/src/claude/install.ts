import { existsSync, mkdirSync, readFileSync, writeFileSync } from 'node:fs';
import { homedir } from 'node:os';
import { dirname, join, resolve } from 'node:path';
import { fileURLToPath } from 'node:url';
import { createLogger } from '../logger.js';

const log = createLogger('install');

const HERE = dirname(fileURLToPath(import.meta.url));
/** dist/claude/install.js -> ../../hooks/coltdeck-hook.mjs */
export const HOOK_SCRIPT = resolve(join(HERE, '..', '..', 'hooks', 'coltdeck-hook.mjs'));

/** Events with a tool matcher. */
const MATCHED_EVENTS = ['PreToolUse', 'PostToolUse'] as const;
/** Events fired once, with no matcher. */
const PLAIN_EVENTS = ['SessionStart', 'SessionEnd', 'UserPromptSubmit', 'Stop', 'SubagentStop', 'Notification', 'PreCompact'] as const;

interface HookCommand {
  type: 'command';
  command: string;
  timeout?: number;
}

interface HookMatcher {
  matcher?: string;
  hooks: HookCommand[];
}

type HookMap = Record<string, HookMatcher[]>;

function commandFor(event: string, port: number, timeoutMs: number): HookCommand {
  const node = process.execPath;
  const cmd = `"${node}" "${HOOK_SCRIPT}" ${event}`;
  return {
    type: 'command',
    // Give the hook a little more wall clock than the daemon's decision window
    // so the daemon, not Claude Code, is the one that times out first.
    command: `COLTDECK_PORT=${port} ${cmd}`,
    timeout: Math.ceil((timeoutMs + 5000) / 1000),
  };
}

/** Windows cannot use the `VAR=value cmd` prefix, so set it via the env instead. */
function commandForWindows(event: string, port: number, timeoutMs: number): HookCommand {
  const node = process.execPath;
  return {
    type: 'command',
    command: `cmd /c "set COLTDECK_PORT=${port} && "${node}" "${HOOK_SCRIPT}" ${event}"`,
    timeout: Math.ceil((timeoutMs + 5000) / 1000),
  };
}

function isOurs(h: HookCommand): boolean {
  return typeof h.command === 'string' && h.command.includes('coltdeck-hook');
}

export interface InstallOptions {
  /** Directory holding .claude/settings.json. Defaults to the user scope. */
  scope: 'user' | 'project';
  projectDir?: string;
  port: number;
  permissionTimeoutMs: number;
  /** Skip the PreToolUse hook, i.e. mirror events but never gate on the phone. */
  eventsOnly?: boolean;
}

export function settingsPathFor(opts: Pick<InstallOptions, 'scope' | 'projectDir'>): string {
  if (opts.scope === 'project') {
    const dir = opts.projectDir ?? process.cwd();
    return join(dir, '.claude', 'settings.json');
  }
  return join(homedir(), '.claude', 'settings.json');
}

/**
 * Merge the Colt Deck hooks into a Claude Code settings file, leaving any hooks
 * the user already configured untouched. Re-running replaces only our entries.
 */
export function installHooks(opts: InstallOptions): { path: string; events: string[] } {
  const path = settingsPathFor(opts);
  mkdirSync(dirname(path), { recursive: true });

  let settings: Record<string, unknown> = {};
  if (existsSync(path)) {
    try {
      settings = JSON.parse(readFileSync(path, 'utf8')) as Record<string, unknown>;
    } catch (err) {
      throw new Error(`${path} is not valid JSON; fix or move it before installing hooks (${String(err)})`);
    }
  }

  const hooks: HookMap = (settings['hooks'] as HookMap | undefined) ?? {};
  const make = process.platform === 'win32' ? commandForWindows : commandFor;
  const installed: string[] = [];

  const events: string[] = [...PLAIN_EVENTS, ...(opts.eventsOnly ? (['PostToolUse'] as const) : MATCHED_EVENTS)];

  for (const event of events) {
    const needsMatcher = (MATCHED_EVENTS as readonly string[]).includes(event);
    const existing = (hooks[event] ?? []).filter((m) => !(m.hooks ?? []).some(isOurs));
    const entry: HookMatcher = needsMatcher
      ? { matcher: '*', hooks: [make(event, opts.port, opts.permissionTimeoutMs)] }
      : { hooks: [make(event, opts.port, opts.permissionTimeoutMs)] };
    hooks[event] = [...existing, entry];
    installed.push(event);
  }

  settings['hooks'] = hooks;
  writeFileSync(path, JSON.stringify(settings, null, 2) + '\n');
  log.info(`installed ${installed.length} hooks into ${path}`);
  return { path, events: installed };
}

/** Remove every Colt Deck hook from a settings file. */
export function uninstallHooks(opts: Pick<InstallOptions, 'scope' | 'projectDir'>): { path: string; removed: number } {
  const path = settingsPathFor(opts);
  if (!existsSync(path)) return { path, removed: 0 };

  const settings = JSON.parse(readFileSync(path, 'utf8')) as Record<string, unknown>;
  const hooks = (settings['hooks'] as HookMap | undefined) ?? {};
  let removed = 0;

  for (const [event, matchers] of Object.entries(hooks)) {
    const kept = matchers.filter((m) => {
      const ours = (m.hooks ?? []).some(isOurs);
      if (ours) removed++;
      return !ours;
    });
    if (kept.length > 0) hooks[event] = kept;
    else delete hooks[event];
  }

  if (Object.keys(hooks).length > 0) settings['hooks'] = hooks;
  else delete settings['hooks'];

  writeFileSync(path, JSON.stringify(settings, null, 2) + '\n');
  log.info(`removed ${removed} hook(s) from ${path}`);
  return { path, removed };
}
