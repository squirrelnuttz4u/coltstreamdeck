type Level = 'debug' | 'info' | 'warn' | 'error';

const ORDER: Record<Level, number> = { debug: 10, info: 20, warn: 30, error: 40 };

const COLOR: Record<Level, string> = {
  debug: '[90m',
  info: '[36m',
  warn: '[33m',
  error: '[31m',
};
const RESET = '[0m';

let threshold: number = ORDER.info;
let useColor = process.stdout.isTTY === true && !process.env.NO_COLOR;

export function setLogLevel(level: Level): void {
  threshold = ORDER[level];
}

export function setColor(enabled: boolean): void {
  useColor = enabled;
}

function stamp(): string {
  const d = new Date();
  const p = (n: number, w = 2) => String(n).padStart(w, '0');
  return `${p(d.getHours())}:${p(d.getMinutes())}:${p(d.getSeconds())}.${p(d.getMilliseconds(), 3)}`;
}

function emit(level: Level, scope: string, args: unknown[]): void {
  if (ORDER[level] < threshold) return;
  const tag = `${stamp()} ${level.toUpperCase().padEnd(5)} [${scope}]`;
  const head = useColor ? `${COLOR[level]}${tag}${RESET}` : tag;
  const sink = level === 'error' || level === 'warn' ? console.error : console.log;
  sink(head, ...args);
}

export interface Logger {
  debug(...args: unknown[]): void;
  info(...args: unknown[]): void;
  warn(...args: unknown[]): void;
  error(...args: unknown[]): void;
}

export function createLogger(scope: string): Logger {
  return {
    debug: (...a) => emit('debug', scope, a),
    info: (...a) => emit('info', scope, a),
    warn: (...a) => emit('warn', scope, a),
    error: (...a) => emit('error', scope, a),
  };
}
