import { config } from '../config';
import { ExternalError } from './errors';

export function sleep(ms: number): Promise<void> {
  return new Promise((resolve) => setTimeout(resolve, ms));
}

export function isRetryable(error: unknown): boolean {
  if (error instanceof ExternalError) return error.retryable;
  if (error instanceof Error) {
    const code = (error as NodeJS.ErrnoException).code;
    if (code && ['ECONNRESET', 'ETIMEDOUT', 'EAI_AGAIN', 'ECONNREFUSED', 'EPIPE'].includes(code)) {
      return true;
    }
    if (error.name === 'AbortError' || error.name === 'TimeoutError') return true;
    if (error.message.includes('fetch failed')) return true;
  }
  return false;
}

export interface RetryOptions {
  max?: number;
  baseMs?: number;
  label?: string;
  onRetry?: (attempt: number, error: unknown, waitMs: number) => void;
}

export async function withRetry<T>(fn: (attempt: number) => Promise<T>, options: RetryOptions = {}): Promise<T> {
  const max = options.max ?? config.retryMax;
  const baseMs = options.baseMs ?? config.retryBaseMs;
  let lastError: unknown;

  for (let attempt = 0; attempt <= max; attempt += 1) {
    try {
      return await fn(attempt);
    } catch (error) {
      lastError = error;
      if (attempt >= max || !isRetryable(error)) throw error;

      const hinted = error instanceof ExternalError ? error.retryAfterMs : undefined;
      const waitMs = Math.min(
        45_000,
        hinted ?? baseMs * 2 ** attempt + Math.floor(Math.random() * 400),
      );
      options.onRetry?.(attempt + 1, error, waitMs);
      if (options.label) {
        console.warn(`[retry] ${options.label}: lần ${attempt + 1} thất bại, chờ ${waitMs}ms`);
      }
      await sleep(waitMs);
    }
  }

  throw lastError;
}

export function createLimiter(max: number) {
  const limit = Math.max(1, Math.floor(max));
  let active = 0;
  const queue: Array<() => void> = [];

  const release = () => {
    active -= 1;
    const next = queue.shift();
    if (next) next();
  };

  return function runLimited<T>(task: () => Promise<T>): Promise<T> {
    return new Promise<T>((resolve, reject) => {
      const start = () => {
        active += 1;
        task().then(resolve, reject).finally(release);
      };
      if (active < limit) start();
      else queue.push(start);
    });
  };
}

const videoLocks = new Map<string, Promise<void>>();

export async function withVideoLock<T>(videoId: string, task: () => Promise<T>): Promise<T> {
  const previous = videoLocks.get(videoId) ?? Promise.resolve();
  let release!: () => void;
  const gate = new Promise<void>((resolve) => {
    release = resolve;
  });
  videoLocks.set(videoId, previous.then(() => gate));
  await previous;
  try {
    return await task();
  } finally {
    release();
  }
}
