import { config } from '../config';
import { AppError } from '../utils/errors';
import { run } from '../utils/exec';
import { withRetry } from '../utils/retry';

export interface ResolveInput {
  title: string;
  artist?: string;
  duration?: number;
  source?: string;
}

export interface ResolvedVideo {
  videoId: string;
  url: string;
  title: string;
  channel: string;
  duration: number;
  score: number;
  cached?: boolean;
}

interface SearchEntry {
  id?: string;
  title?: string;
  duration?: number;
  channel?: string;
  uploader?: string;
  url?: string;
  webpage_url?: string;
}

interface SearchResult {
  entries?: SearchEntry[];
}

interface CacheEntry {
  value: ResolvedVideo;
  at: number;
}

const CACHE_TTL_MS = 24 * 60 * 60 * 1000;
const CACHE_MAX = 400;
const cache = new Map<string, CacheEntry>();
const inflight = new Map<string, Promise<ResolvedVideo>>();

function normalizeText(input: string): string {
  return input
    .normalize('NFD')
    .replace(/[\u0300-\u036f]/g, '')
    .replace(/đ/g, 'd')
    .replace(/Đ/g, 'D')
    .toLowerCase()
    .replace(/[^a-z0-9]+/g, ' ')
    .trim();
}

function tokens(input: string): Set<string> {
  const normalized = normalizeText(input);
  if (!normalized) return new Set();
  return new Set(normalized.split(/\s+/).filter(Boolean));
}

function dice(a: string, b: string): number {
  const ta = tokens(a);
  const tb = tokens(b);
  if (ta.size === 0 || tb.size === 0) return 0;
  if (normalizeText(a) === normalizeText(b)) return 1;
  let common = 0;
  for (const token of ta) {
    if (tb.has(token)) common += 1;
  }
  return (2 * common) / (ta.size + tb.size);
}

function durationTolerance(duration: number): number {
  return duration <= 120 ? 2 : Math.max(3, Math.min(8, duration * 0.015));
}

function scoreCandidate(entry: SearchEntry, input: ResolveInput): { score: number; durationOk: boolean } | null {
  const platform = input.source === 'tiktok' ? 'tiktok' : 'youtube';
  if (!entry.id) return null;
  if (platform !== 'tiktok' && !/^[A-Za-z0-9_-]{11}$/.test(entry.id)) return null;
  const title = entry.title || '';
  if (!title) return null;

  const titleSim = dice(input.title, title);
  const channel = entry.channel || entry.uploader || '';
  const hasArtist = Boolean(input.artist && input.artist.trim());
  const channelSim = hasArtist ? dice(input.artist || '', channel) : 0;

  const entryDuration = Number(entry.duration);
  const inputDuration = Number(input.duration);
  let durationScore = 0.5;
  let durationOk = true;
  if (Number.isFinite(entryDuration) && entryDuration > 0 && Number.isFinite(inputDuration) && inputDuration > 0) {
    const diff = Math.abs(entryDuration - inputDuration);
    durationOk = diff <= durationTolerance(inputDuration);
    durationScore = diff <= 1.5 ? 1 : durationOk ? 0.7 : 0;
  }

  const weightTitle = 0.7;
  const weightChannel = hasArtist ? 0.2 : 0;
  const weightDuration = 0.1;
  const total = weightTitle + weightChannel + weightDuration;
  const score =
    (titleSim * weightTitle + channelSim * weightChannel + durationScore * weightDuration) / total;

  return { score, durationOk };
}

export function clearResolveCache(): void {
  cache.clear();
}

function cacheKey(input: ResolveInput): string {
  const duration = Number.isFinite(input.duration) ? Math.round(Number(input.duration)) : 0;
  const source = input.source === 'tiktok' ? 'tiktok' : 'youtube';
  return `${source}|${normalizeText(input.title)}|${normalizeText(input.artist || '')}|${duration}`;
}

async function searchYtDlp(input: ResolveInput, prefix = 'ytsearch8'): Promise<SearchEntry[]> {
  const query = `${input.title} ${input.artist || ''}`.replace(/\s+/g, ' ').trim().slice(0, 240);
  const args = [
    '--no-playlist',
    '--no-warnings',
    '--no-progress',
    '--flat-playlist',
    '--dump-single-json',
    `${prefix}:${query}`,
  ];
  if (config.cookiesPath) args.push('--cookies', config.cookiesPath);
  if (config.ytdlpJsRuntime) args.push('--js-runtimes', config.ytdlpJsRuntime);

  let stdout: string;
  try {
    const result = await withRetry(
      () => run(config.ytdlpPath, args, { timeoutMs: 60_000, maxBuffer: 64 * 1024 * 1024, retryable: true }),
      { max: 1, label: 'yt-dlp resolve' },
    );
    stdout = result.stdout;
  } catch {
    throw new AppError(
      'Không tìm kiếm được video để nhận diện. Hãy kiểm tra kết nối mạng của máy chủ.',
      502,
    );
  }

  try {
    const parsed = JSON.parse(stdout) as SearchResult;
    return Array.isArray(parsed.entries) ? parsed.entries : [];
  } catch {
    throw new AppError('Máy chủ nhận dạng video trả về dữ liệu không hợp lệ.', 502);
  }
}

async function doResolve(input: ResolveInput): Promise<ResolvedVideo> {
  const platform = input.source === 'tiktok' ? 'tiktok' : 'youtube';
  let entries: SearchEntry[] = [];
  if (platform === 'tiktok') {
    try {
      entries = await searchYtDlp(input, 'tiktoksearch8');
    } catch {
      entries = [];
    }
    if (!entries.length) {
      entries = await searchYtDlp(input, 'ytsearch8');
    }
  } else {
    entries = await searchYtDlp(input, 'ytsearch8');
  }
  let best: ResolvedVideo | null = null;

  for (const entry of entries) {
    const scored = scoreCandidate(entry, input);
    if (!scored || !scored.durationOk) continue;
    const titleSim = dice(input.title, entry.title || '');
    const channel = entry.channel || entry.uploader || '';
    const hasArtist = Boolean(input.artist && input.artist.trim());
    const channelSim = hasArtist ? dice(input.artist || '', channel) : 0;

    // Cần tiêu đề khớp tương đối; nếu có tên kênh thì kênh cũng phải khớp (tránh bản cover/reaction).
    if (titleSim < 0.5) continue;
    if (hasArtist && channelSim < 0.35 && titleSim < 0.92) continue;
    if (scored.score < 0.6) continue;

    const directUrl = (entry.webpage_url || entry.url || '').trim();
    const candidate: ResolvedVideo = {
      videoId: entry.id as string,
      url: /^https?:\/\//i.test(directUrl)
        ? directUrl
        : `https://www.youtube.com/watch?v=${entry.id}`,
      title: entry.title || input.title,
      channel,
      duration: Number(entry.duration) || Number(input.duration) || 0,
      score: Math.round(scored.score * 1000) / 1000,
    };
    if (!best || candidate.score > best.score) best = candidate;
  }

  if (!best) {
    throw new AppError(
      'Không tự nhận diện được video đang phát. Hãy bấm Chia sẻ → Lồng tiếng video, hoặc mở app và dán link video.',
      422,
    );
  }
  return best;
}

export async function resolveVideo(input: ResolveInput): Promise<ResolvedVideo> {
  const title = (input.title || '').trim();
  if (!title) throw new AppError('Thiếu tên video để nhận diện.', 400);
  if (title.length > 300) throw new AppError('Tên video quá dài.', 400);
  const artist = (input.artist || '').trim().slice(0, 200);
  const rawDuration = Number(input.duration);
  const duration = Number.isFinite(rawDuration) && rawDuration > 0 ? rawDuration : undefined;

  const source = input.source === 'tiktok' ? 'tiktok' : 'youtube';
  const key = cacheKey({ title, artist, duration, source });
  const now = Date.now();
  const hit = cache.get(key);
  if (hit && now - hit.at < CACHE_TTL_MS) {
    return { ...hit.value, cached: true };
  }
  if (hit) cache.delete(key);

  const pending = inflight.get(key);
  if (pending) return pending;

  const task = doResolve({ title, artist, duration, source })
    .then((value) => {
      cache.set(key, { value, at: Date.now() });
      while (cache.size > CACHE_MAX) {
        const oldest = cache.keys().next().value as string | undefined;
        if (!oldest) break;
        cache.delete(oldest);
      }
      return value;
    })
    .finally(() => {
      inflight.delete(key);
    });
  inflight.set(key, task);
  return task;
}
