import { execFile } from 'node:child_process';
import { ExternalError, truncate } from './errors';

export interface RunOptions {
  timeoutMs?: number;
  maxBuffer?: number;
  cwd?: string;
  env?: NodeJS.ProcessEnv;
  retryable?: boolean;
}

export interface RunResult {
  stdout: string;
  stderr: string;
}

export function run(command: string, args: string[], options: RunOptions = {}): Promise<RunResult> {
  return new Promise((resolve, reject) => {
    execFile(
      command,
      args,
      {
        timeout: options.timeoutMs ?? 120_000,
        maxBuffer: options.maxBuffer ?? 16 * 1024 * 1024,
        cwd: options.cwd,
        env: { ...process.env, ...options.env },
        windowsHide: true,
      },
      (error, stdout, stderr) => {
        const out = String(stdout ?? '');
        const err = String(stderr ?? '');
        if (error) {
          const detail = truncate(err || error.message, 1200);
          reject(
            new ExternalError(`${command} thất bại: ${detail}`, {
              retryable: options.retryable ?? false,
            }),
          );
          return;
        }
        resolve({ stdout: out, stderr: err });
      },
    );
  });
}
