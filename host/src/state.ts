import { EventEmitter } from 'node:events';
import type { ButtonState } from './protocol.js';

/**
 * Live button/host state, coalesced into batched patches so a burst of updates
 * (a tool call storm, a progress spinner) costs one frame instead of twenty.
 */
export class StateStore extends EventEmitter {
  private buttons = new Map<string, ButtonState>();
  private host: Record<string, string | number | boolean | null> = {};
  private toggles = new Map<string, boolean>();

  private dirtyButtons = new Set<string>();
  private dirtyHost = false;
  private flushTimer: NodeJS.Timeout | null = null;

  constructor(private readonly flushMs = 40) {
    super();
  }

  snapshot(): { buttons: Record<string, ButtonState>; host: Record<string, string | number | boolean | null> } {
    return { buttons: Object.fromEntries(this.buttons), host: { ...this.host } };
  }

  getButton(id: string): ButtonState | undefined {
    return this.buttons.get(id);
  }

  setButton(id: string, patch: Partial<ButtonState>): void {
    const next = { ...(this.buttons.get(id) ?? {}), ...patch };
    for (const [k, v] of Object.entries(patch)) {
      if (v === null) delete (next as Record<string, unknown>)[k];
    }
    this.buttons.set(id, next);
    this.dirtyButtons.add(id);
    this.schedule();
  }

  clearButton(id: string): void {
    if (!this.buttons.delete(id)) return;
    this.buttons.set(id, {});
    this.dirtyButtons.add(id);
    this.schedule();
  }

  setHost(patch: Record<string, string | number | boolean | null>): void {
    let changed = false;
    for (const [k, v] of Object.entries(patch)) {
      if (this.host[k] !== v) {
        this.host[k] = v;
        changed = true;
      }
    }
    if (!changed) return;
    this.dirtyHost = true;
    this.schedule();
  }

  /** Flip and return the new value for a named toggle. */
  flip(key: string): boolean {
    const next = !(this.toggles.get(key) ?? false);
    this.toggles.set(key, next);
    return next;
  }

  toggleValue(key: string): boolean {
    return this.toggles.get(key) ?? false;
  }

  private schedule(): void {
    if (this.flushTimer) return;
    this.flushTimer = setTimeout(() => {
      this.flushTimer = null;
      this.flush();
    }, this.flushMs);
    this.flushTimer.unref?.();
  }

  private flush(): void {
    if (this.dirtyButtons.size === 0 && !this.dirtyHost) return;
    const buttons: Record<string, ButtonState> = {};
    for (const id of this.dirtyButtons) buttons[id] = this.buttons.get(id) ?? {};
    const patch: { buttons?: Record<string, ButtonState>; host?: Record<string, string | number | boolean | null> } = {};
    if (this.dirtyButtons.size > 0) patch.buttons = buttons;
    if (this.dirtyHost) patch.host = { ...this.host };
    this.dirtyButtons.clear();
    this.dirtyHost = false;
    this.emit('patch', patch);
  }
}
