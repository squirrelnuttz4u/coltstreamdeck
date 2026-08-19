import { pasteChord } from '../platform/index.js';
import { parseSequence } from '../platform/keys.js';
import type { WindowTarget } from '../protocol.js';
import { sleep } from '../util/exec.js';
import type { ActionContext } from './types.js';

/** Focus a window if the action asked for one, then let the UI settle. */
export async function focusIfNeeded(ctx: ActionContext, target?: WindowTarget): Promise<void> {
  if (!target) return;
  const shouldFocus = target.focus ?? Boolean(target.app || target.match);
  if (!shouldFocus) return;
  const ok = await ctx.backend.focus(target);
  if (!ok) {
    throw new Error(`no window matched ${target.app ?? target.match ?? '(unspecified)'}`);
  }
  if (ctx.cfg.focusSettleMs > 0) await sleep(ctx.cfg.focusSettleMs);
}

export async function pressHotkey(
  ctx: ActionContext,
  keys: string,
  opts: { repeat?: number; delayMs?: number; target?: WindowTarget } = {},
): Promise<void> {
  await focusIfNeeded(ctx, opts.target);
  const chords = parseSequence(keys);
  if (chords.length === 0) throw new Error(`empty hotkey: "${keys}"`);
  await ctx.backend.hotkey(chords, { repeat: opts.repeat ?? 1, delayMs: opts.delayMs ?? 0 });
}

/**
 * Deliver literal text.
 *
 * `paste` round-trips through the clipboard and is what you want for prompts:
 * it is one keystroke regardless of length, and it survives IME/layout quirks.
 * The previous clipboard contents are restored afterwards.
 */
export async function sendText(
  ctx: ActionContext,
  text: string,
  opts: { mode?: 'paste' | 'type'; submit?: boolean; target?: WindowTarget } = {},
): Promise<void> {
  await focusIfNeeded(ctx, opts.target);

  const mode = opts.mode ?? (text.length > 24 || text.includes('\n') ? 'paste' : 'type');

  if (mode === 'paste') {
    let previous: string | null = null;
    try {
      previous = await ctx.backend.getClipboard();
    } catch {
      previous = null; // Not fatal - we just will not restore it.
    }
    await ctx.backend.setClipboard(text);
    // Give the clipboard owner a moment to publish before the paste keystroke.
    await sleep(60);
    await ctx.backend.hotkey([pasteChord()]);
    if (previous !== null) {
      await sleep(180);
      await ctx.backend.setClipboard(previous).catch(() => undefined);
    }
  } else {
    await ctx.backend.typeText(text);
  }

  if (opts.submit) {
    await sleep(90);
    await ctx.backend.hotkey([{ mods: [], key: 'enter' }]);
  }
}
