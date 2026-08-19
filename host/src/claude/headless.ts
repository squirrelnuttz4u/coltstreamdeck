import { spawn, type ChildProcess } from 'node:child_process';
import { randomUUID } from 'node:crypto';
import { createInterface } from 'node:readline';
import { createLogger } from '../logger.js';
import type { ActionContext } from '../actions/types.js';

const log = createLogger('headless');

interface Job {
  id: string;
  child: ChildProcess;
  startedAt: number;
  prompt: string;
}

const jobs = new Map<string, Job>();

export interface HeadlessOptions {
  prompt: string;
  cwd?: string;
  model?: string;
  allowedTools?: string[];
  permissionMode?: 'default' | 'acceptEdits' | 'plan' | 'bypassPermissions';
  jobId?: string;
}

/** Trim a stream-json event down to something readable on a phone screen. */
function summarise(evt: Record<string, unknown>): string | null {
  const type = evt['type'];
  if (type === 'assistant' || type === 'user') {
    const message = evt['message'] as { content?: unknown } | undefined;
    const content = message?.content;
    if (Array.isArray(content)) {
      const parts: string[] = [];
      for (const block of content) {
        const b = block as Record<string, unknown>;
        if (b['type'] === 'text' && typeof b['text'] === 'string') parts.push(b['text']);
        else if (b['type'] === 'tool_use' && typeof b['name'] === 'string') parts.push(`> ${b['name']}`);
        else if (b['type'] === 'tool_result') parts.push('< result');
      }
      const joined = parts.join(' ').replace(/\s+/g, ' ').trim();
      return joined ? joined.slice(0, 400) : null;
    }
    return null;
  }
  if (type === 'result') {
    const subtype = typeof evt['subtype'] === 'string' ? evt['subtype'] : 'done';
    const cost = typeof evt['total_cost_usd'] === 'number' ? ` $${(evt['total_cost_usd'] as number).toFixed(4)}` : '';
    const turns = typeof evt['num_turns'] === 'number' ? ` ${evt['num_turns']} turns` : '';
    return `result: ${subtype}${turns}${cost}`;
  }
  if (type === 'system' && evt['subtype'] === 'init') {
    const model = typeof evt['model'] === 'string' ? evt['model'] : 'unknown';
    return `session started (${model})`;
  }
  return null;
}

/**
 * Run `claude -p` as a detached job and stream a digest of its stream-json
 * output to the deck. Useful for "run the linter and fix it" style buttons that
 * do not need the interactive TUI at all.
 */
export function startHeadless(ctx: ActionContext, opts: HeadlessOptions): string {
  const id = opts.jobId ?? randomUUID().slice(0, 8);
  if (jobs.has(id)) throw new Error(`job "${id}" is already running`);

  const args = ['-p', opts.prompt, '--output-format', 'stream-json', '--verbose'];
  if (opts.model) args.push('--model', opts.model);
  if (opts.allowedTools?.length) args.push('--allowedTools', opts.allowedTools.join(','));
  if (opts.permissionMode) args.push('--permission-mode', opts.permissionMode);

  const cwd = opts.cwd ?? ctx.cfg.claude.defaultCwd;
  log.info(`starting headless job ${id} in ${cwd}`);

  const child = spawn(ctx.cfg.claude.bin, args, {
    cwd,
    env: { ...process.env, COLTDECK_JOB: id },
    windowsHide: true,
    stdio: ['ignore', 'pipe', 'pipe'],
    shell: process.platform === 'win32',
  });

  const job: Job = { id, child, startedAt: Date.now(), prompt: opts.prompt };
  jobs.set(id, job);

  ctx.state.setHost({ 'claude.job': id, 'claude.jobState': 'running' });
  ctx.notify.claudeEvent({ kind: 'headlessOutput', jobId: id, summary: `started: ${opts.prompt.slice(0, 80)}` });

  if (child.stdout) {
    const rl = createInterface({ input: child.stdout });
    rl.on('line', (line) => {
      const trimmed = line.trim();
      if (!trimmed) return;
      try {
        const evt = JSON.parse(trimmed) as Record<string, unknown>;
        const text = summarise(evt);
        if (text) {
          ctx.notify.claudeEvent({ kind: 'headlessOutput', jobId: id, summary: text });
          ctx.notify.log({ stream: 'stdout', line: text, jobId: id });
        }
      } catch {
        ctx.notify.log({ stream: 'stdout', line: trimmed.slice(0, 400), jobId: id });
      }
    });
  }

  child.stderr?.setEncoding('utf8');
  child.stderr?.on('data', (d: string) => {
    for (const line of d.split(/\r?\n/).filter(Boolean)) {
      ctx.notify.log({ stream: 'stderr', line: line.slice(0, 400), jobId: id });
    }
  });

  child.on('error', (err) => {
    jobs.delete(id);
    ctx.state.setHost({ 'claude.jobState': 'error' });
    ctx.notify.toast({ level: 'error', text: `claude failed to start: ${err.message}` });
    ctx.notify.claudeEvent({ kind: 'headlessDone', jobId: id, ok: false, summary: err.message });
  });

  child.on('close', (code) => {
    jobs.delete(id);
    const secs = ((Date.now() - job.startedAt) / 1000).toFixed(1);
    const ok = code === 0;
    ctx.state.setHost({ 'claude.jobState': ok ? 'done' : 'failed' });
    ctx.notify.claudeEvent({
      kind: 'headlessDone',
      jobId: id,
      ok,
      exitCode: code ?? -1,
      summary: `${ok ? 'finished' : `exit ${code}`} in ${secs}s`,
    });
    ctx.notify.toast({ level: ok ? 'success' : 'error', text: `job ${id} ${ok ? 'done' : `failed (${code})`}` });
  });

  return id;
}

export function cancelHeadless(jobId?: string): number {
  const targets = jobId ? [jobs.get(jobId)].filter(Boolean) : [...jobs.values()];
  for (const job of targets as Job[]) {
    job.child.kill(process.platform === 'win32' ? 'SIGTERM' : 'SIGINT');
  }
  return targets.length;
}

export function runningJobs(): string[] {
  return [...jobs.keys()];
}
