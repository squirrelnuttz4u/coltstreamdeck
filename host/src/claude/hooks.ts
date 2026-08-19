import { randomUUID } from 'node:crypto';
import { basename } from 'node:path';
import type { ActionContext } from '../actions/types.js';
import { createLogger } from '../logger.js';
import type { PermissionRequestPayload } from '../protocol.js';

const log = createLogger('hooks');

/** Payload shape Claude Code hands to a hook on stdin (only the parts we use). */
export interface HookPayload {
  session_id?: string;
  transcript_path?: string;
  cwd?: string;
  hook_event_name?: string;
  tool_name?: string;
  tool_input?: Record<string, unknown>;
  tool_response?: unknown;
  prompt?: string;
  message?: string;
  source?: string;
  stop_hook_active?: boolean;
  trigger?: string;
  permission_mode?: string;
  model?: string;
}

/** What the hook script prints back to Claude Code on stdout. */
export type HookResponse =
  | Record<string, never>
  | {
      hookSpecificOutput: {
        hookEventName: 'PreToolUse';
        permissionDecision: 'allow' | 'deny' | 'ask';
        permissionDecisionReason?: string;
      };
    };

interface Pending {
  request: PermissionRequestPayload;
  resolve: (decision: 'allow' | 'allowAlways' | 'deny' | 'timeout') => void;
  timer: NodeJS.Timeout;
}

export interface SessionInfo {
  sessionId: string;
  cwd: string;
  startedAt: number;
  lastEventAt: number;
  status: 'idle' | 'working' | 'waiting' | 'ended';
  lastTool?: string;
  model?: string;
}

/** One-line description of what a tool is about to do, sized for a phone. */
export function describeTool(tool: string, input: Record<string, unknown> | undefined): string {
  const i = input ?? {};
  const str = (k: string): string | undefined => (typeof i[k] === 'string' ? (i[k] as string) : undefined);
  switch (tool) {
    case 'Bash': {
      const cmd = str('command') ?? '';
      const desc = str('description');
      return desc ? `${desc} - ${cmd}` : cmd;
    }
    case 'Edit':
    case 'Write':
    case 'NotebookEdit':
      return basename(str('file_path') ?? str('notebook_path') ?? 'file');
    case 'Read':
      return basename(str('file_path') ?? 'file');
    case 'WebFetch':
      return str('url') ?? '';
    case 'WebSearch':
      return str('query') ?? '';
    case 'Task':
      return str('description') ?? str('subagent_type') ?? '';
    case 'Glob':
    case 'Grep':
      return str('pattern') ?? '';
    default: {
      const first = Object.entries(i).find(([, v]) => typeof v === 'string');
      return first ? `${first[0]}: ${String(first[1]).slice(0, 120)}` : '';
    }
  }
}

/** Long form shown when the user expands a permission card. */
function detailForTool(tool: string, input: Record<string, unknown> | undefined): string {
  try {
    const text = JSON.stringify(input ?? {}, null, 2);
    return text.length > 4000 ? `${text.slice(0, 4000)}\n... (truncated)` : text;
  } catch {
    return `${tool} (input not serialisable)`;
  }
}

/**
 * Receives Claude Code hook events, mirrors session state onto the deck, and -
 * when remote permissions are on - blocks PreToolUse until the phone answers.
 */
export class HookBridge {
  private pending = new Map<string, Pending>();
  private sessions = new Map<string, SessionInfo>();
  /** tool names the user chose "allow always" for, for this daemon run. */
  private sessionAllowlist = new Set<string>();

  constructor(private readonly ctx: () => ActionContext) {}

  get pendingCount(): number {
    return this.pending.size;
  }

  listSessions(): SessionInfo[] {
    return [...this.sessions.values()];
  }

  private touch(payload: HookPayload, status?: SessionInfo['status']): SessionInfo {
    const id = payload.session_id ?? 'unknown';
    const existing = this.sessions.get(id);
    const info: SessionInfo = existing ?? {
      sessionId: id,
      cwd: payload.cwd ?? '',
      startedAt: Date.now(),
      lastEventAt: Date.now(),
      status: 'idle',
    };
    info.lastEventAt = Date.now();
    if (payload.cwd) info.cwd = payload.cwd;
    if (payload.model) info.model = payload.model;
    if (status) info.status = status;
    this.sessions.set(id, info);
    return info;
  }

  private publish(info: SessionInfo): void {
    const ctx = this.ctx();
    ctx.state.setHost({
      'claude.sessionId': info.sessionId.slice(0, 8),
      'claude.status': info.status,
      'claude.cwd': info.cwd,
      'claude.project': info.cwd ? basename(info.cwd) : '',
      'claude.lastTool': info.lastTool ?? '',
      'claude.model': info.model ?? '',
      'claude.pendingPermissions': this.pending.size,
    });
  }

  /** Entry point for POST /hook. Returns the JSON the hook script should print. */
  async handle(event: string, payload: HookPayload): Promise<HookResponse> {
    const ctx = this.ctx();
    log.debug(`hook ${event}`, payload.tool_name ?? '');

    switch (event) {
      case 'SessionStart': {
        const info = this.touch(payload, 'idle');
        info.startedAt = Date.now();
        this.publish(info);
        ctx.notify.claudeEvent({
          kind: 'sessionStart',
          sessionId: info.sessionId,
          cwd: info.cwd,
          summary: payload.source ? `session started (${payload.source})` : 'session started',
        });
        return {};
      }

      case 'SessionEnd': {
        const info = this.touch(payload, 'ended');
        this.publish(info);
        ctx.notify.claudeEvent({ kind: 'sessionEnd', sessionId: info.sessionId, summary: 'session ended' });
        this.sessions.delete(info.sessionId);
        return {};
      }

      case 'UserPromptSubmit': {
        const info = this.touch(payload, 'working');
        this.publish(info);
        ctx.notify.claudeEvent({
          kind: 'userPrompt',
          sessionId: info.sessionId,
          summary: (payload.prompt ?? '').slice(0, 200),
        });
        return {};
      }

      case 'PreToolUse':
        return this.handlePreTool(payload);

      case 'PostToolUse': {
        const info = this.touch(payload, 'working');
        info.lastTool = payload.tool_name;
        this.publish(info);
        ctx.notify.claudeEvent({
          kind: 'postTool',
          sessionId: info.sessionId,
          tool: payload.tool_name,
          summary: describeTool(payload.tool_name ?? '', payload.tool_input).slice(0, 200),
        });
        return {};
      }

      case 'Notification': {
        const info = this.touch(payload, 'waiting');
        this.publish(info);
        ctx.notify.claudeEvent({
          kind: 'notification',
          sessionId: info.sessionId,
          summary: payload.message ?? 'Claude needs your attention',
        });
        ctx.notify.toast({ level: 'warn', text: payload.message ?? 'Claude needs your attention', durationMs: 6000 });
        return {};
      }

      case 'Stop': {
        const info = this.touch(payload, 'idle');
        this.publish(info);
        ctx.notify.claudeEvent({ kind: 'stop', sessionId: info.sessionId, summary: 'turn finished' });
        return {};
      }

      case 'SubagentStop': {
        const info = this.touch(payload);
        ctx.notify.claudeEvent({ kind: 'subagentStop', sessionId: info.sessionId, summary: 'subagent finished' });
        return {};
      }

      case 'PreCompact': {
        const info = this.touch(payload);
        ctx.notify.claudeEvent({
          kind: 'compact',
          sessionId: info.sessionId,
          summary: `compacting (${payload.trigger ?? 'auto'})`,
        });
        return {};
      }

      default:
        log.debug(`ignoring unknown hook event "${event}"`);
        return {};
    }
  }

  private async handlePreTool(payload: HookPayload): Promise<HookResponse> {
    const ctx = this.ctx();
    const tool = payload.tool_name ?? 'unknown';
    const info = this.touch(payload, 'working');
    info.lastTool = tool;

    ctx.notify.claudeEvent({
      kind: 'preTool',
      sessionId: info.sessionId,
      tool,
      summary: describeTool(tool, payload.tool_input).slice(0, 200),
    });

    const gate = ctx.cfg.claude;
    const shouldAsk =
      gate.remotePermissions &&
      !gate.permissionAllowlist.includes(tool) &&
      !this.sessionAllowlist.has(tool) &&
      ctx.notify.deckCount() > 0;

    if (!shouldAsk) {
      this.publish(info);
      return {};
    }

    info.status = 'waiting';
    const request: PermissionRequestPayload = {
      requestId: randomUUID(),
      tool,
      summary: describeTool(tool, payload.tool_input).slice(0, 300) || tool,
      detail: detailForTool(tool, payload.tool_input),
      cwd: payload.cwd,
      sessionId: payload.session_id,
      expiresAt: Date.now() + gate.permissionTimeoutMs,
    };
    this.publish(info);

    const decision = await this.ask(request, gate.permissionTimeoutMs);
    info.status = 'working';
    this.publish(info);

    if (decision === 'timeout') {
      log.info(`permission ${request.requestId.slice(0, 8)} timed out; deferring to the terminal`);
      // Empty response = behave as if the hook were not installed, so the
      // normal in-terminal prompt still appears.
      return {};
    }
    if (decision === 'deny') {
      return {
        hookSpecificOutput: {
          hookEventName: 'PreToolUse',
          permissionDecision: 'deny',
          permissionDecisionReason: 'Denied from the Colt Deck.',
        },
      };
    }
    if (decision === 'allowAlways') {
      this.sessionAllowlist.add(tool);
      ctx.notify.toast({ level: 'info', text: `${tool} auto-approved for this session` });
    }
    return {
      hookSpecificOutput: {
        hookEventName: 'PreToolUse',
        permissionDecision: 'allow',
        permissionDecisionReason: 'Approved from the Colt Deck.',
      },
    };
  }

  private ask(
    request: PermissionRequestPayload,
    timeoutMs: number,
  ): Promise<'allow' | 'allowAlways' | 'deny' | 'timeout'> {
    const ctx = this.ctx();
    return new Promise((resolve) => {
      const timer = setTimeout(() => {
        this.pending.delete(request.requestId);
        ctx.notify.permissionResolved({ requestId: request.requestId, decision: 'timeout' });
        resolve('timeout');
      }, timeoutMs);
      timer.unref?.();

      this.pending.set(request.requestId, { request, resolve, timer });
      ctx.notify.permissionRequest(request);
    });
  }

  /** Called when a deck answers a permission card. */
  resolve(requestId: string, decision: 'allow' | 'allowAlways' | 'deny', by?: string): boolean {
    const entry = this.pending.get(requestId);
    if (!entry) return false;
    clearTimeout(entry.timer);
    this.pending.delete(requestId);
    this.ctx().notify.permissionResolved({ requestId, decision, by });
    entry.resolve(decision);
    return true;
  }

  /** Re-send outstanding cards to a deck that just (re)connected. */
  outstanding(): PermissionRequestPayload[] {
    return [...this.pending.values()].map((p) => p.request);
  }

  /** Drop the "allow always" memory, e.g. from a deck button. */
  clearSessionAllowlist(): void {
    this.sessionAllowlist.clear();
  }
}
