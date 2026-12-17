import { config } from '../config';
import { AppError, errorMessage } from '../utils/errors';
import { run } from '../utils/exec';
import { withRetry } from '../utils/retry';
import { fetchInfoRaw, sanitizeIdPart, type YtdlpInfo } from '../services/ytdlp';
import { cleanTitle, titleSimilarity } from './score';
import type { PlatformProvider, ResolveInput, ResolvedVideo } from './types';

/**
 * Provider TikTok — API riêng, KHÔNG dùng chung cách tìm của YouTube vì:
 * - yt-dlp đã bỏ tìm kiếm TikTok (tiktoksearch chết), trang web cần chữ ký nên không dò theo tên được.
 * - Link www.tiktok.com/video/<id> bị TikTok chuyển hướng 404; dạng chạy được là m.tiktok.com/v/<id>.html.
 * Đường nhận diện của provider này:
 * 1) App công khai media ID/URI -> dựng link m.tiktok.com trực tiếp (chắc chắn nhất).
 * 2) Biết @username của tác giả -> liệt kê video mới nhất trên trang tác giả bằng
 *    yt-dlp (tiktok:user), khớp theo thời lượng + độ giống tiêu đề/mô tả.
 * 3) Ngoài hai đường trên thì báo rõ để người dùng Chia sẻ → Lồng tiếng video hoặc dán link.
 */

interface TikTokEntry {
  id?: string;
  title?: string;
  duration?: number;
  webpage_url?: string;
  url?: string;
}

const DIGITS_RE = /^\d{10,}$/;

/** Lấy ID số từ chuỗi mediaId/mediaUri hơi lộn xộn (vd. tiktok-737..., .../123...html). */
function looseTikTokId(value: string): string | null {
  const text = (value || '').trim();
  if (!text) return null;
  if (DIGITS_RE.test(text)) return text;
  const direct = tiktokIdFromUrl(text);
  if (direct) return direct;
  const embedded = text.match(/(?:^|\D)(\d{15,})(?:\D|$)/);
  return embedded ? embedded[1] : null;
}

export function tiktokIdFromUrl(raw: string): string | null {
  const text = (raw || '').trim();
  if (!text) return null;
  if (DIGITS_RE.test(text)) return text;
  const patterns = [
    /tiktok\.com\/v\/(\d+)/i,
    /tiktok\.com\/@[\w.-]+\/video\/(\d+)/i,
    /tiktok\.com\/video\/(\d+)/i,
    /tiktok\.com\/@[\w.-]+\/photo\/(\d+)/i,
  ];
  for (const pattern of patterns) {
    const match = text.match(pattern);
    if (match && DIGITS_RE.test(match[1])) return match[1];
  }
  return null;
}

function canonicalTikTokUrl(id: string): string {
  return `https://m.tiktok.com/v/${id}.html`;
}

function isTikTokHost(url: string): boolean {
  try {
    const host = new URL(url).hostname.toLowerCase();
    return host === 'tiktok.com' || host.endsWith('.tiktok.com');
  } catch {
    return false;
  }
}

function isShortLink(url: string): boolean {
  try {
    const parsed = new URL(url);
    const host = parsed.hostname.toLowerCase();
    return (
      host === 'vm.tiktok.com' ||
      host === 'vt.tiktok.com' ||
      (isTikTokHost(url) && /^\/t\//i.test(parsed.pathname))
    );
  } catch {
    return false;
  }
}

function usernameFromArtist(artist: string): string | null {
  const raw = (artist || '').trim().replace(/^@/, '');
  // Chỉ chấp nhận handle một token; tên hiển thị có khoảng trắng thì không dò được trang tác giả.
  if (!/^[A-Za-z0-9._-]{2,24}$/.test(raw)) return null;
  const lowered = raw.toLowerCase();
  // Chỉ chặn các từ vô nghĩa hay gặp; "@tiktok" là tài khoản thật nên vẫn hợp lệ.
  if (['unknown', 'user', 'video'].includes(lowered)) return null;
  return raw;
}

async function fetchUserEntries(username: string, limit = 30): Promise<TikTokEntry[]> {
  const args = [
    '--no-warnings',
    '--no-progress',
    '--flat-playlist',
    '--playlist-end',
    String(limit),
    '--dump-single-json',
    `https://www.tiktok.com/@${encodeURIComponent(username)}`,
  ];
  if (config.cookiesPath) args.push('--cookies', config.cookiesPath);
  if (config.ytdlpJsRuntime) args.push('--js-runtimes', config.ytdlpJsRuntime);

  try {
    const result = await withRetry(
      () => run(config.ytdlpPath, args, { timeoutMs: 90_000, maxBuffer: 64 * 1024 * 1024, retryable: true }),
      { max: 1, label: 'yt-dlp tiktok user' },
    );
    const parsed = JSON.parse(result.stdout) as { entries?: TikTokEntry[] };
    return Array.isArray(parsed.entries) ? parsed.entries : [];
  } catch {
    return [];
  }
}

function durationScore(entryDuration: number | undefined, inputDuration: number | undefined): number {
  if (!inputDuration || inputDuration <= 0) return 0.35;
  if (!entryDuration || entryDuration <= 0) return 0.35;
  const diff = Math.abs(entryDuration - inputDuration);
  if (diff <= 1.5) return 1;
  if (diff <= 3) return 0.85;
  if (diff <= 5) return 0.6;
  return 0;
}

const GUIDANCE =
  'TikTok chưa tự nhận diện được video này. Hãy bấm Chia sẻ → Lồng tiếng video trong TikTok, hoặc mở app Lồng tiếng video và dán link TikTok.';

export const tiktokProvider: PlatformProvider = {
  id: 'tiktok',
  label: 'TikTok',
  capabilities: {
    resolveByTitle: false,
    resolveByMediaId: true,
    directUrl: true,
    subtitles: false,
    upload: false,
  },

  matchesUrl(url: string): boolean {
    return isTikTokHost(url);
  },

  normalizeUrl(url: string): string | null {
    const id = tiktokIdFromUrl(url);
    if (id) return canonicalTikTokUrl(id);
    // Link rút gọn vm/vt.tiktok.com: yt-dlp có extractor riêng, giữ nguyên để tự chuyển hướng.
    if (isShortLink(url)) return url;
    return null;
  },

  internalId(info: YtdlpInfo): string {
    const raw = (info.id || '').trim();
    if (DIGITS_RE.test(raw)) return `tiktok-${raw}`;
    const fromWeb = tiktokIdFromUrl(info.webpage_url || '');
    if (fromWeb) return `tiktok-${fromWeb}`;
    return `tiktok-${sanitizeIdPart(raw) || 'unknown'}`;
  },

  async getInfo(url: string): Promise<YtdlpInfo> {
    const normalized = this.normalizeUrl(url) || url;
    const info = await fetchInfoRaw(normalized);
    info.id = this.internalId(info);
    info.webpage_url = normalized;
    return info;
  },

  async resolve(input: ResolveInput): Promise<ResolvedVideo> {
    // 1) URI app công khai: có ID thì dựng link chuẩn, link rút gọn thì nhờ yt-dlp mở ra.
    const uriId = looseTikTokId(input.mediaUri || '');
    if (uriId) {
      return {
        videoId: `tiktok-${uriId}`,
        url: canonicalTikTokUrl(uriId),
        title: input.title || 'Video TikTok',
        channel: input.artist || '',
        duration: Number(input.duration) || 0,
        score: 1,
        platform: 'tiktok',
      };
    }
    if (input.mediaUri && isTikTokHost(input.mediaUri) && isShortLink(input.mediaUri)) {
      // Link vm/vt hoặc /t/ không chứa ID; mở bằng yt-dlp để lấy ID thật, nếu có.
      try {
        const info = await fetchInfoRaw(input.mediaUri.trim());
        const id =
          looseTikTokId(info.id || '') ||
          tiktokIdFromUrl(info.webpage_url || '');
        if (id) {
          return {
            videoId: `tiktok-${id}`,
            url: canonicalTikTokUrl(id),
            title: input.title || info.title || 'Video TikTok',
            channel: input.artist || info.uploader || '',
            duration: Number(input.duration) || Number(info.duration) || 0,
            score: 1,
            platform: 'tiktok',
          };
        }
      } catch (error) {
        console.log(
          `[resolve/tiktok] không mở được link rút gọn: ${String(errorMessage(error)).slice(0, 120)}`,
        );
      }
      return {
        videoId: '',
        url: input.mediaUri,
        title: input.title || 'Video TikTok',
        channel: input.artist || '',
        duration: Number(input.duration) || 0,
        score: 0.95,
        platform: 'tiktok',
      };
    }

    // 2) Media ID dạng số (hoặc có tiền tố tiktok-) do app công khai.
    const mediaId = looseTikTokId(input.mediaId || '');
    if (mediaId) {
      return {
        videoId: `tiktok-${mediaId}`,
        url: canonicalTikTokUrl(mediaId),
        title: input.title || 'Video TikTok',
        channel: input.artist || '',
        duration: Number(input.duration) || 0,
        score: 1,
        platform: 'tiktok',
      };
    }

    // 3) Dò trang tác giả: khớp thời lượng + tiêu đề/mô tả với video mới đăng.
    const username = usernameFromArtist(input.artist || '');
    if (!username && (input.artist || '').trim()) {
      console.log(`[resolve/tiktok] artist "${(input.artist || '').slice(0, 40)}" không phải @username nên không dò được trang tác giả`);
    }
    if (username && input.title.trim()) {
      const entries = await fetchUserEntries(username);
      const wantedTitle = cleanTitle(input.title) || input.title;
      let best: { entry: TikTokEntry; score: number; dScore: number; tSim: number } | null = null;
      for (const entry of entries) {
        const id = (entry.id || '').trim();
        if (!DIGITS_RE.test(id)) continue;
        const tSim = entry.title ? titleSimilarity(wantedTitle, entry.title) : 0;
        const dScore = durationScore(entry.duration, input.duration);
        const score = dScore * 0.5 + tSim * 0.5;
        if (!best || score > best.score) best = { entry, score, dScore, tSim };
      }
      if (best && best.score >= 0.6 && (best.dScore >= 0.6 || best.tSim >= 0.85)) {
        const id = (best.entry.id || '').trim();
        console.log(
          `[resolve/tiktok] khớp qua trang @${username}: ${id} (điểm ${best.score.toFixed(2)}, thời lượng ${best.dScore}, tiêu đề ${best.tSim.toFixed(2)})`,
        );
        return {
          videoId: `tiktok-${id}`,
          url: canonicalTikTokUrl(id),
          title: best.entry.title || input.title,
          channel: username,
          duration: Number(best.entry.duration) || Number(input.duration) || 0,
          score: Math.round(best.score * 1000) / 1000,
          platform: 'tiktok',
        };
      }
      console.log(
        `[resolve/tiktok] trang @${username} không khớp chắc chắn (tốt nhất ${best ? best.score.toFixed(2) : 'không có'}/${entries.length} video)`,
      );
    }

    throw new AppError(GUIDANCE, 422);
  },
};
