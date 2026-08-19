import { createLogger } from '../logger.js';
import type { WindowTarget } from '../protocol.js';
import { run } from '../util/exec.js';
import type { InputBackend } from './index.js';
import { MAC_KEY_CODES, MAC_MEDIA_NX, SPECIAL_KEYS, type Chord, type MediaKey } from './keys.js';

const log = createLogger('macos');

/** Escape a string for embedding in an AppleScript double-quoted literal. */
function asStr(s: string): string {
  return '"' + s.replace(/\\/g, '\\\\').replace(/"/g, '\\"') + '"';
}

function modifierClause(chord: Chord): string {
  if (chord.mods.length === 0) return '';
  const names: string[] = [];
  for (const m of chord.mods) {
    if (m === 'cmd') names.push('command down');
    else if (m === 'ctrl') names.push('control down');
    else if (m === 'alt') names.push('option down');
    else if (m === 'shift') names.push('shift down');
  }
  return ` using {${names.join(', ')}}`;
}

/**
 * macOS backend.
 *
 * Uses AppleScript (`osascript`) for key synthesis and window activation, which
 * needs Accessibility permission for whichever app hosts the daemon (Terminal,
 * iTerm, or node itself). Clipboard goes through pbcopy/pbpaste.
 */
export class MacBackend implements InputBackend {
  readonly name = 'macos';
  private warnedAccessibility = false;

  async init(): Promise<void> {
    // Probe once so the Accessibility prompt appears at startup rather than on
    // the user's first button press.
    const res = await run('osascript', ['-e', 'tell application "System Events" to return name of first process'], {
      timeoutMs: 8000,
    });
    if (res.code !== 0) {
      log.warn(
        'System Events probe failed. Grant Accessibility permission to your terminal in ' +
          'System Settings > Privacy & Security > Accessibility. Details:',
        res.stderr.trim(),
      );
    }
  }

  async dispose(): Promise<void> {
    /* nothing to tear down */
  }

  private async osa(script: string, timeoutMs = 8000): Promise<string> {
    const res = await run('osascript', ['-e', script], { timeoutMs });
    if (res.code !== 0) {
      const msg = res.stderr.trim() || `osascript exited ${res.code}`;
      if (/not allowed assistive|osascript is not allowed/i.test(msg) && !this.warnedAccessibility) {
        this.warnedAccessibility = true;
        log.error(
          'Accessibility permission is missing. Add your terminal app under ' +
            'System Settings > Privacy & Security > Accessibility and restart the daemon.',
        );
      }
      throw new Error(msg);
    }
    return res.stdout.trim();
  }

  async hotkey(chords: Chord[], opts: { repeat?: number; delayMs?: number } = {}): Promise<void> {
    const repeat = Math.max(1, opts.repeat ?? 1);
    const lines: string[] = ['tell application "System Events"'];
    for (let r = 0; r < repeat; r++) {
      for (const chord of chords) {
        const mods = modifierClause(chord);
        const code = MAC_KEY_CODES[chord.key];
        if (code !== undefined) {
          lines.push(`  key code ${code}${mods}`);
        } else if (chord.key.length === 1) {
          lines.push(`  keystroke ${asStr(chord.key)}${mods}`);
        } else if (SPECIAL_KEYS.has(chord.key)) {
          throw new Error(`no macOS key code for "${chord.key}"`);
        } else {
          throw new Error(`unsupported key "${chord.key}"`);
        }
        if (opts.delayMs && opts.delayMs > 0) lines.push(`  delay ${(opts.delayMs / 1000).toFixed(3)}`);
      }
    }
    lines.push('end tell');
    await this.osa(lines.join('\n'));
  }

  async typeText(text: string): Promise<void> {
    // `keystroke` handles newlines poorly, so drive them as explicit returns.
    const segments = text.split('\n');
    const lines: string[] = ['tell application "System Events"'];
    segments.forEach((seg, i) => {
      if (seg.length > 0) lines.push(`  keystroke ${asStr(seg)}`);
      if (i < segments.length - 1) lines.push('  key code 36');
    });
    lines.push('end tell');
    await this.osa(lines.join('\n'), 30_000);
  }

  async setClipboard(text: string): Promise<void> {
    const res = await run('pbcopy', [], { input: text, timeoutMs: 5000 });
    if (res.code !== 0) throw new Error(`pbcopy failed: ${res.stderr.trim()}`);
  }

  async getClipboard(): Promise<string> {
    const res = await run('pbpaste', [], { timeoutMs: 5000 });
    if (res.code !== 0) throw new Error(`pbpaste failed: ${res.stderr.trim()}`);
    return res.stdout;
  }

  async media(key: MediaKey): Promise<void> {
    // Volume is simpler and more reliable through AppleScript's own settings.
    if (key === 'volup' || key === 'voldown') {
      const delta = key === 'volup' ? 6 : -6;
      await this.osa(`set volume output volume (output volume of (get volume settings) + ${delta})`);
      return;
    }
    if (key === 'mute') {
      await this.osa('set volume output muted not (output muted of (get volume settings))');
      return;
    }
    const nx = MAC_MEDIA_NX[key];
    // NX system-defined events are not reachable from AppleScript; fall back to
    // driving the frontmost media app via its own key equivalents.
    const map: Record<string, string> = { playpause: '16', next: '17', prev: '18' };
    void nx;
    await this.osa(
      `tell application "System Events" to key code ${map[key] ?? '16'}`,
    ).catch(() => {
      log.warn(`media key "${key}" is not supported without a helper binary on macOS`);
    });
  }

  async focus(target: WindowTarget): Promise<boolean> {
    if (target.app) {
      try {
        await this.osa(`tell application ${asStr(target.app)} to activate`);
        return true;
      } catch (err) {
        log.debug(`activate by app name failed for ${target.app}:`, err);
      }
    }
    const needle = target.match ?? target.app;
    if (!needle) return false;
    const script = [
      'tell application "System Events"',
      `  set matches to (every process whose name contains ${asStr(needle)})`,
      '  if (count of matches) is 0 then return "none"',
      '  set frontmost of item 1 of matches to true',
      '  return name of item 1 of matches',
      'end tell',
    ].join('\n');
    const out = await this.osa(script);
    return out !== 'none';
  }

  async openUrl(url: string): Promise<void> {
    const res = await run('open', [url], { timeoutMs: 8000 });
    if (res.code !== 0) throw new Error(`open failed: ${res.stderr.trim()}`);
  }

  async openApp(app: string, args: string[]): Promise<void> {
    const argv = args.length > 0 ? ['-a', app, '--args', ...args] : ['-a', app];
    const res = await run('open', argv, { timeoutMs: 8000 });
    if (res.code !== 0) throw new Error(`open -a ${app} failed: ${res.stderr.trim()}`);
  }

  async foregroundTitle(): Promise<string> {
    try {
      return await this.osa(
        'tell application "System Events" to return name of first application process whose frontmost is true',
      );
    } catch {
      return '';
    }
  }
}
