import { spawn, type ChildProcessWithoutNullStreams } from 'node:child_process';
import { createInterface, type Interface } from 'node:readline';
import { dirname, join } from 'node:path';
import { fileURLToPath } from 'node:url';
import { createLogger } from '../logger.js';
import type { WindowTarget } from '../protocol.js';
import { run } from '../util/exec.js';
import type { InputBackend } from './index.js';
import { WIN_MEDIA_VK, WIN_MOD_VK, WIN_VK, type Chord, type MediaKey } from './keys.js';

const log = createLogger('windows');

const HERE = dirname(fileURLToPath(import.meta.url));
/** dist/platform/windows.js -> ../../scripts/win-input-agent.ps1 */
const AGENT_SCRIPT = join(HERE, '..', '..', 'scripts', 'win-input-agent.ps1');

interface Pending {
  resolve: (value: unknown) => void;
  reject: (err: Error) => void;
  timer: NodeJS.Timeout;
}

/** Map a canonical key name to a Windows virtual key code. */
function vkFor(key: string): number {
  const named = WIN_VK[key];
  if (named !== undefined) return named;
  if (key.length !== 1) throw new Error(`unsupported key "${key}"`);
  const ch = key.toUpperCase();
  const code = ch.charCodeAt(0);
  if ((code >= 0x30 && code <= 0x39) || (code >= 0x41 && code <= 0x5a)) return code;
  // OEM keys on a US layout.
  const oem: Record<string, number> = {
    ';': 0xba, ':': 0xba,
    '=': 0xbb, '+': 0xbb,
    ',': 0xbc, '<': 0xbc,
    '-': 0xbd, '_': 0xbd,
    '.': 0xbe, '>': 0xbe,
    '/': 0xbf, '?': 0xbf,
    '`': 0xc0, '~': 0xc0,
    '[': 0xdb, '{': 0xdb,
    '\\': 0xdc, '|': 0xdc,
    ']': 0xdd, '}': 0xdd,
    "'": 0xde, '"': 0xde,
  };
  const v = oem[key];
  if (v !== undefined) return v;
  throw new Error(`no Windows virtual key for "${key}"`);
}

/**
 * Windows backend.
 *
 * Drives a single long-lived PowerShell helper (scripts/win-input-agent.ps1)
 * that owns a SendInput-based C# type. Add-Type compiles once at startup, so a
 * button press costs a JSON round trip over a pipe rather than ~300ms of
 * PowerShell warm-up.
 */
export class WindowsBackend implements InputBackend {
  readonly name = 'windows';

  private proc: ChildProcessWithoutNullStreams | null = null;
  private rl: Interface | null = null;
  private pending = new Map<number, Pending>();
  private nextId = 1;
  private ready: Promise<void> | null = null;
  private shuttingDown = false;

  async init(): Promise<void> {
    if (this.ready) return this.ready;
    this.ready = this.spawnAgent();
    return this.ready;
  }

  private spawnAgent(): Promise<void> {
    return new Promise((resolve, reject) => {
      const exe = process.env.COLTDECK_POWERSHELL ?? 'powershell.exe';
      const child = spawn(
        exe,
        ['-NoProfile', '-NonInteractive', '-ExecutionPolicy', 'Bypass', '-File', AGENT_SCRIPT],
        { windowsHide: true, stdio: ['pipe', 'pipe', 'pipe'] },
      ) as ChildProcessWithoutNullStreams;

      this.proc = child;
      child.stdout.setEncoding('utf8');
      child.stderr.setEncoding('utf8');

      const startTimer = setTimeout(() => {
        reject(new Error('win-input-agent did not report ready within 20s'));
      }, 20_000);

      this.rl = createInterface({ input: child.stdout });
      this.rl.on('line', (line) => {
        const trimmed = line.trim();
        if (!trimmed) return;
        let msg: { id?: number; ok?: boolean; value?: unknown; error?: string };
        try {
          msg = JSON.parse(trimmed) as typeof msg;
        } catch {
          log.debug('agent noise:', trimmed);
          return;
        }
        if (msg.id === 0 && msg.value === 'ready') {
          clearTimeout(startTimer);
          log.info('input agent ready');
          resolve();
          return;
        }
        const p = msg.id !== undefined ? this.pending.get(msg.id) : undefined;
        if (!p || msg.id === undefined) return;
        clearTimeout(p.timer);
        this.pending.delete(msg.id);
        if (msg.ok) p.resolve(msg.value);
        else p.reject(new Error(msg.error ?? 'input agent error'));
      });

      child.stderr.on('data', (d: string) => {
        const text = d.trim();
        if (text) log.warn('agent stderr:', text);
      });

      child.on('error', (err) => {
        clearTimeout(startTimer);
        reject(err);
      });

      child.on('exit', (code) => {
        clearTimeout(startTimer);
        for (const [, p] of this.pending) {
          clearTimeout(p.timer);
          p.reject(new Error('input agent exited'));
        }
        this.pending.clear();
        this.proc = null;
        this.ready = null;
        if (!this.shuttingDown) {
          log.warn(`input agent exited (${code}); it will restart on the next action`);
        }
      });
    });
  }

  private async send(op: string, args: Record<string, unknown> = {}, timeoutMs = 15_000): Promise<unknown> {
    await this.init();
    const proc = this.proc;
    if (!proc) throw new Error('input agent unavailable');
    const id = this.nextId++;
    const payload = JSON.stringify({ id, op, ...args });
    return new Promise((resolve, reject) => {
      const timer = setTimeout(() => {
        this.pending.delete(id);
        reject(new Error(`input agent timed out on "${op}"`));
      }, timeoutMs);
      this.pending.set(id, { resolve, reject, timer });
      proc.stdin.write(payload + '\n', (err) => {
        if (err) {
          clearTimeout(timer);
          this.pending.delete(id);
          reject(err);
        }
      });
    });
  }

  async dispose(): Promise<void> {
    this.shuttingDown = true;
    this.rl?.close();
    this.proc?.stdin.end();
    this.proc?.kill();
    this.proc = null;
    this.ready = null;
  }

  async hotkey(chords: Chord[], opts: { repeat?: number; delayMs?: number } = {}): Promise<void> {
    const encoded = chords.map((c) => ({
      mods: c.mods.map((m) => WIN_MOD_VK[m]),
      key: vkFor(c.key),
    }));
    await this.send('hotkey', { chords: encoded, repeat: opts.repeat ?? 1, delayMs: opts.delayMs ?? 0 });
  }

  async typeText(text: string): Promise<void> {
    await this.send('text', { text }, 60_000);
  }

  async setClipboard(text: string): Promise<void> {
    await this.send('clipSet', { text });
  }

  async getClipboard(): Promise<string> {
    const v = await this.send('clipGet');
    return typeof v === 'string' ? v : '';
  }

  async media(key: MediaKey): Promise<void> {
    await this.send('media', { vk: WIN_MEDIA_VK[key] });
  }

  async focus(target: WindowTarget): Promise<boolean> {
    if (target.app) {
      const byProc = await this.send('focusProcess', { process: target.app.replace(/\.exe$/i, '') });
      if (byProc === true) return true;
    }
    const needle = target.match ?? target.app;
    if (!needle) return false;
    return (await this.send('focus', { match: needle })) === true;
  }

  async openUrl(url: string): Promise<void> {
    const res = await run('cmd.exe', ['/c', 'start', '', url], { timeoutMs: 8000 });
    if (res.code !== 0) throw new Error(`start failed: ${res.stderr.trim()}`);
  }

  async openApp(app: string, args: string[]): Promise<void> {
    const res = await run('cmd.exe', ['/c', 'start', '', app, ...args], { timeoutMs: 8000 });
    if (res.code !== 0) throw new Error(`start ${app} failed: ${res.stderr.trim()}`);
  }

  async foregroundTitle(): Promise<string> {
    try {
      const v = await this.send('foreground');
      return typeof v === 'string' ? v : '';
    } catch {
      return '';
    }
  }
}
