import type { HostConfig } from '../config.js';
import type { InputBackend } from '../platform/index.js';
import type {
  ClaudeEventPayload,
  LogPayload,
  PermissionRequestPayload,
  PermissionResolvedPayload,
  ToastPayload,
} from '../protocol.js';
import type { StateStore } from '../state.js';

/** What the action layer is allowed to push back to connected decks. */
export interface Notifier {
  toast(payload: ToastPayload): void;
  log(payload: LogPayload): void;
  claudeEvent(payload: ClaudeEventPayload): void;
  permissionRequest(payload: PermissionRequestPayload): void;
  permissionResolved(payload: PermissionResolvedPayload): void;
  /** Number of decks currently connected and authenticated. */
  deckCount(): number;
}

export interface ActionContext {
  cfg: HostConfig;
  backend: InputBackend;
  state: StateStore;
  notify: Notifier;
  /** Set when the action came from a specific deck, for attribution in logs. */
  origin?: string;
}

export interface ActionResult {
  ok: boolean;
  /** Captured output, when the action produces any. */
  output?: string;
  error?: string;
}

export const OK: ActionResult = { ok: true };

export function fail(error: unknown): ActionResult {
  return { ok: false, error: error instanceof Error ? error.message : String(error) };
}
