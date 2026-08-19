#!/usr/bin/env node
import { AdbManager } from './adb.js';
import { configPath, loadConfig, profilesDir, saveConfig } from './config.js';
import { DiscoveryResponder, localAddresses } from './discovery.js';
import { installHooks, uninstallHooks } from './claude/install.js';
import { listSessions as listTmuxSessions, tmuxAvailable } from './claude/tmux.js';
import { createLogger, setLogLevel } from './logger.js';
import { createBackend } from './platform/index.js';
import { ProfileStore } from './profiles.js';
import { DeckServer, HOST_VERSION } from './server.js';
import { StateStore } from './state.js';

const log = createLogger('coltdeck');

function usage(): void {
  console.log(`coltdeck ${HOST_VERSION} - Colt Deck host daemon

Usage:
  coltdeck [start]              Run the daemon (default)
  coltdeck pair                 Print the pairing token and connection details
  coltdeck install-hooks [--project [dir]] [--events-only]
                                Wire Claude Code hooks into settings.json
  coltdeck uninstall-hooks [--project [dir]]
  coltdeck doctor               Check adb, tmux, claude and permissions
  coltdeck devices              List phones adb can see
  coltdeck launch               Start the deck app on the connected phone
  coltdeck config               Print the resolved configuration
  coltdeck rotate-token         Generate a new pairing token
  coltdeck --help

Options for start:
  --port <n>        Override the listening port (default from config)
  --lan             Bind 0.0.0.0 and answer LAN discovery, not just USB
  --verbose         Debug logging
`);
}

function argFlag(argv: string[], name: string): boolean {
  return argv.includes(`--${name}`);
}

function argValue(argv: string[], name: string): string | undefined {
  const i = argv.indexOf(`--${name}`);
  if (i === -1) return undefined;
  const next = argv[i + 1];
  return next && !next.startsWith('--') ? next : undefined;
}

async function cmdStart(argv: string[]): Promise<void> {
  const cfg = loadConfig();

  const portOverride = argValue(argv, 'port');
  if (portOverride && Number.isFinite(Number(portOverride))) cfg.port = Number(portOverride);
  if (argFlag(argv, 'lan')) {
    cfg.bind = '0.0.0.0';
    cfg.discovery = true;
  }
  if (argFlag(argv, 'verbose')) cfg.logLevel = 'debug';
  setLogLevel(cfg.logLevel);

  log.info(`coltdeck ${HOST_VERSION} on ${process.platform} (${cfg.hostName})`);

  const backend = await createBackend();
  await backend.init().catch((err) => log.warn('input backend init warning:', err));

  const state = new StateStore();
  const profiles = new ProfileStore();
  profiles.load();

  const server = new DeckServer({ cfg, backend, state, profiles });
  await server.listen();

  state.setHost({
    'host.name': cfg.hostName,
    'host.os': process.platform,
    'host.version': HOST_VERSION,
    'deck.count': 0,
  });

  const adb = new AdbManager({ path: cfg.adb.path, port: cfg.port, pollMs: cfg.adb.pollMs });
  if (cfg.adb.enabled) {
    adb.on('attach', (dev) => {
      state.setHost({ 'usb.device': dev.model ?? dev.serial, 'usb.connected': true });
    });
    adb.on('detach', () => {
      if (adb.devices.length === 0) state.setHost({ 'usb.connected': false, 'usb.device': null });
    });
    await adb.start();
  }

  const discovery = new DiscoveryResponder(cfg);
  discovery.start();

  printBanner(cfg.port, cfg.bind, cfg.token, cfg.discovery);

  let closing = false;
  const shutdown = async (signal: string) => {
    if (closing) return;
    closing = true;
    log.info(`${signal} received, shutting down`);
    discovery.stop();
    await adb.stop();
    await server.close();
    await backend.dispose();
    process.exit(0);
  };
  process.on('SIGINT', () => void shutdown('SIGINT'));
  process.on('SIGTERM', () => void shutdown('SIGTERM'));
  process.on('unhandledRejection', (err) => log.error('unhandled rejection:', err));
}

function printBanner(port: number, bind: string, token: string, lan: boolean): void {
  const lines = [
    '',
    '  Colt Deck host is running.',
    '',
    `  USB  (recommended): phone connects to  ws://127.0.0.1:${port}/deck`,
    '                      adb reverse is installed automatically on connect',
  ];
  if (lan) {
    const addrs = localAddresses();
    lines.push(`  LAN:                ${addrs.map((a) => `ws://${a}:${port}/deck`).join('  ') || '(no external IPv4)'}`);
  } else {
    lines.push(`  LAN:                off (bound to ${bind}); restart with --lan to enable`);
  }
  lines.push('', `  Pairing token:      ${token}`, '', '  Ctrl+C to stop.', '');
  console.log(lines.join('\n'));
}

/** Shared helper for the adb-only subcommands. */
async function withAdb<T>(fn: (adb: AdbManager, cfg: ReturnType<typeof loadConfig>) => Promise<T>): Promise<T> {
  const cfg = loadConfig();
  setLogLevel(cfg.logLevel);
  const adb = new AdbManager({ path: cfg.adb.path, port: cfg.port, pollMs: 999_999 });
  await adb.start();
  try {
    return await fn(adb, cfg);
  } finally {
    await adb.stop();
  }
}

async function cmdDevices(): Promise<void> {
  await withAdb(async (adb) => {
    if (!adb.available) {
      console.error('adb not found. Install Android platform-tools or set adb.path in config.json.');
      process.exitCode = 1;
      return;
    }
    const devices = adb.devices;
    if (devices.length === 0) {
      console.log('No devices. Check the cable is a data cable and USB debugging is on.');
      return;
    }
    for (const d of devices) {
      const installed = d.state === 'device' ? await adb.installedPackages(d.serial) : [];
      const app = installed.length > 0 ? installed.join(', ') : 'deck app not installed';
      console.log(`  ${d.serial}  ${d.state.padEnd(12)} ${d.model ?? ''}  [${app}]`);
      if (d.state === 'unauthorized') {
        console.log('    -> accept the "Allow USB debugging" prompt on the phone');
      }
    }
  });
}

async function cmdLaunch(argv: string[]): Promise<void> {
  await withAdb(async (adb, cfg) => {
    if (!adb.available) {
      console.error('adb not found. Install Android platform-tools or set adb.path in config.json.');
      process.exitCode = 1;
      return;
    }
    const serial = argValue(argv, 'serial');
    const started = await adb.launchApp(serial);
    if (started) {
      console.log(`Launched ${started}.`);
      console.log(`The app should reach this host at 127.0.0.1:${cfg.port} once the daemon is running.`);
    } else {
      console.error('Could not launch the deck app. Is it installed, and is the phone unlocked?');
      console.error('  adb install -r android/app/build/outputs/apk/debug/app-debug.apk');
      process.exitCode = 1;
    }
  });
}

async function cmdPair(): Promise<void> {
  const cfg = loadConfig();
  const addrs = localAddresses();
  console.log(JSON.stringify(
    {
      hostId: cfg.hostId,
      hostName: cfg.hostName,
      os: process.platform,
      port: cfg.port,
      token: cfg.token,
      usbUrl: `ws://127.0.0.1:${cfg.port}/deck`,
      lanUrls: addrs.map((a) => `ws://${a}:${cfg.port}/deck`),
    },
    null,
    2,
  ));
}

async function cmdDoctor(): Promise<void> {
  const cfg = loadConfig();
  setLogLevel('warn');
  const rows: [string, string][] = [];

  rows.push(['platform', `${process.platform} ${process.arch}, node ${process.version}`]);
  rows.push(['config', configPath()]);
  rows.push(['profiles', profilesDir()]);
  rows.push(['port', String(cfg.port)]);
  rows.push(['bind', cfg.bind]);

  const adb = new AdbManager({ path: cfg.adb.path, port: cfg.port, pollMs: 999_999 });
  await adb.start();
  rows.push(['adb', adb.binary ?? 'NOT FOUND - install Android platform-tools']);
  const devices = adb.devices;
  rows.push([
    'devices',
    devices.length === 0
      ? 'none connected'
      : devices.map((d) => `${d.model ?? d.serial} (${d.state})`).join(', '),
  ]);
  await adb.stop();

  const tmux = await tmuxAvailable();
  rows.push(['tmux', tmux ? `yes; sessions: ${(await listTmuxSessions()).join(', ') || '(none)'}` : 'not installed']);

  const { which } = await import('./util/exec.js');
  rows.push(['claude', (await which(cfg.claude.bin)) ?? `NOT FOUND on PATH (looked for "${cfg.claude.bin}")`]);
  rows.push(['git', (await which('git')) ?? 'not found']);

  const backend = await createBackend();
  try {
    await backend.init();
    const fg = await backend.foregroundTitle();
    rows.push(['input backend', `${backend.name} ok${fg ? ` (foreground: ${fg})` : ''}`]);
  } catch (err) {
    rows.push(['input backend', `${backend.name} FAILED: ${String(err)}`]);
  }
  await backend.dispose();

  const width = Math.max(...rows.map(([k]) => k.length));
  console.log('');
  for (const [k, v] of rows) console.log(`  ${k.padEnd(width)}  ${v}`);
  console.log('');

  if (process.platform === 'darwin') {
    console.log('  macOS: your terminal needs Accessibility permission for key injection.');
    console.log('  System Settings > Privacy & Security > Accessibility\n');
  }
}

async function cmdInstallHooks(argv: string[]): Promise<void> {
  const cfg = loadConfig();
  const project = argFlag(argv, 'project');
  const dir = argValue(argv, 'project') ?? process.cwd();
  const res = installHooks({
    scope: project ? 'project' : 'user',
    projectDir: dir,
    port: cfg.port,
    permissionTimeoutMs: cfg.claude.permissionTimeoutMs,
    eventsOnly: argFlag(argv, 'events-only'),
  });
  console.log(`Installed hooks for ${res.events.join(', ')}`);
  console.log(`  -> ${res.path}`);
  console.log('\nRestart any running Claude Code session to pick them up.');
}

async function cmdUninstallHooks(argv: string[]): Promise<void> {
  const project = argFlag(argv, 'project');
  const dir = argValue(argv, 'project') ?? process.cwd();
  const res = uninstallHooks({ scope: project ? 'project' : 'user', projectDir: dir });
  console.log(`Removed ${res.removed} hook entr${res.removed === 1 ? 'y' : 'ies'} from ${res.path}`);
}

async function cmdRotateToken(): Promise<void> {
  const { randomBytes } = await import('node:crypto');
  const cfg = loadConfig();
  cfg.token = randomBytes(16).toString('hex');
  saveConfig(cfg);
  console.log(`New pairing token: ${cfg.token}`);
  console.log('Update the host entry on every phone, then restart the daemon.');
}

async function main(): Promise<void> {
  const argv = process.argv.slice(2);
  const cmd = argv[0]?.startsWith('--') ? 'start' : argv[0] ?? 'start';

  if (argFlag(argv, 'help') || cmd === 'help') return usage();

  switch (cmd) {
    case 'start':
      return cmdStart(argv);
    case 'pair':
      return cmdPair();
    case 'doctor':
      return cmdDoctor();
    case 'devices':
      return cmdDevices();
    case 'launch':
      return cmdLaunch(argv);
    case 'install-hooks':
      return cmdInstallHooks(argv);
    case 'uninstall-hooks':
      return cmdUninstallHooks(argv);
    case 'rotate-token':
      return cmdRotateToken();
    case 'config':
      console.log(JSON.stringify(loadConfig(), null, 2));
      return;
    default:
      console.error(`unknown command "${cmd}"\n`);
      usage();
      process.exitCode = 2;
  }
}

main().catch((err) => {
  log.error(err instanceof Error ? err.message : err);
  process.exitCode = 1;
});
