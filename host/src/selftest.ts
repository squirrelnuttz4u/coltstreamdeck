/**
 * End-to-end smoke test for the host daemon.
 *
 * Starts a real server on an ephemeral port, connects a WebSocket client the
 * way the phone does, and exercises: auth rejection, hello/welcome, profile
 * delivery, shell action dispatch, and the PreToolUse permission round trip
 * where the "phone" answers a hook that is blocking Claude Code.
 *
 * Run with: npm run build && node dist/selftest.js
 */
import { WebSocket } from 'ws';
import { loadConfig } from './config.js';
import { createBackend } from './platform/index.js';
import { ProfileStore } from './profiles.js';
import { DeckServer } from './server.js';
import { StateStore } from './state.js';
import { setLogLevel } from './logger.js';
import { PROTOCOL_VERSION, type Envelope } from './protocol.js';

const PORT = 8799;
let failures = 0;

function check(name: string, ok: boolean, detail = ''): void {
  console.log(`${ok ? '  PASS' : '  FAIL'}  ${name}${detail ? ` - ${detail}` : ''}`);
  if (!ok) failures++;
}

function connect(): WebSocket {
  return new WebSocket(`ws://127.0.0.1:${PORT}/deck`);
}

function send(ws: WebSocket, type: string, payload: unknown, id?: string): void {
  ws.send(JSON.stringify({ v: PROTOCOL_VERSION, type, id, ts: Date.now(), payload }));
}

/** Wait for the next message of a given type, with a deadline. */
function waitFor(ws: WebSocket, type: string, timeoutMs = 5000): Promise<Envelope> {
  return new Promise((resolve, reject) => {
    const timer = setTimeout(() => {
      ws.off('message', onMessage);
      reject(new Error(`timed out waiting for "${type}"`));
    }, timeoutMs);
    function onMessage(raw: unknown): void {
      let env: Envelope;
      try {
        env = JSON.parse(String(raw)) as Envelope;
      } catch {
        return;
      }
      if (env.type !== type) return;
      clearTimeout(timer);
      ws.off('message', onMessage);
      resolve(env);
    }
    ws.on('message', onMessage);
  });
}

function opened(ws: WebSocket): Promise<void> {
  return new Promise((resolve, reject) => {
    ws.once('open', () => resolve());
    ws.once('error', reject);
  });
}

async function main(): Promise<void> {
  setLogLevel('warn');
  const cfg = loadConfig();
  cfg.port = PORT;
  cfg.bind = '127.0.0.1';
  cfg.token = 'test-token-abc';
  cfg.claude.permissionTimeoutMs = 3000;
  cfg.claude.permissionAllowlist = ['Read'];

  const backend = await createBackend();
  const state = new StateStore(5);
  const profiles = new ProfileStore();
  profiles.load();
  const server = new DeckServer({ cfg, backend, state, profiles });
  await server.listen();
  console.log(`\ncoltdeck selftest on port ${PORT}\n`);

  /* 1. A bad token must be rejected. */
  {
    const ws = connect();
    await opened(ws);
    send(ws, 'hello', { token: 'wrong', deviceId: 'x', deviceName: 'imposter', appVersion: '0' });
    const err = await waitFor(ws, 'error');
    check('bad token is rejected', (err.payload as { code?: string })?.code === 'badToken');
    ws.close();
  }

  /* 2. Commands before hello must be refused. */
  {
    const ws = connect();
    await opened(ws);
    send(ws, 'run', { action: { type: 'noop' } });
    const err = await waitFor(ws, 'error');
    check('unauthenticated command is refused', (err.payload as { code?: string })?.code === 'unauthenticated');
    ws.close();
  }

  /* 3. Happy path: hello -> welcome + profiles + state. */
  const ws = connect();
  await opened(ws);
  const welcomeP = waitFor(ws, 'welcome');
  const profilesP = waitFor(ws, 'profile.data');
  send(ws, 'hello', {
    token: cfg.token,
    deviceId: 'selftest-1',
    deviceName: 'Selftest S7',
    appVersion: '1.0.0',
  });
  const welcome = (await welcomeP).payload as { protocol: number; capabilities: string[]; transport: string };
  check('welcome carries the protocol version', welcome.protocol === PROTOCOL_VERSION);
  check('welcome reports loopback as usb transport', welcome.transport === 'usb', welcome.transport);
  check('welcome advertises capabilities', welcome.capabilities.includes('permissions'));

  const profileData = (await profilesP).payload as { profiles: { id: string }[] };
  check('profiles are delivered', profileData.profiles.length > 0, `${profileData.profiles.length} profile(s)`);

  /* 4. A shell action runs and reports output. */
  {
    const ackP = waitFor(ws, 'ack');
    send(
      ws,
      'run',
      { action: { type: 'shell', command: 'echo coltdeck-ok', capture: false } },
      'run-1',
    );
    const ack = (await ackP).payload as { ok: boolean; output?: string };
    check('shell action succeeds', ack.ok === true);
    check('shell action captures stdout', (ack.output ?? '').includes('coltdeck-ok'), ack.output);
  }

  /* 5. A macro runs its steps in order and reports a failing step. */
  {
    const ackP = waitFor(ws, 'ack');
    send(
      ws,
      'run',
      {
        action: {
          type: 'macro',
          steps: [
            { type: 'delay', ms: 5 },
            { type: 'shell', command: 'exit 3', capture: false },
          ],
        },
      },
      'run-2',
    );
    const ack = (await ackP).payload as { ok: boolean; error?: string };
    check('macro surfaces a failing step', ack.ok === false && (ack.error ?? '').includes('step 2'), ack.error);
  }

  /* 6. Allowlisted tools never prompt the phone. */
  {
    const res = await fetch(`http://127.0.0.1:${PORT}/hook`, {
      method: 'POST',
      headers: { 'content-type': 'application/json' },
      body: JSON.stringify({
        event: 'PreToolUse',
        payload: { session_id: 's1', cwd: '/tmp', tool_name: 'Read', tool_input: { file_path: '/tmp/a.txt' } },
      }),
    });
    const body = (await res.json()) as Record<string, unknown>;
    check('allowlisted tool passes straight through', Object.keys(body).length === 0, JSON.stringify(body));
  }

  /* 7. The phone approves a gated tool and the hook returns "allow". */
  {
    const reqP = waitFor(ws, 'permission.request');
    const hookP = fetch(`http://127.0.0.1:${PORT}/hook`, {
      method: 'POST',
      headers: { 'content-type': 'application/json' },
      body: JSON.stringify({
        event: 'PreToolUse',
        payload: {
          session_id: 's1',
          cwd: '/tmp',
          tool_name: 'Bash',
          tool_input: { command: 'rm -rf build', description: 'clean build dir' },
        },
      }),
    }).then((r) => r.json() as Promise<Record<string, unknown>>);

    const req = (await reqP).payload as { requestId: string; tool: string; summary: string };
    check('permission request reaches the deck', req.tool === 'Bash', req.summary);
    check('permission summary is human readable', req.summary.includes('rm -rf build'), req.summary);

    send(ws, 'permission.respond', { requestId: req.requestId, decision: 'allow' });
    const hookResult = await hookP;
    const decision = (hookResult['hookSpecificOutput'] as { permissionDecision?: string } | undefined)
      ?.permissionDecision;
    check('approving from the deck allows the tool', decision === 'allow', JSON.stringify(hookResult));
  }

  /* 8. Denying works too. */
  {
    const reqP = waitFor(ws, 'permission.request');
    const hookP = fetch(`http://127.0.0.1:${PORT}/hook`, {
      method: 'POST',
      headers: { 'content-type': 'application/json' },
      body: JSON.stringify({
        event: 'PreToolUse',
        payload: { session_id: 's1', cwd: '/tmp', tool_name: 'Bash', tool_input: { command: 'curl evil.example' } },
      }),
    }).then((r) => r.json() as Promise<Record<string, unknown>>);
    const req = (await reqP).payload as { requestId: string };
    send(ws, 'permission.respond', { requestId: req.requestId, decision: 'deny' });
    const hookResult = await hookP;
    const decision = (hookResult['hookSpecificOutput'] as { permissionDecision?: string } | undefined)
      ?.permissionDecision;
    check('denying from the deck blocks the tool', decision === 'deny', JSON.stringify(hookResult));
  }

  /* 9. No answer within the window defers to the terminal instead of hanging. */
  {
    const started = Date.now();
    const res = await fetch(`http://127.0.0.1:${PORT}/hook`, {
      method: 'POST',
      headers: { 'content-type': 'application/json' },
      body: JSON.stringify({
        event: 'PreToolUse',
        payload: { session_id: 's1', cwd: '/tmp', tool_name: 'Bash', tool_input: { command: 'sleep 1' } },
      }),
    });
    const body = (await res.json()) as Record<string, unknown>;
    const elapsed = Date.now() - started;
    check(
      'an unanswered request falls back to the terminal',
      Object.keys(body).length === 0 && elapsed >= 2500,
      `${elapsed}ms`,
    );
  }

  /* 10. Session events land in host state. */
  {
    await fetch(`http://127.0.0.1:${PORT}/hook`, {
      method: 'POST',
      headers: { 'content-type': 'application/json' },
      body: JSON.stringify({
        event: 'SessionStart',
        payload: { session_id: 'sess-abcdef12', cwd: '/home/me/project', source: 'startup' },
      }),
    });
    const snap = state.snapshot();
    check('session start updates host state', snap.host['claude.project'] === 'project', String(snap.host['claude.project']));
  }

  ws.close();
  await server.close();
  await backend.dispose();

  console.log(`\n${failures === 0 ? 'all checks passed' : `${failures} check(s) failed`}\n`);
  process.exit(failures === 0 ? 0 : 1);
}

main().catch((err) => {
  console.error('selftest crashed:', err);
  process.exit(1);
});
