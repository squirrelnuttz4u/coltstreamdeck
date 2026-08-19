/**
 * Platform-neutral parsing of hotkey strings like "cmd+shift+p" or "ctrl+alt+delete".
 *
 * The deck ships one layout for both machines, so "mod" is spelled once and
 * resolves to Command on macOS and Control on Windows/Linux.
 */

export type Modifier = 'cmd' | 'ctrl' | 'alt' | 'shift';

export interface Chord {
  mods: Modifier[];
  /** Canonical key name: a single lowercase character, or a name from SPECIAL_KEYS. */
  key: string;
}

const MOD_ALIASES: Record<string, Modifier> = {
  cmd: 'cmd',
  command: 'cmd',
  meta: 'cmd',
  super: 'cmd',
  win: 'cmd',
  windows: 'cmd',
  ctrl: 'ctrl',
  control: 'ctrl',
  alt: 'alt',
  option: 'alt',
  opt: 'alt',
  shift: 'shift',
};

const KEY_ALIASES: Record<string, string> = {
  esc: 'escape',
  escape: 'escape',
  ret: 'enter',
  return: 'enter',
  enter: 'enter',
  cr: 'enter',
  tab: 'tab',
  space: 'space',
  spacebar: 'space',
  bs: 'backspace',
  backspace: 'backspace',
  del: 'delete',
  delete: 'delete',
  forwarddelete: 'delete',
  ins: 'insert',
  insert: 'insert',
  up: 'up',
  down: 'down',
  left: 'left',
  right: 'right',
  pgup: 'pageup',
  pageup: 'pageup',
  pgdn: 'pagedown',
  pagedown: 'pagedown',
  home: 'home',
  end: 'end',
  capslock: 'capslock',
  plus: '+',
};

export const SPECIAL_KEYS = new Set([
  'escape',
  'enter',
  'tab',
  'space',
  'backspace',
  'delete',
  'insert',
  'up',
  'down',
  'left',
  'right',
  'pageup',
  'pagedown',
  'home',
  'end',
  'capslock',
  ...Array.from({ length: 20 }, (_, i) => `f${i + 1}`),
]);

/**
 * Parse "cmd+shift+p" into a chord. Throws on an empty or modifier-only string.
 * A literal "+" is written as "plus" or as the final token ("ctrl++").
 */
export function parseChord(input: string, platform: NodeJS.Platform = process.platform): Chord {
  const raw = input.trim();
  if (!raw) throw new Error('empty hotkey');

  // Split on "+" but keep a trailing literal plus ("ctrl++" -> ctrl, "+").
  const tokens: string[] = [];
  const parts = raw.split('+');
  for (let i = 0; i < parts.length; i++) {
    const p = parts[i] ?? '';
    if (p === '' && i > 0 && i === parts.length - 1) {
      tokens.push('+');
    } else if (p !== '') {
      tokens.push(p);
    }
  }
  if (tokens.length === 0) throw new Error(`unparseable hotkey: ${input}`);

  // Everything before the final token is a modifier; the final token is the key.
  const mods: Modifier[] = [];
  for (let i = 0; i < tokens.length - 1; i++) {
    const t = (tokens[i] ?? '').toLowerCase();
    const mod = t === 'mod' ? (platform === 'darwin' ? 'cmd' : 'ctrl') : MOD_ALIASES[t];
    if (!mod) throw new Error(`unknown modifier "${t}" in hotkey: ${input}`);
    pushMod(mods, mod);
  }

  const last = (tokens[tokens.length - 1] ?? '').toLowerCase();
  const key: string = last === '+' ? '+' : (KEY_ALIASES[last] ?? last);
  if (!key) throw new Error(`hotkey has no key: ${input}`);
  if (key.length > 1 && !SPECIAL_KEYS.has(key)) {
    throw new Error(`unknown key "${key}" in hotkey: ${input}`);
  }
  return { mods, key };
}

function pushMod(mods: Modifier[], m: Modifier): void {
  if (!mods.includes(m)) mods.push(m);
}

/** Parse a space-separated sequence: "escape escape" or "ctrl+a k". */
export function parseSequence(input: string, platform: NodeJS.Platform = process.platform): Chord[] {
  return input
    .trim()
    .split(/\s+/)
    .filter(Boolean)
    .map((chunk) => parseChord(chunk, platform));
}

/* ---------------- macOS virtual key codes ---------------- */

export const MAC_KEY_CODES: Record<string, number> = {
  escape: 53,
  enter: 36,
  tab: 48,
  space: 49,
  backspace: 51,
  delete: 117,
  insert: 114,
  up: 126,
  down: 125,
  left: 123,
  right: 124,
  pageup: 116,
  pagedown: 121,
  home: 115,
  end: 119,
  capslock: 57,
  f1: 122,
  f2: 120,
  f3: 99,
  f4: 118,
  f5: 96,
  f6: 97,
  f7: 98,
  f8: 100,
  f9: 101,
  f10: 109,
  f11: 103,
  f12: 111,
  f13: 105,
  f14: 107,
  f15: 113,
  f16: 106,
  f17: 64,
  f18: 79,
  f19: 80,
  f20: 90,
};

/* ---------------- Windows virtual key codes -------------- */

export const WIN_VK: Record<string, number> = {
  escape: 0x1b,
  enter: 0x0d,
  tab: 0x09,
  space: 0x20,
  backspace: 0x08,
  delete: 0x2e,
  insert: 0x2d,
  up: 0x26,
  down: 0x28,
  left: 0x25,
  right: 0x27,
  pageup: 0x21,
  pagedown: 0x22,
  home: 0x24,
  end: 0x23,
  capslock: 0x14,
  f1: 0x70,
  f2: 0x71,
  f3: 0x72,
  f4: 0x73,
  f5: 0x74,
  f6: 0x75,
  f7: 0x76,
  f8: 0x77,
  f9: 0x78,
  f10: 0x79,
  f11: 0x7a,
  f12: 0x7b,
  f13: 0x7c,
  f14: 0x7d,
  f15: 0x7e,
  f16: 0x7f,
  f17: 0x80,
  f18: 0x81,
  f19: 0x82,
  f20: 0x83,
};

export const WIN_MOD_VK: Record<Modifier, number> = {
  // On Windows "cmd" means the Windows key; "mod" already resolved to ctrl above.
  cmd: 0x5b,
  ctrl: 0x11,
  alt: 0x12,
  shift: 0x10,
};

/** Media keys, mapped per platform by the injector. */
export const MEDIA_KEYS = ['playpause', 'next', 'prev', 'volup', 'voldown', 'mute'] as const;
export type MediaKey = (typeof MEDIA_KEYS)[number];

export const WIN_MEDIA_VK: Record<MediaKey, number> = {
  playpause: 0xb3,
  next: 0xb0,
  prev: 0xb1,
  volup: 0xaf,
  voldown: 0xae,
  mute: 0xad,
};

/** macOS uses NX system-defined events; these are the NX_KEYTYPE_* constants. */
export const MAC_MEDIA_NX: Record<MediaKey, number> = {
  playpause: 16,
  next: 17,
  prev: 18,
  volup: 0,
  voldown: 1,
  mute: 7,
};
