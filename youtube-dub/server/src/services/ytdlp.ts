import fs from 'node:fs';
import path from 'node:path';
import { config } from '../config';
import { AppError, ExternalError } from '../utils/errors';
import { run } from '../utils/exec';
import { ensureDir, listFiles } from '../utils/fs';
import { withRetry } from '../utils/retry';

export interface YtdlpInfo {
  id: string;
  title?: string;
  description?: string;
  duration?: number;
  language?: string;
  subtitles?: Record<string, unknown>;
  automatic_captions?: Record<string, unknown>;
  is_live?: boolean;
  live_status?: string;
  _type?: string;
  entries?: unknown[];
  webpage_url?: string;
}

function baseArgs(): string[] {
  const args: string[] = ['--no-playlist', '--no-warnings', '--no-progress'];
  if (config.cookiesPath) {
    if (fs.existsSync(config.cookiesPath)) {
      args.push('--cookies', config.cookiesPath);
    } else {
      console.warn(`[yt-dlp] COOKIES_PATH không tồn tại: ${config.cookiesPath}`);
    }
  }
  if (config.ytdlpJsRuntime) {
    args.push('--js-runtimes', config.ytdlpJsRuntime);
  }
  return args;
}

export function normalizeYouTubeUrl(input: string): string | null {
  const trimmed = input.trim();
  if (!trimmed) return null;
  const candidate = /^[a-z][a-z0-9+.-]*:\/\//i.test(trimmed) ? trimmed : `https://${trimmed}`;
  try {
    const url = new URL(candidate);
    if (url.protocol !== 'http:' && url.protocol !== 'https:') return null;
    const host = url.hostname.toLowerCase().replace(/^www\./, '');
    const allowed = new Set([
      'youtube.com',
      'm.youtube.com',
      'music.youtube.com',
      'youtu.be',
      'youtube-nocookie.com',
    ]);
    if (!allowed.has(host)) return null;
    return url.toString();
  } catch {
    return null;
  }
}

export async function getInfo(url: string): Promise<YtdlpInfo> {
  let stdout: string;
  try {
    const result = await withRetry(
      () =>
        run(config.ytdlpPath, [...baseArgs(), '--skip-download', '-J', url], {
          timeoutMs: 150_000,
          maxBuffer: 128 * 1024 * 1024,
          retryable: true,
        }),
      { max: 2, label: 'yt-dlp info' },
    );
    stdout = result.stdout;
  } catch (error) {
    throw new AppError(
      'Không lấy được thông tin video. Video có thể bị chặn, riêng tư hoặc cần cookies. Hãy thử tải file lên thay thế.',
      422,
    );
  }

  let info: YtdlpInfo;
  try {
    info = JSON.parse(stdout) as YtdlpInfo;
  } catch {
    throw new AppError('yt-dlp trả về dữ liệu không hợp lệ. Hãy thử lại hoặc tải file lên.', 502);
  }

  if (info._type === 'playlist' || (Array.isArray(info.entries) && !info.id)) {
    throw new AppError('Link này là danh sách phát. Hãy dán link của một video cụ thể.', 400);
  }
  if (info.is_live || info.live_status === 'is_live' || info.live_status === 'is_upcoming') {
    throw new AppError('Video đang phát trực tiếp hoặc sắp phát, chưa hỗ trợ lồng tiếng.', 400);
  }
  if (!info.id || !/^[A-Za-z0-9_-]{1,80}$/.test(info.id)) {
    throw new AppError('Không xác định được ID video YouTube.', 422);
  }
  const duration = Number(info.duration);
  if (!Number.isFinite(duration) || duration <= 0) {
    throw new AppError('Video không có thời lượng hợp lệ nên chưa thể lồng tiếng.', 422);
  }

  info.duration = duration;
  info.title = info.title || 'Video YouTube';
  info.description = info.description || '';
  return info;
}

export async function downloadSubtitles(
  url: string,
  code: string,
  manual: boolean,
  destDir: string,
): Promise<string> {
  await ensureDir(destDir);
  const args = [
    ...baseArgs(),
    '--skip-download',
    manual ? '--write-subs' : '--write-auto-subs',
    '--sub-langs',
    code,
    '--sub-format',
    'json3',
    '-o',
    path.join(destDir, 'sub'),
    url,
  ];

  try {
    await run(config.ytdlpPath, args, { timeoutMs: 240_000, retryable: true });
  } catch (error) {
    throw new AppError('Không tải được phụ đề của video. Sẽ thử nhận dạng từ audio.', 502);
  }

  const files = (await listFiles(destDir)).filter((file) => file.endsWith('.json3'));
  if (!files.length) {
    throw new AppError('Không tìm thấy file phụ đề json3 sau khi tải.', 502);
  }
  const preferred = files.find((file) => file.includes(code)) || files[0];
  return preferred;
}

export async function downloadAudio(url: string, destDir: string): Promise<string> {
  await ensureDir(destDir);
  const args = [
    ...baseArgs(),
    '--continue',
    '-f',
    'bestaudio/best',
    '-o',
    path.join(destDir, 'source.%(ext)s'),
    url,
  ];

  try {
    await withRetry(
      () => run(config.ytdlpPath, args, { timeoutMs: 45 * 60_000, retryable: true }),
      { max: 1, label: 'yt-dlp audio' },
    );
  } catch (error) {
    if (error instanceof ExternalError) {
      console.warn(`[yt-dlp] tải audio lỗi: ${error.message}`);
    }
    throw new AppError(
      'Không tải được audio từ YouTube. Video có thể bị chặn hoặc cần cookies; hãy thử tải file lên thay thế.',
      422,
    );
  }

  const files = (await listFiles(destDir)).filter(
    (file) => path.basename(file).startsWith('source.') && !file.endsWith('.part'),
  );
  if (!files.length) {
    throw new AppError('yt-dlp không trả về file audio nào.', 502);
  }
  return files[0];
}
