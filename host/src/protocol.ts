/**
 * Colt Deck wire protocol.
 *
 * Transport: WebSocket, one JSON object per text frame.
 * The Kotlin client mirrors these shapes in
 * android/app/src/main/java/com/coltstreamdeck/deck/core/proto/Protocol.kt —
 * keep the two files in sync, and bump PROTOCOL_VERSION on any breaking change.
 */

export const PROTOCOL_VERSION = 1;

export interface Envelope<T = unknown> {
  /** Protocol version. Clients with a different major version are rejected at `hello`. */
  v: number;
  /** Message type, e.g. "press" or "state.patch". */
  type: string;
  /** Client-generated id; replies echo it back in `re`. */
  id?: string;
  /** Set on a reply to the message whose `id` this matches. */
  re?: string;
  /** Epoch millis at send time. Advisory only. */
  ts?: number;
  payload?: T;
}

/* ------------------------------------------------------------------ */
/* Actions                                                             */
/* ------------------------------------------------------------------ */

/** How to find the window an input action should be delivered to. */
export interface WindowTarget {
  /** Substring matched against window titles (Windows) or app names (macOS). */
  match?: string;
  /** Exact application name / executable, e.g. "Terminal", "WindowsTerminal". */
  app?: string;
  /** Focus the target before sending input. Defaults to true when app/match is set. */
  focus?: boolean;
}

export type ClaudeControl =
  | 'interrupt' // ESC - stop the current turn
  | 'stop' // ESC ESC - stop and rewind the prompt
  | 'clear' // /clear
  | 'compact' // /compact
  | 'newline' // shift+enter
  | 'submit' // enter
  | 'accept' // "yes" to the current prompt (1 + enter)
  | 'acceptAlways' // "yes, don't ask again" (2 + enter)
  | 'reject' // "no" (esc)
  | 'cycleMode' // shift+tab - normal / auto-accept / plan
  | 'transcript' // ctrl+r - expand transcript
  | 'todo' // /todos
  | 'resume' // /resume
  | 'model' // /model
  | 'undo' // ctrl+z in the composer
  | 'historyPrev'
  | 'historyNext';

export type Action =
  /** Press a key combination, e.g. "cmd+shift+p", "ctrl+c", "escape". */
  | { type: 'hotkey'; keys: string; repeat?: number; delayMs?: number; target?: WindowTarget }
  /** Send literal text. `paste` uses the clipboard (fast, reliable); `type` synthesises keystrokes. */
  | { type: 'text'; text: string; mode?: 'paste' | 'type'; submit?: boolean; target?: WindowTarget }
  /** Run a command in the host shell. */
  | { type: 'shell'; command: string; cwd?: string; timeoutMs?: number; capture?: boolean; toast?: boolean }
  /** Deliver a prompt to a live Claude Code session. */
  | { type: 'claude.prompt'; prompt: string; submit?: boolean; route?: ClaudeRoute; session?: string; cwd?: string }
  /** Type a slash command, e.g. command "review" args "--fix". */
  | { type: 'claude.slash'; command: string; args?: string; submit?: boolean; route?: ClaudeRoute; session?: string }
  /** Semantic control key for the Claude Code TUI. */
  | { type: 'claude.control'; control: ClaudeControl; route?: ClaudeRoute; session?: string }
  /** Run a one-shot headless `claude -p` job and stream its output back to the deck. */
  | {
      type: 'claude.headless';
      prompt: string;
      cwd?: string;
      model?: string;
      allowedTools?: string[];
      permissionMode?: 'default' | 'acceptEdits' | 'plan' | 'bypassPermissions';
      jobId?: string;
    }
  /** Cancel a running headless job (or all of them when jobId is omitted). */
  | { type: 'claude.cancel'; jobId?: string }
  /** Raw tmux send-keys against the pane bound to `session`. */
  | { type: 'tmux'; session?: string; keys?: string[]; literal?: string; enter?: boolean }
  /** Common git operations against a working tree. */
  | { type: 'git'; op: 'status' | 'addAll' | 'commit' | 'push' | 'pull' | 'fetch' | 'branch' | 'diff' | 'log'; message?: string; cwd?: string }
  | { type: 'openUrl'; url: string }
  | { type: 'openApp'; app: string; args?: string[] }
  | { type: 'focusWindow'; target: WindowTarget }
  | { type: 'media'; key: 'playpause' | 'next' | 'prev' | 'volup' | 'voldown' | 'mute' }
  | { type: 'delay'; ms: number }
  /** Run sub-actions in order. Stops at the first failure unless continueOnError. */
  | { type: 'macro'; steps: Action[]; continueOnError?: boolean }
  /** Alternate between two action lists; the toggle bit lives in host state. */
  | { type: 'toggle'; stateKey?: string; on: Action[]; off: Action[] }
  /** Overwrite part of a button's live state (label, badge, colour...). */
  | { type: 'setState'; buttonId: string; state: Partial<ButtonState> }
  /** Handled on the phone, never sent to the host. */
  | { type: 'switchPage'; pageId: string }
  | { type: 'switchProfile'; profileId: string }
  | { type: 'switchHost'; hostId: string }
  | { type: 'noop' };

export type ClaudeRoute =
  /** Inject via `tmux send-keys` into the bound pane. Most reliable. */
  | 'tmux'
  /** Focus the terminal window and synthesise keystrokes. Works without tmux. */
  | 'keyboard'
  /** Run `claude -p` as a detached job. No live TUI needed. */
  | 'headless'
  /** Use whatever the host is configured for, falling back tmux -> keyboard. */
  | 'auto';

/** Action types the phone executes locally instead of forwarding. */
export const LOCAL_ACTION_TYPES = ['switchPage', 'switchProfile', 'switchHost', 'noop'] as const;

/* ------------------------------------------------------------------ */
/* Deck layout                                                          */
/* ------------------------------------------------------------------ */

export interface ButtonDef {
  id: string;
  /** Zero-based slot index in the page grid, row-major. */
  index: number;
  label?: string;
  sublabel?: string;
  /**
   * Icon reference. One of:
   *  - "mi:play_arrow"  Material icon name
   *  - "emoji:🚀"       literal glyph
   *  - "text:CC"        up to 3 characters rendered large
   */
  icon?: string;
  /** Background colour as #RRGGBB or #AARRGGBB. */
  color?: string;
  textColor?: string;
  /** Route this button to a specific host id instead of the active one. */
  hostId?: string;
  tap?: Action;
  longPress?: Action;
  doubleTap?: Action;
  /** Repeat the tap action while held (volume, scroll, etc.). */
  holdRepeat?: boolean;
  holdRepeatMs?: number;
  /** Ask for confirmation on the phone before dispatching. */
  confirm?: boolean;
  /** Bind this button's live state to a host state key (e.g. "claude.status"). */
  stateKey?: string;
}

export interface Page {
  id: string;
  name: string;
  icon?: string;
  rows: number;
  cols: number;
  buttons: ButtonDef[];
}

export interface Profile {
  id: string;
  name: string;
  /** Bumped by whoever writes the profile; used for last-write-wins sync. */
  rev: number;
  /** Auto-activate this profile on hosts matching these hints. */
  match?: { os?: 'darwin' | 'win32' | 'linux'; hostname?: string };
  pages: Page[];
}

export interface ButtonState {
  label?: string;
  sublabel?: string;
  badge?: string;
  color?: string;
  textColor?: string;
  icon?: string;
  /** Renders a highlighted border (toggle on, mode active...). */
  active?: boolean;
  /** 0..1 progress bar across the bottom of the cell. */
  progress?: number;
  /** Greys out and blocks presses. */
  disabled?: boolean;
}

/* ------------------------------------------------------------------ */
/* Client -> server                                                     */
/* ------------------------------------------------------------------ */

export interface HelloPayload {
  token: string;
  deviceId: string;
  deviceName: string;
  appVersion: string;
  androidRelease?: string;
  screen?: { widthDp: number; heightDp: number };
}

export interface PressPayload {
  buttonId: string;
  profileId: string;
  pageId: string;
  gesture: 'tap' | 'long' | 'double' | 'repeat';
  /** Resolved action, so the host does not need the phone's profile to be in sync. */
  action?: Action;
}

export interface RunPayload {
  action: Action;
}

export interface PermissionRespondPayload {
  requestId: string;
  decision: 'allow' | 'allowAlways' | 'deny';
  reason?: string;
}

export interface TextSendPayload {
  text: string;
  submit?: boolean;
  route?: ClaudeRoute;
}

/* ------------------------------------------------------------------ */
/* Server -> client                                                     */
/* ------------------------------------------------------------------ */

export type HostCapability =
  | 'hotkey'
  | 'text.paste'
  | 'shell'
  | 'tmux'
  | 'claude.headless'
  | 'claude.hooks'
  | 'permissions'
  | 'git'
  | 'media'
  | 'focusWindow';

export interface WelcomePayload {
  serverId: string;
  hostId: string;
  hostName: string;
  os: 'darwin' | 'win32' | 'linux';
  hostVersion: string;
  protocol: number;
  capabilities: HostCapability[];
  activeProfileId: string;
  /** Human-readable transport the daemon believes this client arrived on. */
  transport: 'usb' | 'lan' | 'unknown';
}

export interface ProfileDataPayload {
  profiles: Profile[];
  activeProfileId: string;
}

export interface StatePatchPayload {
  buttons?: Record<string, ButtonState>;
  /** Free-form host telemetry rendered in the status bar. */
  host?: Record<string, string | number | boolean | null>;
}

export interface ClaudeEventPayload {
  kind:
    | 'sessionStart'
    | 'sessionEnd'
    | 'userPrompt'
    | 'preTool'
    | 'postTool'
    | 'notification'
    | 'stop'
    | 'subagentStop'
    | 'compact'
    | 'headlessOutput'
    | 'headlessDone';
  sessionId?: string;
  cwd?: string;
  tool?: string;
  summary?: string;
  detail?: string;
  jobId?: string;
  exitCode?: number;
  ok?: boolean;
}

export interface PermissionRequestPayload {
  requestId: string;
  tool: string;
  summary: string;
  detail?: string;
  cwd?: string;
  sessionId?: string;
  /** Epoch millis after which the host stops waiting and falls back to the terminal prompt. */
  expiresAt: number;
}

export interface PermissionResolvedPayload {
  requestId: string;
  decision: 'allow' | 'allowAlways' | 'deny' | 'timeout';
  by?: string;
}

export interface ToastPayload {
  level: 'info' | 'success' | 'warn' | 'error';
  text: string;
  durationMs?: number;
}

export interface ErrorPayload {
  code: string;
  message: string;
}

export interface LogPayload {
  stream: 'stdout' | 'stderr' | 'system';
  line: string;
  jobId?: string;
}
