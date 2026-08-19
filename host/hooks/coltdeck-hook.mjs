#!/usr/bin/env node
/**
 * Colt Deck hook bridge for Claude Code.
 *
 * Claude Code invokes this with the hook event name as argv[2] and the event
 * payload as JSON on stdin. It forwards both to the local Colt Deck daemon and
 * prints whatever the daemon returns, which is how a PreToolUse permission
 * prompt can be answered from the phone.
 *
 * Install it by adding entries to .claude/settings.json - `coltdeck install-hooks`
 * writes them for you. It is intentionally dependency-free and fails open: if
 * the daemon is not running, it prints "{}" and Claude Code behaves as though no
 * hook were configured.
 *
 * Env:
 *   COLTDECK_PORT     daemon port (default 8765)
 *   COLTDECK_TIMEOUT  ms to wait for a decision (default 30000)
 */

const PORT = Number(process.env.COLTDECK_PORT || 8765);
const TIMEOUT = Number(process.env.COLTDECK_TIMEOUT || 30000);
const EVENT = process.argv[2] || '';

function passthrough() {
  process.stdout.write('{}');
  process.exit(0);
}

async function readStdin() {
  const chunks = [];
  for await (const chunk of process.stdin) chunks.push(chunk);
  return Buffer.concat(chunks).toString('utf8');
}

async function main() {
  if (!EVENT) passthrough();

  let raw = '';
  try {
    raw = await readStdin();
  } catch {
    passthrough();
  }

  let payload = {};
  if (raw.trim()) {
    try {
      payload = JSON.parse(raw);
    } catch {
      passthrough();
    }
  }

  const body = JSON.stringify({ event: EVENT, payload });
  const controller = new AbortController();
  const timer = setTimeout(() => controller.abort(), TIMEOUT);

  try {
    const res = await fetch(`http://127.0.0.1:${PORT}/hook`, {
      method: 'POST',
      headers: { 'content-type': 'application/json', 'content-length': String(Buffer.byteLength(body)) },
      body,
      signal: controller.signal,
    });
    clearTimeout(timer);
    if (!res.ok) passthrough();
    const text = await res.text();
    // Anything unparseable becomes a no-op rather than breaking the session.
    try {
      JSON.parse(text);
    } catch {
      passthrough();
    }
    process.stdout.write(text);
    process.exit(0);
  } catch {
    clearTimeout(timer);
    passthrough();
  }
}

main().catch(passthrough);
