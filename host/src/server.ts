import { timingSafeEqual } from 'node:crypto';
import { createServer, type IncomingMessage, type Server, type ServerResponse } from 'node:http';
import { hostname } from 'node:os';
import { WebSocket, WebSocketServer } from 'ws';
import { dispatch } from './actions/index.js';
import type { ActionContext, Notifier } from './actions/types.js';
import type { HostConfig } from './config.js';
import { HookBridge, type HookPayload } from './claude/hooks.js';
import { runningJobs } from './claude/headless.js';
import { createLogger } from './logger.js';
import type { InputBackend } from './platform/index.js';
import type { ProfileStore } from './profiles.js';
import {
  PROTOCOL_VERSION,
  type Action,
  type ClaudeEventPayload,
  type Envelope,
  type HelloPayload,
  type HostCapability,
  type LogPayload,
  type PermissionRequestPayload,
  type PermissionRespondPayload,
  type PermissionResolvedPayload,
  type PressPayload,
  type Profile,
  type RunPayload,
  type TextSendPayload,
  type ToastPayload,
  type WelcomePayload,
} from './protocol.js';
import type { StateStore } from './state.js';

const log = createLogger('server');

const HELLO_TIMEOUT_MS = 10_000;
const HEARTBEAT_MS = 20_000;
const MAX_FRAME_BYTES = 512 * 1024;

interface Deck {
  socket: WebSocket;
  id: string;
  name: string;
  transport: 'usb' | 'lan' | 'unknown';
  authed: boolean;
  alive: boolean;
  connectedAt: number;
}

export interface ServerDeps {
  cfg: HostConfig;
  backend: InputBackend;
  state: StateStore;
  profiles: ProfileStore;
}

function safeEqual(a: string, b: string): boolean {
  const ab = Buffer.from(a);
  const bb = Buffer.from(b);
  if (ab.length !== bb.length) return false;
  return timingSafeEqual(ab, bb);
}

function isLoopback(addr: string | undefined): boolean {
  if (!addr) return false;
  return addr === '127.0.0.1' || addr === '::1' || addr === '::ffff:127.0.0.1';
}

export class DeckServer {
  private http: Server;
  private wss: WebSocketServer;
  private decks = new Map<WebSocket, Deck>();
  private heartbeat: NodeJS.Timeout | null = null;
  readonly hooks: HookBridge;

  private readonly notifier: Notifier = {
    toast: (p) => this.broadcast('toast', p),
    log: (p) => this.broadcast('log', p),
    claudeEvent: (p) => this.broadcast('claude.event', p),
    permissionRequest: (p) => this.broadcast('permission.request', p),
    permissionResolved: (p) => this.broadcast('permission.resolved', p),
    deckCount: () => this.authedCount,
  };

  constructor(private readonly deps: ServerDeps) {
    this.hooks = new HookBridge(() => this.actionContext());

    this.http = createServer((req, res) => {
      void this.handleHttp(req, res);
    });
    this.wss = new WebSocketServer({ server: this.http, path: '/deck', maxPayload: MAX_FRAME_BYTES });
    this.wss.on('connection', (socket, req) => this.onConnection(socket, req));

    this.deps.state.on('patch', (patch) => this.broadcast('state.patch', patch));
  }

  get authedCount(): number {
    let n = 0;
    for (const d of this.decks.values()) if (d.authed) n++;
    return n;
  }

  get connectedDecks(): { name: string; transport: string; since: number }[] {
    return [...this.decks.values()]
      .filter((d) => d.authed)
      .map((d) => ({ name: d.name, transport: d.transport, since: d.connectedAt }));
  }

  private actionContext(): ActionContext {
    return {
      cfg: this.deps.cfg,
      backend: this.deps.backend,
      state: this.deps.state,
      notify: this.notifier,
    };
  }

  async listen(): Promise<void> {
    const { port, bind } = this.deps.cfg;
    await new Promise<void>((resolve, reject) => {
      const onError = (err: NodeJS.ErrnoException) => {
        if (err.code === 'EADDRINUSE') {
          reject(new Error(`port ${port} is already in use - another coltdeck host is probably running`));
        } else {
          reject(err);
        }
      };
      this.http.once('error', onError);
      this.http.listen(port, bind, () => {
        this.http.off('error', onError);
        resolve();
      });
    });

    this.heartbeat = setInterval(() => this.pingAll(), HEARTBEAT_MS);
    this.heartbeat.unref?.();
    log.info(`listening on ws://${bind}:${port}/deck`);
  }

  async close(): Promise<void> {
    if (this.heartbeat) clearInterval(this.heartbeat);
    for (const socket of this.decks.keys()) socket.close(1001, 'host shutting down');
    await new Promise<void>((resolve) => this.wss.close(() => resolve()));
    await new Promise<void>((resolve) => this.http.close(() => resolve()));
  }

  /* ---------------------------------------------------------------- */
  /* HTTP                                                              */
  /* ---------------------------------------------------------------- */

  private async handleHttp(req: IncomingMessage, res: ServerResponse): Promise<void> {
    const url = new URL(req.url ?? '/', `http://${req.headers.host ?? 'localhost'}`);

    if (req.method === 'GET' && url.pathname === '/health') {
      return json(res, 200, {
        ok: true,
        host: this.deps.cfg.hostName,
        os: process.platform,
        protocol: PROTOCOL_VERSION,
        decks: this.authedCount,
        jobs: runningJobs(),
      });
    }

    if (req.method === 'POST' && url.pathname === '/hook') {
      // Only the local machine may drive hooks.
      if (!isLoopback(req.socket.remoteAddress)) return json(res, 403, { error: 'loopback only' });
      let body: string;
      try {
        body = await readBody(req, 1024 * 1024);
      } catch (err) {
        return json(res, 413, { error: String(err) });
      }
      let parsed: { event?: string; payload?: HookPayload };
      try {
        parsed = JSON.parse(body || '{}') as typeof parsed;
      } catch {
        return json(res, 400, { error: 'invalid JSON' });
      }
      const event = parsed.event ?? parsed.payload?.hook_event_name ?? '';
      if (!event) return json(res, 400, { error: 'missing event' });
      try {
        const out = await this.hooks.handle(event, parsed.payload ?? {});
        return json(res, 200, out);
      } catch (err) {
        log.error(`hook ${event} threw:`, err);
        return json(res, 200, {}); // never block Claude Code on our bug
      }
    }

    json(res, 404, { error: 'not found' });
  }

  /* ---------------------------------------------------------------- */
  /* WebSocket                                                         */
  /* ---------------------------------------------------------------- */

  private onConnection(socket: WebSocket, req: IncomingMessage): void {
    const remote = req.socket.remoteAddress ?? '';
    const deck: Deck = {
      socket,
      id: 'unknown',
      name: 'unknown',
      transport: isLoopback(remote) ? 'usb' : 'lan',
      authed: false,
      alive: true,
      connectedAt: Date.now(),
    };
    this.decks.set(socket, deck);
    log.debug(`socket opened from ${remote}`);

    const helloTimer = setTimeout(() => {
      if (!deck.authed) {
        log.warn(`closing ${remote}: no hello within ${HELLO_TIMEOUT_MS}ms`);
        socket.close(4001, 'hello timeout');
      }
    }, HELLO_TIMEOUT_MS);
    helloTimer.unref?.();

    socket.on('pong', () => {
      deck.alive = true;
    });

    socket.on('message', (raw) => {
      void this.onMessage(deck, raw.toString()).catch((err) => {
        log.error('message handler threw:', err);
      });
    });

    socket.on('close', (code) => {
      clearTimeout(helloTimer);
      this.decks.delete(socket);
      if (deck.authed) {
        log.info(`${deck.name} disconnected (${code})`);
        this.publishDeckCount();
      }
    });

    socket.on('error', (err) => {
      log.debug(`socket error from ${deck.name}:`, err.message);
    });
  }

  private async onMessage(deck: Deck, raw: string): Promise<void> {
    let env: Envelope;
    try {
      env = JSON.parse(raw) as Envelope;
    } catch {
      return this.sendError(deck, 'badJson', 'message was not valid JSON');
    }
    if (typeof env.type !== 'string') {
      return this.sendError(deck, 'badMessage', 'missing type');
    }

    if (!deck.authed && env.type !== 'hello') {
      return this.sendError(deck, 'unauthenticated', 'send hello first');
    }

    switch (env.type) {
      case 'hello':
        return this.onHello(deck, env);

      case 'ping':
        return this.send(deck, 'pong', { t: Date.now() }, env.id);

      case 'press': {
        const p = (env.payload ?? {}) as PressPayload;
        const action = p.action;
        if (!action) return this.sendError(deck, 'noAction', 'press carried no resolved action', env.id);
        log.info(`${deck.name} pressed ${p.buttonId} (${p.gesture})`);
        const res = await dispatch(this.actionContext(), action);
        if (!res.ok) {
          this.send(deck, 'toast', { level: 'error', text: res.error ?? 'action failed' } satisfies ToastPayload);
        }
        return this.send(deck, 'ack', { ok: res.ok, error: res.error }, env.id);
      }

      case 'run': {
        const p = (env.payload ?? {}) as RunPayload;
        if (!p.action) return this.sendError(deck, 'noAction', 'run carried no action', env.id);
        const res = await dispatch(this.actionContext(), p.action);
        if (!res.ok) {
          this.send(deck, 'toast', { level: 'error', text: res.error ?? 'action failed' } satisfies ToastPayload);
        }
        return this.send(deck, 'ack', { ok: res.ok, error: res.error, output: res.output }, env.id);
      }

      case 'text.send': {
        const p = (env.payload ?? {}) as TextSendPayload;
        if (typeof p.text !== 'string') return this.sendError(deck, 'badPayload', 'text must be a string', env.id);
        const action: Action = { type: 'claude.prompt', prompt: p.text, submit: p.submit ?? true, route: p.route };
        const res = await dispatch(this.actionContext(), action);
        return this.send(deck, 'ack', { ok: res.ok, error: res.error }, env.id);
      }

      case 'profile.list':
        return this.sendProfiles(deck, env.id);

      case 'profile.save': {
        const profile = (env.payload as { profile?: Profile } | undefined)?.profile;
        if (!profile?.id) return this.sendError(deck, 'badPayload', 'profile.save needs a profile with an id', env.id);
        this.deps.profiles.save(profile);
        this.broadcastProfiles();
        return;
      }

      case 'profile.activate': {
        const id = (env.payload as { id?: string } | undefined)?.id ?? '';
        if (!this.deps.profiles.activate(id)) {
          return this.sendError(deck, 'noProfile', `no profile "${id}"`, env.id);
        }
        this.broadcastProfiles();
        return;
      }

      case 'permission.respond': {
        const p = (env.payload ?? {}) as PermissionRespondPayload;
        const ok = this.hooks.resolve(p.requestId, p.decision, deck.name);
        if (!ok) {
          return this.send(deck, 'toast', {
            level: 'warn',
            text: 'that request already expired',
          } satisfies ToastPayload);
        }
        return;
      }

      case 'state.sync':
        return this.send(deck, 'state.patch', this.deps.state.snapshot());

      default:
        return this.sendError(deck, 'unknownType', `unsupported message type "${env.type}"`, env.id);
    }
  }

  private onHello(deck: Deck, env: Envelope): void {
    const p = (env.payload ?? {}) as HelloPayload;

    if (typeof env.v === 'number' && env.v !== PROTOCOL_VERSION) {
      log.warn(`rejecting ${p.deviceName ?? 'device'}: protocol v${env.v}, host speaks v${PROTOCOL_VERSION}`);
      this.sendError(deck, 'protocolMismatch', `host speaks protocol v${PROTOCOL_VERSION}`, env.id);
      deck.socket.close(4002, 'protocol mismatch');
      return;
    }

    if (typeof p.token !== 'string' || !safeEqual(p.token, this.deps.cfg.token)) {
      log.warn(`rejecting ${p.deviceName ?? 'device'}: bad token`);
      this.sendError(deck, 'badToken', 'pairing token rejected', env.id);
      deck.socket.close(4003, 'bad token');
      return;
    }

    deck.authed = true;
    deck.id = p.deviceId || 'unknown';
    deck.name = p.deviceName || p.deviceId || 'deck';
    log.info(`${deck.name} connected over ${deck.transport} (app ${p.appVersion ?? '?'})`);

    const welcome: WelcomePayload = {
      serverId: this.deps.cfg.hostId,
      hostId: this.deps.cfg.hostId,
      hostName: this.deps.cfg.hostName || hostname(),
      os: process.platform as WelcomePayload['os'],
      hostVersion: HOST_VERSION,
      protocol: PROTOCOL_VERSION,
      capabilities: this.capabilities(),
      activeProfileId: this.deps.profiles.activeProfileId,
      transport: deck.transport,
    };
    this.send(deck, 'welcome', welcome, env.id);
    this.sendProfiles(deck);
    this.send(deck, 'state.patch', this.deps.state.snapshot());
    for (const req of this.hooks.outstanding()) {
      this.send(deck, 'permission.request', req satisfies PermissionRequestPayload);
    }
    this.publishDeckCount();
  }

  private capabilities(): HostCapability[] {
    const caps: HostCapability[] = ['hotkey', 'text.paste', 'shell', 'git', 'media', 'focusWindow', 'claude.headless'];
    if (this.deps.cfg.claude.remotePermissions) caps.push('permissions', 'claude.hooks');
    caps.push('tmux');
    return caps;
  }

  private publishDeckCount(): void {
    this.deps.state.setHost({ 'deck.count': this.authedCount });
  }

  /* ---------------------------------------------------------------- */
  /* Sending                                                           */
  /* ---------------------------------------------------------------- */

  private send(deck: Deck, type: string, payload: unknown, re?: string): void {
    if (deck.socket.readyState !== WebSocket.OPEN) return;
    const env: Envelope = { v: PROTOCOL_VERSION, type, ts: Date.now(), payload };
    if (re) env.re = re;
    deck.socket.send(JSON.stringify(env));
  }

  private sendError(deck: Deck, code: string, message: string, re?: string): void {
    this.send(deck, 'error', { code, message }, re);
  }

  broadcast(
    type: string,
    payload:
      | ToastPayload
      | LogPayload
      | ClaudeEventPayload
      | PermissionRequestPayload
      | PermissionResolvedPayload
      | unknown,
  ): void {
    const env = JSON.stringify({ v: PROTOCOL_VERSION, type, ts: Date.now(), payload });
    for (const deck of this.decks.values()) {
      if (deck.authed && deck.socket.readyState === WebSocket.OPEN) deck.socket.send(env);
    }
  }

  private sendProfiles(deck: Deck, re?: string): void {
    this.send(
      deck,
      'profile.data',
      { profiles: this.deps.profiles.list(), activeProfileId: this.deps.profiles.activeProfileId },
      re,
    );
  }

  private broadcastProfiles(): void {
    this.broadcast('profile.data', {
      profiles: this.deps.profiles.list(),
      activeProfileId: this.deps.profiles.activeProfileId,
    });
  }

  private pingAll(): void {
    for (const deck of this.decks.values()) {
      if (!deck.alive) {
        log.info(`${deck.name} missed a heartbeat, terminating`);
        deck.socket.terminate();
        continue;
      }
      deck.alive = false;
      if (deck.socket.readyState === WebSocket.OPEN) deck.socket.ping();
    }
  }
}

export const HOST_VERSION = '1.0.0';

function json(res: ServerResponse, status: number, body: unknown): void {
  const text = JSON.stringify(body);
  res.writeHead(status, { 'content-type': 'application/json', 'content-length': Buffer.byteLength(text) });
  res.end(text);
}

function readBody(req: IncomingMessage, limit: number): Promise<string> {
  return new Promise((resolve, reject) => {
    let size = 0;
    const chunks: Buffer[] = [];
    req.on('data', (chunk: Buffer) => {
      size += chunk.length;
      if (size > limit) {
        reject(new Error('body too large'));
        req.destroy();
        return;
      }
      chunks.push(chunk);
    });
    req.on('end', () => resolve(Buffer.concat(chunks).toString('utf8')));
    req.on('error', reject);
  });
}
