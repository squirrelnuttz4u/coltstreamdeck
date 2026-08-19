import { run } from '../util/exec.js';
import type { ActionContext, ActionResult } from './types.js';

/** The interactive-ish shell each platform expects for a one-liner. */
export function shellFor(): { cmd: string; args: (script: string) => string[] } {
  if (process.platform === 'win32') {
    const ps = process.env.COLTDECK_POWERSHELL ?? 'powershell.exe';
    return { cmd: ps, args: (s) => ['-NoProfile', '-NonInteractive', '-Command', s] };
  }
  const sh = process.env.SHELL ?? '/bin/bash';
  // -l so the command sees the same PATH the user gets in a login shell,
  // which matters for nvm/homebrew-installed tools like `claude` and `git`.
  return { cmd: sh, args: (s) => ['-lc', s] };
}

export async function runShell(
  ctx: ActionContext,
  command: string,
  opts: { cwd?: string; timeoutMs?: number; capture?: boolean; toast?: boolean } = {},
): Promise<ActionResult> {
  const { cmd, args } = shellFor();
  const cwd = opts.cwd ?? ctx.cfg.claude.defaultCwd;
  const timeoutMs = opts.timeoutMs ?? 60_000;

  const res = await run(cmd, args(command), { cwd, timeoutMs });
  const output = (res.stdout + (res.stderr ? `\n${res.stderr}` : '')).trim();

  if (opts.capture !== false && output) {
    for (const line of output.split(/\r?\n/).slice(-200)) {
      ctx.notify.log({ stream: res.code === 0 ? 'stdout' : 'stderr', line });
    }
  }

  if (res.timedOut) {
    return { ok: false, error: `timed out after ${timeoutMs}ms`, output };
  }

  if (opts.toast) {
    const head = output.split(/\r?\n/)[0] ?? '';
    ctx.notify.toast({
      level: res.code === 0 ? 'success' : 'error',
      text: head.slice(0, 160) || (res.code === 0 ? 'done' : `exit ${res.code}`),
    });
  }

  return res.code === 0 ? { ok: true, output } : { ok: false, error: `exit ${res.code}`, output };
}
