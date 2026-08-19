import { createLogger } from '../logger.js';
import type { WindowTarget } from '../protocol.js';
import { run, which } from '../util/exec.js';
import type { InputBackend } from './index.js';
import type { Chord, MediaKey } from './keys.js';

const log = createLogger('linux');

const XDO_KEY: Record<string, string> = {
  escape: 'Escape',
  enter: 'Return',
  tab: 'Tab',
  space: 'space',
  backspace: 'BackSpace',
  delete: 'Delete',
  insert: 'Insert',
  up: 'Up',
  down: 'Down',
  left: 'Left',
  right: 'Right',
  pageup: 'Page_Up',
  pagedown: 'Page_Down',
  home: 'Home',
  end: 'End',
  capslock: 'Caps_Lock',
};

const XDO_MOD: Record<string, string> = { cmd: 'super', ctrl: 'ctrl', alt: 'alt', shift: 'shift' };

const XDO_MEDIA: Record<MediaKey, string> = {
  playpause: 'XF86AudioPlay',
  next: 'XF86AudioNext',
  prev: 'XF86AudioPrev',
  volup: 'XF86AudioRaiseVolume',
  voldown: 'XF86AudioLowerVolume',
  mute: 'XF86AudioMute',
};

/**
 * Linux backend, provided so the daemon is developable on a Linux box.
 * Requires xdotool (X11) and xclip/xsel for the clipboard; Wayland is not
 * supported for synthetic input.
 */
export class LinuxBackend implements InputBackend {
  readonly name = 'linux';
  private xdotool: string | null = null;
  private clipTool: { set: string[]; get: string[] } | null = null;

  async init(): Promise<void> {
    this.xdotool = await which('xdotool');
    if (!this.xdotool) {
      log.warn('xdotool not found - hotkey and text actions will fail on this host');
    }
    if (await which('xclip')) {
      this.clipTool = { set: ['xclip', '-selection', 'clipboard'], get: ['xclip', '-selection', 'clipboard', '-o'] };
    } else if (await which('xsel')) {
      this.clipTool = { set: ['xsel', '--clipboard', '--input'], get: ['xsel', '--clipboard', '--output'] };
    } else {
      log.warn('neither xclip nor xsel found - paste-mode text actions will fail');
    }
  }

  async dispose(): Promise<void> {
    /* nothing to tear down */
  }

  private async xdo(args: string[], timeoutMs = 8000): Promise<string> {
    if (!this.xdotool) throw new Error('xdotool is not installed');
    const res = await run(this.xdotool, args, { timeoutMs });
    if (res.code !== 0) throw new Error(`xdotool ${args[0]} failed: ${res.stderr.trim()}`);
    return res.stdout;
  }

  async hotkey(chords: Chord[], opts: { repeat?: number; delayMs?: number } = {}): Promise<void> {
    const repeat = Math.max(1, opts.repeat ?? 1);
    const combos = chords.map((c) => {
      const key = XDO_KEY[c.key] ?? c.key;
      return [...c.mods.map((m) => XDO_MOD[m] ?? m), key].join('+');
    });
    for (let i = 0; i < repeat; i++) {
      await this.xdo(['key', '--clearmodifiers', '--delay', String(opts.delayMs ?? 12), ...combos]);
    }
  }

  async typeText(text: string): Promise<void> {
    await this.xdo(['type', '--clearmodifiers', '--delay', '6', '--', text], 60_000);
  }

  async setClipboard(text: string): Promise<void> {
    if (!this.clipTool) throw new Error('no clipboard tool available');
    const [cmd, ...args] = this.clipTool.set;
    const res = await run(cmd as string, args, { input: text, timeoutMs: 5000 });
    if (res.code !== 0) throw new Error(`clipboard write failed: ${res.stderr.trim()}`);
  }

  async getClipboard(): Promise<string> {
    if (!this.clipTool) throw new Error('no clipboard tool available');
    const [cmd, ...args] = this.clipTool.get;
    const res = await run(cmd as string, args, { timeoutMs: 5000 });
    return res.code === 0 ? res.stdout : '';
  }

  async media(key: MediaKey): Promise<void> {
    await this.xdo(['key', XDO_MEDIA[key]]);
  }

  async focus(target: WindowTarget): Promise<boolean> {
    const needle = target.match ?? target.app;
    if (!needle) return false;
    try {
      const out = await this.xdo(['search', '--name', needle]);
      const id = out.split(/\r?\n/).map((s) => s.trim()).filter(Boolean)[0];
      if (!id) return false;
      await this.xdo(['windowactivate', '--sync', id]);
      return true;
    } catch {
      return false;
    }
  }

  async openUrl(url: string): Promise<void> {
    const res = await run('xdg-open', [url], { timeoutMs: 8000 });
    if (res.code !== 0) throw new Error(`xdg-open failed: ${res.stderr.trim()}`);
  }

  async openApp(app: string, args: string[]): Promise<void> {
    const res = await run(app, args, { timeoutMs: 8000 });
    if (res.code !== 0) throw new Error(`${app} failed: ${res.stderr.trim()}`);
  }

  async foregroundTitle(): Promise<string> {
    try {
      return (await this.xdo(['getactivewindow', 'getwindowname'])).trim();
    } catch {
      return '';
    }
  }
}
