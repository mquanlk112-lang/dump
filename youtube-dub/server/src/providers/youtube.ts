import { config } from '../config';
import { AppError } from '../utils/errors';
import { run } from '../utils/exec';
import { withRetry } from '../utils/retry';
import { fetchInfoRaw, type YtdlpInfo } from '../services/ytdlp';
import {
  channelSimilarity,
  cleanTitle,
  dice,
  durationTolerance,
  normalizeText,
} from './score';
import type { PlatformProvider, ResolveInput, ResolvedVideo } from './types';

/**
 * Provider YouTube: nền tảng duy nhất tìm kiếm được theo tên miễn phí.
 * Tìm qua trang kết quả YouTube (HTML nhúng JSON) cho nhanh, dự phòng bằng
 * yt-dlp ytsearch. Chấm điểm theo độ giống tiêu đề/cênh/thời lượng.
 */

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

const SEARCH_RESULTS = 12;
const YOUTUBE_ID_RE = /^[A-Za-z0-9_-]{11}$/;

function youtubeIdFromUrl(raw: string): string | null {
  const trimmed = (raw || '').trim();
  if (!trimmed) return null;
  if (YOUTUBE_ID_RE.test(trimmed)) return trimmed;
  try {
    const url = new URL(trimmed);
    const host = url.hostname.toLowerCase();
    if (host === 'youtu.be') {
      const id = url.pathname.split('/').filter(Boolean)[0] || '';
      return YOUTUBE_ID_RE.test(id) ? id : null;
    }
    if (host.endsWith('youtube.com')) {
      const v = url.searchParams.get('v') || '';
      if (YOUTUBE_ID_RE.test(v)) return v;
      const parts = url.pathname.split('/').filter(Boolean);
      if ((parts[0] === 'shorts' || parts[0] === 'live' || parts[0] === 'embed') && parts[1] && YOUTUBE_ID_RE.test(parts[1])) {
        return parts[1];
      }
    }
  } catch {
    return null;
  }
  return null;
}

function queryVariants(input: ResolveInput): string[] {
  const rawTitle = input.title.replace(/\s+/g, ' ').trim();
  const title = cleanTitle(rawTitle) || rawTitle;
  const artist = (input.artist || '').replace(/\s+/g, ' ').trim();
  const words = title.split(' ').filter(Boolean);
  const firstWords = words.slice(0, 9).join(' ');
  const noBrackets = title
    .replace(/\([^)]*\)/g, ' ')
    .replace(/\[[^\]]*\]/g, ' ')
    .replace(/\s+/g, ' ')
    .trim();
  // Bỏ emoji/ký hiệu trang trí để truy vấn sạch hơn khi tiêu đề có nhiều icon.
  const plain = title
    .replace(/[\u{1F000}-\u{1FAFF}\u{2600}-\u{27BF}\u{FE0F}\u{200D}]/gu, ' ')
    .replace(/[|•·~`^*_+=<>{}[\]\\/@#$%&]+/g, ' ')
    .replace(/\s+/g, ' ')
    .trim();
  const quoted = title.replace(/"/g, '').trim();

  const variants = [
    `${title} ${artist}`.trim(),
    title,
    quoted ? `"${quoted}"${artist ? ` ${artist}` : ''}` : '',
    artist && firstWords ? `${artist} ${firstWords}` : '',
    noBrackets && noBrackets !== title ? `${noBrackets} ${artist}`.trim() : '',
    plain && plain !== title ? `${plain} ${artist}`.trim() : '',
  ];

  const seen = new Set<string>();
  const result: string[] = [];
  for (const variant of variants) {
    const q = variant.replace(/\s+/g, ' ').trim().slice(0, 240);
    if (q.length < 3) continue;
    const key = normalizeText(q);
    if (seen.has(key)) continue;
    seen.add(key);
    result.push(q);
  }
  return result.slice(0, 6);
}

interface ScoredCandidate {
  score: number;
  titleSim: number;
  channelSim: number;
  durationScore: number;
  durationOk: boolean;
  strong: boolean;
}

function scoreCandidate(entry: SearchEntry, input: ResolveInput): ScoredCandidate | null {
  if (!entry.id) return null;
  if (!YOUTUBE_ID_RE.test(entry.id)) return null;
  const title = entry.title || '';
  if (!title) return null;

  const titleSim = dice(cleanTitle(input.title) || input.title, title);
  const channel = entry.channel || entry.uploader || '';
  const hasArtist = Boolean(input.artist && input.artist.trim());
  const channelSim = hasArtist ? channelSimilarity(input.artist || '', channel) : 0;

  const entryDuration = Number(entry.duration);
  const inputDuration = Number(input.duration);
  let durationScore = 0.5;
  let durationOk = true;

  if (Number.isFinite(inputDuration) && inputDuration > 0) {
    if (Number.isFinite(entryDuration) && entryDuration > 0) {
      const diff = Math.abs(entryDuration - inputDuration);
      durationOk = diff <= durationTolerance(inputDuration);
      durationScore = diff <= 1.5 ? 1 : durationOk ? 0.82 : 0;
    } else {
      // Video đang xem có thời lượng nhưng kết quả không có thời lượng (livestream,
      // video bị ẩn...) — chỉ chấp nhận nếu tiêu đề và kênh khớp rất mạnh.
      durationScore = 0.1;
      durationOk = false;
    }
  }

  const score = titleSim * 0.65 + channelSim * 0.2 + durationScore * 0.15;
  const strong =
    durationOk &&
    ((durationScore >= 0.99 && titleSim >= 0.94 && (channelSim >= 0.5 || !hasArtist)) ||
      // Tiêu đề gần như trùng khít + đúng kênh: đủ chắc dù thời lượng lệch chút
      // (video bị cắt/ghép lại, livestream không có thời lượng...) hay thiếu thời lượng.
      (titleSim >= 0.95 && channelSim >= 0.9));
  return { score, titleSim, channelSim, durationScore, durationOk, strong };
}

/* ------------------------- Tìm kiếm YouTube trực tiếp ------------------------- */

function decodeJsString(raw: string): string {
  let out = '';
  for (let i = 0; i < raw.length; i += 1) {
    const ch = raw[i];
    if (ch !== '\\') {
      out += ch;
      continue;
    }
    const next = raw[++i];
    if (next === 'x') {
      const code = parseInt(raw.slice(i + 1, i + 3), 16);
      if (Number.isFinite(code)) out += String.fromCharCode(code);
      i += 2;
    } else if (next === 'u') {
      const code = parseInt(raw.slice(i + 1, i + 5), 16);
      if (Number.isFinite(code)) out += String.fromCharCode(code);
      i += 4;
    } else if (next === 'n') out += '\n';
    else if (next === 'r') out += '\r';
    else if (next === 't') out += '\t';
    else if (next === 'b') out += '\b';
    else if (next === 'f') out += '\f';
    else if (next !== undefined) out += next;
  }
  return out;
}

function parseDurationText(value: string): number | undefined {
  const text = value.trim();
  if (!text || !/^\d+(?::\d{1,2}){1,2}$/.test(text)) return undefined;
  const parts = text.split(':').map((part) => Number(part));
  if (parts.some((part) => !Number.isFinite(part))) return undefined;
  if (parts.length === 2) return parts[0] * 60 + parts[1];
  if (parts.length === 3) return parts[0] * 3600 + parts[1] * 60 + parts[2];
  return undefined;
}

function runsText(value: unknown): string {
  if (!value || typeof value !== 'object') return '';
  const record = value as { runs?: Array<{ text?: unknown }>; simpleText?: unknown };
  if (typeof record.simpleText === 'string') return record.simpleText;
  if (Array.isArray(record.runs)) {
    return record.runs
      .map((run) => (run && typeof run.text === 'string' ? run.text : ''))
      .join('');
  }
  return '';
}

function collectVideoEntries(node: unknown, out: SearchEntry[], seen: Set<string>, depth = 0): void {
  if (!node || typeof node !== 'object' || depth > 32) return;
  if (Array.isArray(node)) {
    for (const item of node) collectVideoEntries(item, out, seen, depth + 1);
    return;
  }
  const record = node as Record<string, unknown>;

  const mobile = record.videoWithContextRenderer as Record<string, unknown> | undefined;
  if (mobile && typeof mobile === 'object') {
    const id = typeof mobile.videoId === 'string' ? mobile.videoId : '';
    const title = runsText(mobile.headline);
    const channel =
      runsText(mobile.shortBylineText) || runsText(mobile.ownerText) || runsText(mobile.longBylineText);
    const duration = parseDurationText(runsText(mobile.lengthText));
    if (id && title && !seen.has(id)) {
      seen.add(id);
      out.push({ id, title, channel, duration });
    }
  }

  const desktop = record.videoRenderer as Record<string, unknown> | undefined;
  if (desktop && typeof desktop === 'object') {
    const id = typeof desktop.videoId === 'string' ? desktop.videoId : '';
    const title = runsText(desktop.title);
    const channel = runsText(desktop.ownerText) || runsText(desktop.longBylineText);
    const duration = parseDurationText(runsText(desktop.lengthText));
    if (id && title && !seen.has(id)) {
      seen.add(id);
      out.push({ id, title, channel, duration });
    }
  }

  for (const key of Object.keys(record)) {
    if (key === 'videoWithContextRenderer' || key === 'videoRenderer') continue;
    collectVideoEntries(record[key], out, seen, depth + 1);
  }
}

async function searchYouTubeHtml(query: string): Promise<SearchEntry[]> {
  const url = `https://www.youtube.com/results?search_query=${encodeURIComponent(query)}&hl=en&gl=US`;
  const controller = new AbortController();
  const timer = setTimeout(() => controller.abort(), 12_000);
  try {
    const response = await fetch(url, {
      headers: {
        'User-Agent':
          'Mozilla/5.0 (Linux; Android 13; PDSM00) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/131.0.0.0 Mobile Safari/537.36',
        'Accept-Language': 'en-US,en;q=0.9',
      },
      signal: controller.signal,
    });
    if (!response.ok) return [];
    const html = await response.text();
    const single = html.match(/ytInitialData\s*=\s*'((?:\\.|[^'\\])*)'/);
    const dbl = !single ? html.match(/ytInitialData\s*=\s*"((?:\\.|[^"\\])*)"/) : null;
    const raw = single ? decodeJsString(single[1]) : dbl ? decodeJsString(dbl[1]) : '';
    if (!raw) return [];
    const data: unknown = JSON.parse(raw);
    const entries: SearchEntry[] = [];
    collectVideoEntries(data, entries, new Set());
    return entries.slice(0, 30);
  } catch {
    return [];
  } finally {
    clearTimeout(timer);
  }
}

async function searchYtDlp(query: string): Promise<SearchEntry[]> {
  const args = [
    '--no-playlist',
    '--no-warnings',
    '--no-progress',
    '--flat-playlist',
    '--dump-single-json',
    `ytsearch${SEARCH_RESULTS}:${query}`,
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
    return [];
  }

  try {
    const parsed = JSON.parse(stdout) as SearchResult;
    return Array.isArray(parsed.entries) ? parsed.entries : [];
  } catch {
    return [];
  }
}

function toResolved(entry: SearchEntry, input: ResolveInput, score: number): ResolvedVideo {
  const channel = entry.channel || entry.uploader || '';
  return {
    videoId: entry.id as string,
    url: `https://www.youtube.com/watch?v=${entry.id}`,
    title: entry.title || input.title,
    channel,
    duration: Number(entry.duration) || Number(input.duration) || 0,
    score: Math.round(score * 1000) / 1000,
    platform: 'youtube',
  };
}

async function resolveByTitleSearch(input: ResolveInput): Promise<ResolvedVideo> {
  const variants = queryVariants(input);
  const hasArtist = Boolean(input.artist && input.artist.trim());
  const seen = new Set<string>();
  let best: ResolvedVideo | null = null;
  let bestScore = -1;
  let searched = 0;

  const evaluate = (entries: SearchEntry[], primaryQuery = false): ResolvedVideo | null => {
    for (let index = 0; index < entries.length; index += 1) {
      const entry = entries[index];
      const id = entry.id;
      if (!id || seen.has(id)) continue;
      seen.add(id);

      const scored = scoreCandidate(entry, input);
      if (!scored || !scored.durationOk) continue;

      // YouTube đôi khi thử nghiệm tiêu đề khác (A/B) hoặc đổi tiêu đề sau khi đăng,
      // khiến chữ khớp ít dù kết quả đầu tiên của truy vấn "tiêu đề + kênh" vẫn đúng.
      // Kênh khớp mạnh + thời lượng khớp gần như tuyệt đối + đứng đầu truy vấn chính là đủ tin.
      if (
        primaryQuery &&
        index <= 1 &&
        scored.channelSim >= 0.85 &&
        scored.durationScore >= 0.99 &&
        scored.titleSim >= 0.3
      ) {
        return toResolved(entry, input, scored.score);
      }

      if (scored.titleSim < 0.52) continue;
      if (scored.score < 0.56) continue;
      if (hasArtist && scored.channelSim < 0.35 && scored.titleSim < 0.9) continue;
      if (hasArtist && scored.channelSim < 0.35 && scored.durationScore < 0.99) continue;

      if (scored.score > bestScore) {
        bestScore = scored.score;
        best = toResolved(entry, input, scored.score);
      }
      if (scored.strong) {
        return toResolved(entry, input, scored.score);
      }
    }
    return null;
  };

  // Trang kết quả YouTube mobile trả JSON nhúng, nhanh và ổn định hơn gọi yt-dlp
  // cho từng truy vấn. Thử nhiều biến thể truy vấn để bắt được video có tiêu đề dài/emoji.
  for (let qi = 0; qi < variants.length; qi += 1) {
    const entries = await searchYouTubeHtml(variants[qi]);
    if (!entries.length) continue;
    searched += 1;
    const found = evaluate(entries, qi === 0);
    if (found) return found;
  }

  // Dự phòng: yt-dlp ytsearch cho vài truy vấn chính nếu trang HTML bị chặn/đổi cấu trúc.
  for (let qi = 0; qi < Math.min(3, variants.length); qi += 1) {
    const entries = await searchYtDlp(variants[qi]);
    if (!entries.length) continue;
    searched += 1;
    const found = evaluate(entries, qi === 0);
    if (found) return found;
  }

  // Lượt cuối: trang kết quả YouTube đôi khi bỏ sót video đích ở lượt đầu; thử lại
  // bằng truy vấn chính kèm "video" để tránh cùng một trang kết quả bị thiếu.
  if (!best && variants.length > 0) {
    const entries = await searchYouTubeHtml(`${variants[0]} video`);
    if (entries.length) {
      searched += 1;
      const found = evaluate(entries);
      if (found) return found;
    }
  }

  if (!best) {
    console.log(`[resolve/youtube] không khớp "${input.title.slice(0, 70)}" sau ${searched} truy vấn`);
    if (searched === 0) {
      throw new AppError(
        'Không tìm kiếm được video để nhận diện. Hãy kiểm tra kết nối mạng của máy chủ.',
        502,
      );
    }
    throw new AppError(
      'Không tự nhận diện được video đang phát. Hãy bấm Chia sẻ → Lồng tiếng video, hoặc mở app và dán link video.',
      422,
    );
  }
  return best;
}

export const youtubeProvider: PlatformProvider = {
  id: 'youtube',
  label: 'YouTube',
  capabilities: {
    resolveByTitle: true,
    resolveByMediaId: true,
    directUrl: true,
    subtitles: true,
    upload: false,
  },

  matchesUrl(url: string): boolean {
    try {
      const host = new URL(url).hostname.toLowerCase();
      return host === 'youtu.be' || host === 'youtube.com' || host.endsWith('.youtube.com');
    } catch {
      return false;
    }
  },

  normalizeUrl(url: string): string | null {
    const id = youtubeIdFromUrl(url);
    if (id) return `https://www.youtube.com/watch?v=${id}`;
    // Link kênh/trang khác của youtube.com: yt-dlp tự xử lý để báo lỗi phù hợp.
    return this.matchesUrl(url) ? url : null;
  },

  internalId(info: YtdlpInfo): string {
    const raw = (info.id || '').trim();
    if (YOUTUBE_ID_RE.test(raw)) return raw;
    const fromWeb = youtubeIdFromUrl(info.webpage_url || '');
    if (fromWeb) return fromWeb;
    return raw;
  },

  async getInfo(url: string): Promise<YtdlpInfo> {
    const normalized = this.normalizeUrl(url) || url;
    const info = await fetchInfoRaw(normalized);
    info.id = this.internalId(info) || info.id;
    info.webpage_url = normalized;
    return info;
  },

  async resolve(input: ResolveInput): Promise<ResolvedVideo> {
    // Đường nhanh nhất: app công khai ID/URI video thì khỏi tìm kiếm.
    const directId =
      youtubeIdFromUrl(input.mediaUri || '') || youtubeIdFromUrl(input.mediaId || '');
    if (directId) {
      return {
        videoId: directId,
        url: `https://www.youtube.com/watch?v=${directId}`,
        title: input.title || 'Video',
        channel: input.artist || '',
        duration: Number(input.duration) || 0,
        score: 1,
        platform: 'youtube',
      };
    }
    if (!input.title.trim()) {
      throw new AppError('Thiếu tên video để nhận diện.', 400);
    }
    return resolveByTitleSearch(input);
  },
};
