import { createLogger } from '../logger.js';
import { pressHotkey, sendText } from '../actions/keyboard.js';
import type { ActionContext } from '../actions/types.js';
import type { ClaudeControl, ClaudeRoute, WindowTarget } from '../protocol.js';
import { sleep } from '../util/exec.js';
import { hasTarget, sendKeys, sendLiteral, tmuxAvailable } from './tmux.js';

const log = createLogger('claude');

/**
 * Each control maps to either raw key names (tmux spelling / hotkey spelling)
 * or a slash command typed into the composer.
 *
 * `accept` and `acceptAlways` drive the TUI's permission prompt. Prefer the
 * hook-backed remote permission flow (see hooks.ts) when it is enabled - these
 * only make sense while a prompt is actually on screen.
 */
interface ControlSpec {
  tmux?: string[];
  keys?: string;
  slash?: string;
  note?: string;
}

const CONTROLS: Record<ClaudeControl, ControlSpec> = {
  interrupt: { tmux: ['Escape'], keys: 'escape' },
  stop: { tmux: ['Escape', 'Escape'], keys: 'escape escape' },
  clear: { slash: '/clear' },
  compact: { slash: '/compact' },
  newline: { tmux: ['S-Enter'], keys: 'shift+enter' },
  submit: { tmux: ['Enter'], keys: 'enter' },
  accept: { tmux: ['Enter'], keys: 'enter', note: 'confirms the highlighted option' },
  acceptAlways: { tmux: ['2', 'Enter'], keys: '2 enter', note: 'selects "yes, and do not ask again"' },
  reject: { tmux: ['Escape'], keys: 'escape' },
  cycleMode: { tmux: ['BTab'], keys: 'shift+tab' },
  transcript: { tmux: ['C-r'], keys: 'ctrl+r' },
  todo: { slash: '/todos' },
  resume: { slash: '/resume' },
  model: { slash: '/model' },
  undo: { tmux: ['C-z'], keys: 'ctrl+z' },
  historyPrev: { tmux: ['Up'], keys: 'up' },
  historyNext: { tmux: ['Down'], keys: 'down' },
};

function terminalTarget(ctx: ActionContext): WindowTarget {
  const t = ctx.cfg.claude.terminal;
  return { app: t.app, match: t.match, focus: true };
}

/** Decide which delivery mechanism to use for this action. */
export async function resolveRoute(ctx: ActionContext, requested?: ClaudeRoute): Promise<'tmux' | 'keyboard' | 'headless'> {
  const want = requested && requested !== 'auto' ? requested : ctx.cfg.claude.route;
  if (want === 'tmux' || want === 'keyboard' || want === 'headless') {
    if (want !== 'tmux') return want;
    if (await tmuxAvailable()) return 'tmux';
    log.warn('tmux route requested but tmux is unavailable; falling back to keyboard');
    return 'keyboard';
  }
  // auto
  if ((await tmuxAvailable()) && (await hasTarget(ctx.cfg.claude.tmuxTarget))) return 'tmux';
  return 'keyboard';
}

/** Send a prompt into a live Claude Code session. */
export async function deliverPrompt(
  ctx: ActionContext,
  text: string,
  opts: { submit?: boolean; route?: ClaudeRoute; session?: string } = {},
): Promise<void> {
  const route = await resolveRoute(ctx, opts.route);
  const submit = opts.submit ?? true;

  if (route === 'tmux') {
    const target = opts.session ?? ctx.cfg.claude.tmuxTarget;
    if (!(await hasTarget(target))) {
      throw new Error(`tmux target "${target}" not found - start Claude Code with \`tmux new -s ${target} claude\``);
    }
    // Literal first, then Enter as a key, so newlines inside the prompt do not
    // submit early.
    await sendLiteral(target, text);
    if (submit) {
      await sleep(60);
      await sendKeys(target, ['Enter']);
    }
    return;
  }

  await sendText(ctx, text, { mode: 'paste', submit, target: terminalTarget(ctx) });
}

export async function deliverSlash(
  ctx: ActionContext,
  command: string,
  args: string | undefined,
  opts: { submit?: boolean; route?: ClaudeRoute; session?: string } = {},
): Promise<void> {
  const name = command.startsWith('/') ? command : `/${command}`;
  const line = args && args.trim() ? `${name} ${args.trim()}` : name;
  // Slash commands are short; type them rather than clobbering the clipboard.
  const route = await resolveRoute(ctx, opts.route);
  if (route === 'tmux') {
    const target = opts.session ?? ctx.cfg.claude.tmuxTarget;
    await sendLiteral(target, line);
    if (opts.submit ?? true) {
      await sleep(60);
      await sendKeys(target, ['Enter']);
    }
    return;
  }
  await sendText(ctx, line, { mode: 'type', submit: opts.submit ?? true, target: terminalTarget(ctx) });
}

export async function deliverControl(
  ctx: ActionContext,
  control: ClaudeControl,
  opts: { route?: ClaudeRoute; session?: string } = {},
): Promise<void> {
  const spec = CONTROLS[control];
  if (!spec) throw new Error(`unknown control "${control}"`);

  if (spec.slash) {
    await deliverSlash(ctx, spec.slash, undefined, { submit: true, route: opts.route, session: opts.session });
    return;
  }

  const route = await resolveRoute(ctx, opts.route);
  if (route === 'tmux') {
    const target = opts.session ?? ctx.cfg.claude.tmuxTarget;
    await sendKeys(target, spec.tmux ?? []);
    return;
  }
  if (!spec.keys) throw new Error(`control "${control}" has no keyboard mapping`);
  await pressHotkey(ctx, spec.keys, { target: terminalTarget(ctx) });
}

/** Raw tmux escape hatch exposed as its own action type. */
export async function rawTmux(
  ctx: ActionContext,
  opts: { session?: string; keys?: string[]; literal?: string; enter?: boolean },
): Promise<void> {
  const target = opts.session ?? ctx.cfg.claude.tmuxTarget;
  if (opts.literal) await sendLiteral(target, opts.literal);
  if (opts.keys?.length) await sendKeys(target, opts.keys);
  if (opts.enter) await sendKeys(target, ['Enter']);
}

export { CONTROLS as CLAUDE_CONTROLS };
