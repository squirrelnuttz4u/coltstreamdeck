import { createLogger } from '../logger.js';
import type { Action } from '../protocol.js';
import { sleep } from '../util/exec.js';
import { deliverControl, deliverPrompt, deliverSlash, rawTmux } from '../claude/bridge.js';
import { cancelHeadless, startHeadless } from '../claude/headless.js';
import { runGit } from './git.js';
import { focusIfNeeded, pressHotkey, sendText } from './keyboard.js';
import { runShell } from './shell.js';
import { fail, OK, type ActionContext, type ActionResult } from './types.js';

const log = createLogger('action');

/** Guard against a macro that references itself. */
const MAX_DEPTH = 8;

export async function dispatch(ctx: ActionContext, action: Action, depth = 0): Promise<ActionResult> {
  if (depth > MAX_DEPTH) return fail(`macro nested deeper than ${MAX_DEPTH} levels`);

  try {
    switch (action.type) {
      case 'noop':
        return OK;

      case 'hotkey':
        await pressHotkey(ctx, action.keys, {
          repeat: action.repeat,
          delayMs: action.delayMs,
          target: action.target,
        });
        return OK;

      case 'text':
        await sendText(ctx, action.text, {
          mode: action.mode,
          submit: action.submit,
          target: action.target,
        });
        return OK;

      case 'shell':
        return await runShell(ctx, action.command, {
          cwd: action.cwd,
          timeoutMs: action.timeoutMs,
          capture: action.capture,
          toast: action.toast,
        });

      case 'claude.prompt':
        await deliverPrompt(ctx, action.prompt, {
          submit: action.submit,
          route: action.route,
          session: action.session,
        });
        return OK;

      case 'claude.slash':
        await deliverSlash(ctx, action.command, action.args, {
          submit: action.submit,
          route: action.route,
          session: action.session,
        });
        return OK;

      case 'claude.control':
        await deliverControl(ctx, action.control, { route: action.route, session: action.session });
        return OK;

      case 'claude.headless': {
        const id = startHeadless(ctx, {
          prompt: action.prompt,
          cwd: action.cwd,
          model: action.model,
          allowedTools: action.allowedTools,
          permissionMode: action.permissionMode,
          jobId: action.jobId,
        });
        return { ok: true, output: id };
      }

      case 'claude.cancel': {
        const n = cancelHeadless(action.jobId);
        ctx.notify.toast({ level: n > 0 ? 'info' : 'warn', text: n > 0 ? `cancelled ${n} job(s)` : 'nothing running' });
        return OK;
      }

      case 'tmux':
        await rawTmux(ctx, action);
        return OK;

      case 'git':
        return await runGit(ctx, action.op, { message: action.message, cwd: action.cwd });

      case 'openUrl':
        await ctx.backend.openUrl(action.url);
        return OK;

      case 'openApp':
        await ctx.backend.openApp(action.app, action.args ?? []);
        return OK;

      case 'focusWindow':
        await focusIfNeeded(ctx, { ...action.target, focus: true });
        return OK;

      case 'media':
        await ctx.backend.media(action.key);
        return OK;

      case 'delay':
        await sleep(Math.max(0, Math.min(action.ms, 60_000)));
        return OK;

      case 'macro': {
        for (const [i, step] of action.steps.entries()) {
          const res = await dispatch(ctx, step, depth + 1);
          if (!res.ok && !action.continueOnError) {
            return { ok: false, error: `step ${i + 1} (${step.type}): ${res.error}` };
          }
        }
        return OK;
      }

      case 'toggle': {
        const key = action.stateKey ?? 'toggle';
        const on = ctx.state.flip(key);
        const branch = on ? action.on : action.off;
        for (const step of branch) {
          const res = await dispatch(ctx, step, depth + 1);
          if (!res.ok) return res;
        }
        return OK;
      }

      case 'setState':
        ctx.state.setButton(action.buttonId, action.state);
        return OK;

      // Device-local actions: the phone handles these itself. Seeing one here
      // means an older client forwarded it, so accept and ignore.
      case 'switchPage':
      case 'switchProfile':
      case 'switchHost':
        log.debug(`ignoring device-local action "${action.type}"`);
        return OK;

      default: {
        const unknown = action as { type?: string };
        return fail(`unsupported action type "${unknown.type ?? 'undefined'}"`);
      }
    }
  } catch (err) {
    log.warn(`action ${action.type} failed:`, err);
    return fail(err);
  }
}
