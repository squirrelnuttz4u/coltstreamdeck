#!/usr/bin/env bash
#
# End-to-end test of the Claude Code hook bridge.
#
# host/src/selftest.ts exercises the daemon's /hook endpoint directly. This
# script covers the piece that sits in front of it - hooks/coltdeck-hook.mjs,
# the script Claude Code actually executes - including the two degraded paths
# that matter most: no daemon, and a daemon with no deck attached. Both must
# fail open quickly, because a hook that can block Claude Code eventually will.
#
# Also checks that install-hooks is idempotent and leaves existing user hooks
# alone, since it edits a file people care about.
#
# Requires: node 18+, a built host (npm run build). Uses port 8790.
set -uo pipefail

ROOT="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"
HOST="$ROOT/host"
WORK="$(mktemp -d)"
PORT=8790
FAILURES=0

cleanup() {
  [ -n "${DAEMON_PID:-}" ] && kill "$DAEMON_PID" 2>/dev/null
  rm -rf "$WORK"
}
trap cleanup EXIT

pass() { echo "  PASS  $1${2:+ - $2}"; }
fail() { echo "  FAIL  $1${2:+ - $2}"; FAILURES=$((FAILURES + 1)); }
check() { if [ "$1" = "true" ]; then pass "$2" "${3:-}"; else fail "$2" "${3:-}"; fi; }

if [ ! -f "$HOST/dist/index.js" ]; then
  echo "host is not built - run: cd host && npm install && npm run build" >&2
  exit 1
fi

export COLTDECK_HOME="$WORK/cfg"
export COLTDECK_PORT="$PORT"
export COLTDECK_TOKEN="hookbridge-test"

echo ""
echo "Colt Deck hook bridge"
echo ""

# ---------------------------------------------------------------- installer
mkdir -p "$WORK/proj/.claude"
cat > "$WORK/proj/.claude/settings.json" <<'JSON'
{
  "permissions": { "allow": ["Bash(ls:*)"] },
  "hooks": { "Stop": [ { "hooks": [ { "type": "command", "command": "echo pre-existing" } ] } ] }
}
JSON

node "$HOST/dist/index.js" install-hooks --project "$WORK/proj" >/dev/null 2>&1
node "$HOST/dist/index.js" install-hooks --project "$WORK/proj" >/dev/null 2>&1  # twice: must be idempotent

SETTINGS="$WORK/proj/.claude/settings.json" node - <<'NODE' > "$WORK/installer.txt"
const fs = require('fs');
const s = JSON.parse(fs.readFileSync(process.env.SETTINGS, 'utf8'));
const ours = (e) => (s.hooks[e] || []).flatMap((m) => m.hooks || []).filter((h) => h.command.includes('coltdeck-hook'));
const dupes = Object.keys(s.hooks).filter((e) => ours(e).length !== 1);
console.log('duplicates:', dupes.length);
console.log('userHookKept:', (s.hooks.Stop || []).some((m) => (m.hooks || []).some((h) => h.command === 'echo pre-existing')));
console.log('permissionsKept:', JSON.stringify(s.permissions) === '{"allow":["Bash(ls:*)"]}');
console.log('preToolUseMatcher:', (s.hooks.PreToolUse || [])[0]?.matcher);
NODE

grep -q 'duplicates: 0' "$WORK/installer.txt" && pass "re-running install-hooks does not duplicate entries" || fail "install-hooks is not idempotent"
grep -q 'userHookKept: true' "$WORK/installer.txt" && pass "existing user hooks survive install" || fail "install-hooks clobbered a user hook"
grep -q 'permissionsKept: true' "$WORK/installer.txt" && pass "unrelated settings survive install" || fail "install-hooks clobbered settings"
grep -q 'preToolUseMatcher: \*' "$WORK/installer.txt" && pass "PreToolUse is registered with a matcher" || fail "PreToolUse matcher missing"

node "$HOST/dist/index.js" uninstall-hooks --project "$WORK/proj" >/dev/null 2>&1
if grep -q 'coltdeck-hook' "$WORK/proj/.claude/settings.json"; then
  fail "uninstall-hooks left entries behind"
else
  pass "uninstall-hooks removes every entry"
fi
grep -q 'pre-existing' "$WORK/proj/.claude/settings.json" && pass "uninstall keeps the user's own hook" || fail "uninstall removed a user hook"

# ------------------------------------------------------- no daemon: fail open
START=$(date +%s%N)
OUT=$(echo '{"session_id":"s","tool_name":"Bash","tool_input":{"command":"rm -rf /"}}' \
  | node "$HOST/hooks/coltdeck-hook.mjs" PreToolUse)
ELAPSED=$(( ($(date +%s%N) - START) / 1000000 ))
check "$([ "$OUT" = '{}' ] && echo true || echo false)" \
  "with no daemon the hook fails open" "${ELAPSED}ms"
check "$([ "$ELAPSED" -lt 3000 ] && echo true || echo false)" \
  "with no daemon the hook returns promptly" "${ELAPSED}ms"

# ------------------------------------------------------------- start daemon
node "$HOST/dist/index.js" start > "$WORK/daemon.log" 2>&1 &
DAEMON_PID=$!
for _ in $(seq 1 60); do
  curl -sf -o /dev/null "http://127.0.0.1:$PORT/health" && break
  sleep 0.25
done
if ! curl -sf -o /dev/null "http://127.0.0.1:$PORT/health"; then
  fail "daemon did not start (see $WORK/daemon.log)"
  cat "$WORK/daemon.log"
  exit 1
fi
pass "daemon is listening on $PORT"

# --------------------------------------------- daemon up, but no deck attached
START=$(date +%s%N)
OUT=$(echo '{"session_id":"s","tool_name":"Bash","tool_input":{"command":"echo hi"}}' \
  | node "$HOST/hooks/coltdeck-hook.mjs" PreToolUse)
ELAPSED=$(( ($(date +%s%N) - START) / 1000000 ))
check "$([ "$OUT" = '{}' ] && echo true || echo false)" \
  "with no deck connected the hook does not gate" "${ELAPSED}ms"
check "$([ "$ELAPSED" -lt 3000 ] && echo true || echo false)" \
  "with no deck connected the hook does not stall" "${ELAPSED}ms"

# ------------------------------------------------ deck attached: allow and deny
run_with_deck() {
  local decision="$1" command="$2"
  # Run from host/ so `ws` resolves against its node_modules.
  (cd "$HOST" && node -e '
    const { WebSocket } = require("ws");
    const ws = new WebSocket("ws://127.0.0.1:" + process.env.PORT + "/deck");
    ws.on("open", () => ws.send(JSON.stringify({
      v: 1, type: "hello",
      payload: { token: process.env.COLTDECK_TOKEN, deviceId: "t", deviceName: "TestDeck", appVersion: "test" },
    })));
    ws.on("message", (d) => {
      const e = JSON.parse(d);
      if (e.type === "permission.request") {
        ws.send(JSON.stringify({ v: 1, type: "permission.respond",
          payload: { requestId: e.payload.requestId, decision: process.env.DECISION } }));
        setTimeout(() => process.exit(0), 1200);
      }
    });
    setTimeout(() => process.exit(1), 20000);
  ') &
  local deck=$!
  sleep 1.5
  echo "{\"session_id\":\"s\",\"cwd\":\"/work\",\"tool_name\":\"Bash\",\"tool_input\":{\"command\":\"$command\"}}" \
    | node "$HOST/hooks/coltdeck-hook.mjs" PreToolUse
  wait $deck 2>/dev/null
}

export PORT
OUT=$(DECISION=allow run_with_deck allow "git push --force")
echo "$OUT" | grep -q '"permissionDecision":"allow"' \
  && pass "an approval on the deck reaches Claude Code" \
  || fail "approval did not reach Claude Code" "$OUT"

OUT=$(DECISION=deny run_with_deck deny "curl evil.example")
echo "$OUT" | grep -q '"permissionDecision":"deny"' \
  && pass "a denial on the deck reaches Claude Code" \
  || fail "denial did not reach Claude Code" "$OUT"

# ---------------------------------------------------- malformed input is safe
OUT=$(printf 'not json at all' | node "$HOST/hooks/coltdeck-hook.mjs" PreToolUse)
check "$([ "$OUT" = '{}' ] && echo true || echo false)" "malformed stdin fails open" "$OUT"

OUT=$(echo '{}' | node "$HOST/hooks/coltdeck-hook.mjs")
check "$([ "$OUT" = '{}' ] && echo true || echo false)" "a missing event name fails open" "$OUT"

echo ""
if [ "$FAILURES" -eq 0 ]; then
  echo "all checks passed"
else
  echo "$FAILURES check(s) failed"
fi
echo ""
exit $([ "$FAILURES" -eq 0 ] && echo 0 || echo 1)
