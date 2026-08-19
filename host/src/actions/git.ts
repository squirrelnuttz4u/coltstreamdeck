import { run } from '../util/exec.js';
import type { ActionContext, ActionResult } from './types.js';

type GitOp = 'status' | 'addAll' | 'commit' | 'push' | 'pull' | 'fetch' | 'branch' | 'diff' | 'log';

const ARGS: Record<GitOp, (message?: string) => string[]> = {
  status: () => ['status', '--short', '--branch'],
  addAll: () => ['add', '-A'],
  commit: (m) => ['commit', '-m', m && m.trim() ? m : 'wip'],
  push: () => ['push'],
  pull: () => ['pull', '--ff-only'],
  fetch: () => ['fetch', '--all', '--prune'],
  branch: () => ['rev-parse', '--abbrev-ref', 'HEAD'],
  diff: () => ['diff', '--stat'],
  log: () => ['log', '--oneline', '-15'],
};

export async function runGit(
  ctx: ActionContext,
  op: GitOp,
  opts: { message?: string; cwd?: string } = {},
): Promise<ActionResult> {
  const cwd = opts.cwd ?? ctx.cfg.claude.defaultCwd;
  const args = ARGS[op]?.(opts.message);
  if (!args) return { ok: false, error: `unknown git op "${op}"` };

  const res = await run('git', args, { cwd, timeoutMs: 120_000 });
  const output = (res.stdout + (res.stderr ? `\n${res.stderr}` : '')).trim();

  for (const line of output.split(/\r?\n/).filter(Boolean).slice(-120)) {
    ctx.notify.log({ stream: res.code === 0 ? 'stdout' : 'stderr', line });
  }

  if (op === 'branch' && res.code === 0) {
    ctx.state.setHost({ 'git.branch': output.trim() });
  }
  if (op === 'status' && res.code === 0) {
    const lines = output.split(/\r?\n/).filter(Boolean);
    const branchLine = lines.find((l) => l.startsWith('##')) ?? '';
    const branch = branchLine.replace(/^##\s*/, '').split(/\.{3}|\s/)[0] ?? '';
    ctx.state.setHost({ 'git.branch': branch, 'git.dirty': Math.max(0, lines.length - 1) });
  }

  ctx.notify.toast({
    level: res.code === 0 ? 'success' : 'error',
    text: res.code === 0 ? `git ${op}: ok` : `git ${op}: ${output.split(/\r?\n/)[0] ?? 'failed'}`.slice(0, 160),
  });

  return res.code === 0 ? { ok: true, output } : { ok: false, error: `exit ${res.code}`, output };
}
