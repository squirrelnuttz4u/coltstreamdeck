import { EventEmitter } from 'node:events';
import { existsSync } from 'node:fs';
import { homedir } from 'node:os';
import { join } from 'node:path';
import { createLogger } from './logger.js';
import { run, which } from './util/exec.js';

const log = createLogger('adb');

export interface AdbDevice {
  serial: string;
  state: 'device' | 'unauthorized' | 'offline' | 'no permissions' | string;
  model?: string;
  product?: string;
}

/** Places adb usually lands when installed through Android Studio or a package manager. */
function candidatePaths(): string[] {
  const home = homedir();
  const out: string[] = [];
  const sdkRoots = [
    process.env.ANDROID_HOME,
    process.env.ANDROID_SDK_ROOT,
    process.platform === 'darwin' ? join(home, 'Library', 'Android', 'sdk') : null,
    process.platform === 'win32' ? join(process.env.LOCALAPPDATA ?? join(home, 'AppData', 'Local'), 'Android', 'Sdk') : null,
    process.platform === 'linux' ? join(home, 'Android', 'Sdk') : null,
  ].filter((p): p is string => typeof p === 'string' && p.length > 0);

  const exe = process.platform === 'win32' ? 'adb.exe' : 'adb';
  for (const root of sdkRoots) out.push(join(root, 'platform-tools', exe));

  if (process.platform === 'darwin') {
    out.push('/opt/homebrew/bin/adb', '/usr/local/bin/adb');
  }
  if (process.platform === 'win32') {
    out.push(
      join(process.env.ProgramFiles ?? 'C:\\Program Files', 'platform-tools', 'adb.exe'),
      'C:\\platform-tools\\adb.exe',
    );
  }
  if (process.platform === 'linux') {
    out.push('/usr/bin/adb', '/usr/local/bin/adb');
  }
  return out;
}

export async function findAdb(explicit: string | null): Promise<string | null> {
  if (explicit) return existsSync(explicit) ? explicit : null;
  const onPath = await which('adb');
  if (onPath) return onPath;
  for (const p of candidatePaths()) {
    if (existsSync(p)) return p;
  }
  return null;
}

export interface AdbManagerOptions {
  /** Explicit adb path, or null to auto-detect. */
  path: string | null;
  /** Host port to expose on the phone as 127.0.0.1:<port>. */
  port: number;
  pollMs: number;
}

/**
 * Watches `adb devices` and keeps a reverse port forward installed on every
 * connected phone, so the app can always reach the daemon at 127.0.0.1:<port>
 * over the USB cable with no IP addresses or Wi-Fi involved.
 *
 * Events:
 *   'attach'  (device)            phone appeared and the forward is installed
 *   'detach'  (serial)            phone went away
 *   'devices' (devices[])         full list after every poll
 *   'status'  (text)              human-readable state for the console/UI
 */
export class AdbManager extends EventEmitter {
  private adbPath: string | null = null;
  private timer: NodeJS.Timeout | null = null;
  private known = new Map<string, AdbDevice>();
  private forwarded = new Set<string>();
  private stopped = false;

  constructor(private readonly opts: AdbManagerOptions) {
    super();
  }

  get available(): boolean {
    return this.adbPath !== null;
  }

  get binary(): string | null {
    return this.adbPath;
  }

  get devices(): AdbDevice[] {
    return [...this.known.values()];
  }

  async start(): Promise<void> {
    this.adbPath = await findAdb(this.opts.path);
    if (!this.adbPath) {
      log.warn(
        'adb not found. USB mode is unavailable until Android platform-tools is installed ' +
          'and on PATH (or config.adb.path is set). LAN mode still works.',
      );
      this.emit('status', 'adb not found');
      return;
    }
    log.info(`using adb at ${this.adbPath}`);
    await this.poll();
    this.timer = setInterval(() => {
      void this.poll();
    }, Math.max(500, this.opts.pollMs));
    this.timer.unref?.();
  }

  async stop(): Promise<void> {
    this.stopped = true;
    if (this.timer) clearInterval(this.timer);
    this.timer = null;
    // Leave forwards in place on shutdown: adb drops them when the device
    // disconnects anyway, and removing them can hang if the cable was pulled.
  }

  private async adb(args: string[], timeoutMs = 8000) {
    if (!this.adbPath) throw new Error('adb unavailable');
    return run(this.adbPath, args, { timeoutMs });
  }

  private async poll(): Promise<void> {
    if (this.stopped || !this.adbPath) return;
    let listed: AdbDevice[];
    try {
      listed = await this.list();
    } catch (err) {
      log.debug('adb devices failed:', err);
      return;
    }

    const seen = new Set<string>();
    for (const dev of listed) {
      seen.add(dev.serial);
      const prev = this.known.get(dev.serial);
      this.known.set(dev.serial, dev);

      if (dev.state === 'unauthorized') {
        if (prev?.state !== 'unauthorized') {
          log.warn(`${dev.serial} is unauthorized - accept the "Allow USB debugging" prompt on the phone`);
          this.emit('status', `${dev.serial}: unauthorized`);
        }
        continue;
      }
      if (dev.state !== 'device') continue;

      if (!this.forwarded.has(dev.serial) || !(await this.hasReverse(dev.serial))) {
        const ok = await this.installReverse(dev.serial);
        if (ok) {
          this.forwarded.add(dev.serial);
          log.info(`reverse tcp:${this.opts.port} installed on ${dev.model ?? dev.serial}`);
          this.emit('attach', dev);
          this.emit('status', `${dev.model ?? dev.serial}: ready on 127.0.0.1:${this.opts.port}`);
        }
      }
    }

    for (const serial of [...this.known.keys()]) {
      if (!seen.has(serial)) {
        this.known.delete(serial);
        this.forwarded.delete(serial);
        log.info(`${serial} disconnected`);
        this.emit('detach', serial);
      }
    }
    this.emit('devices', this.devices);
  }

  private async list(): Promise<AdbDevice[]> {
    const res = await this.adb(['devices', '-l']);
    if (res.code !== 0) throw new Error(res.stderr.trim() || `adb devices exited ${res.code}`);
    const out: AdbDevice[] = [];
    for (const line of res.stdout.split(/\r?\n/).slice(1)) {
      const trimmed = line.trim();
      if (!trimmed || trimmed.startsWith('*')) continue;
      const parts = trimmed.split(/\s+/);
      const serial = parts[0];
      const state = parts[1];
      if (!serial || !state) continue;
      const device: AdbDevice = { serial, state };
      for (const kv of parts.slice(2)) {
        const [k, v] = kv.split(':');
        if (k === 'model' && v) device.model = v.replace(/_/g, ' ');
        if (k === 'product' && v) device.product = v;
      }
      out.push(device);
    }
    return out;
  }

  private async hasReverse(serial: string): Promise<boolean> {
    try {
      const res = await this.adb(['-s', serial, 'reverse', '--list']);
      if (res.code !== 0) return false;
      return res.stdout.includes(`tcp:${this.opts.port} tcp:${this.opts.port}`);
    } catch {
      return false;
    }
  }

  private async installReverse(serial: string): Promise<boolean> {
    try {
      const res = await this.adb([
        '-s',
        serial,
        'reverse',
        `tcp:${this.opts.port}`,
        `tcp:${this.opts.port}`,
      ]);
      if (res.code !== 0) {
        log.warn(`adb reverse failed on ${serial}: ${res.stderr.trim() || res.stdout.trim()}`);
        return false;
      }
      return true;
    } catch (err) {
      log.warn(`adb reverse threw on ${serial}:`, err);
      return false;
    }
  }

  /**
   * Package ids the deck app can be installed under. The debug build carries
   * an `.debug` applicationIdSuffix, and that is the one people install first,
   * so it is tried before the release id.
   */
  static readonly PACKAGES = ['com.coltstreamdeck.deck.debug', 'com.coltstreamdeck.deck'] as const;

  /** Package ids actually present on the device, in PACKAGES order. */
  async installedPackages(serial?: string): Promise<string[]> {
    const target = serial ?? this.devices.find((d) => d.state === 'device')?.serial;
    if (!target) return [];
    const res = await this.adb(['-s', target, 'shell', 'pm', 'list', 'packages']);
    if (res.code !== 0) return [];
    return AdbManager.PACKAGES.filter((p) => res.stdout.includes(`package:${p}`));
  }

  /**
   * Launch the deck app on a connected phone (used by `coltdeck launch`).
   * Returns the package that was started, or null when nothing could be.
   */
  async launchApp(serial?: string): Promise<string | null> {
    const target = serial ?? this.devices.find((d) => d.state === 'device')?.serial;
    if (!target) return null;

    const installed = await this.installedPackages(target);
    if (installed.length === 0) {
      log.warn(`neither ${AdbManager.PACKAGES.join(' nor ')} is installed on ${target}`);
      return null;
    }

    for (const pkg of installed) {
      const res = await this.adb([
        '-s',
        target,
        'shell',
        'monkey',
        '-p',
        pkg,
        '-c',
        'android.intent.category.LAUNCHER',
        '1',
      ]);
      // monkey exits 0 even when it injects nothing, so check what it reported.
      if (res.code === 0 && !/No activities found/i.test(res.stdout + res.stderr)) {
        return pkg;
      }
    }
    return null;
  }
}
