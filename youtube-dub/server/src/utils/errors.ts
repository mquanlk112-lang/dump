export class AppError extends Error {
  status: number;

  constructor(message: string, status = 400) {
    super(message);
    this.name = 'AppError';
    this.status = status;
  }
}

export interface ExternalErrorOptions {
  status?: number;
  retryable?: boolean;
  retryAfterMs?: number;
}

export class ExternalError extends Error {
  status?: number;
  retryable: boolean;
  retryAfterMs?: number;

  constructor(message: string, options: ExternalErrorOptions = {}) {
    super(message);
    this.name = 'ExternalError';
    this.status = options.status;
    this.retryable = options.retryable ?? true;
    this.retryAfterMs = options.retryAfterMs;
  }
}

export function errorMessage(error: unknown): string {
  if (error instanceof AppError || error instanceof ExternalError) return error.message;
  if (error instanceof Error) return error.message;
  return 'Có lỗi không xác định xảy ra.';
}

export function truncate(value: string, max: number): string {
  const text = value.replace(/\s+/g, ' ').trim();
  return text.length > max ? `${text.slice(0, max)}…` : text;
}
