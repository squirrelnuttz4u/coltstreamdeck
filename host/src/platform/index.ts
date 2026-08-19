import type { WindowTarget } from '../protocol.js';
import type { Chord, MediaKey } from './keys.js';

/**
 * Everything the action layer needs from the operating system.
 * One implementation per platform; none of them require a native npm module.
 */
export interface InputBackend {
  readonly name: string;
  /** Warm up any helper processes. Safe to call more than once. */
  init(): Promise<void>;
  dispose(): Promise<void>;

  /** Press a sequence of chords in order. */
  hotkey(chords: Chord[], opts?: { repeat?: number; delayMs?: number }): Promise<void>;
  /** Synthesise per-character keystrokes. Slow for long text - prefer paste. */
  typeText(text: string): Promise<void>;
  setClipboard(text: string): Promise<void>;
  getClipboard(): Promise<string>;
  media(key: MediaKey): Promise<void>;
  /** Bring a window to the front. Returns false when nothing matched. */
  focus(target: WindowTarget): Promise<boolean>;
  openUrl(url: string): Promise<void>;
  openApp(app: string, args: string[]): Promise<void>;
  /** Title of the frontmost window, for diagnostics. Empty string when unknown. */
  foregroundTitle(): Promise<string>;
}

export async function createBackend(): Promise<InputBackend> {
  if (process.platform === 'darwin') {
    const { MacBackend } = await import('./macos.js');
    return new MacBackend();
  }
  if (process.platform === 'win32') {
    const { WindowsBackend } = await import('./windows.js');
    return new WindowsBackend();
  }
  const { LinuxBackend } = await import('./linux.js');
  return new LinuxBackend();
}

/** The modifier+key paste chord for this platform. */
export function pasteChord(): Chord {
  return process.platform === 'darwin' ? { mods: ['cmd'], key: 'v' } : { mods: ['ctrl'], key: 'v' };
}
