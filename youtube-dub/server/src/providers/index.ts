import { AppError } from '../utils/errors';
import type { YtdlpInfo } from '../services/ytdlp';
import { normalizeText } from './score';
import { youtubeProvider } from './youtube';
import { tiktokProvider } from './tiktok';
import { facebookProvider } from './facebook';
import { genericProvider, uploadProvider } from './generic';
import type { PlatformId, PlatformProvider, ResolveInput, ResolvedVideo } from './types';

/**
 * Bộ định tuyến provider: chọn đúng API theo nền tảng rồi mới gọi xuống pipeline chung.
 * Thứ tự khớp: YouTube → TikTok → Facebook → còn lại là generic. Upload không theo link.
 */
export const PROVIDERS: PlatformProvider[] = [
  youtubeProvider,
  tiktokProvider,
  facebookProvider,
  uploadProvider,
  genericProvider,
];

const byId = new Map<PlatformId, PlatformProvider>(PROVIDERS.map((p) => [p.id, p]));

export function providerFor(id: string): PlatformProvider | null {
  return byId.get(id as PlatformId) || null;
}

export function detectPlatform(url: string): PlatformProvider {
  for (const provider of [youtubeProvider, tiktokProvider, facebookProvider]) {
    if (provider.matchesUrl(url)) return provider;
  }
  return genericProvider;
}

export interface NormalizedUrl {
  platform: PlatformId;
  url: string;
}

/** Chuẩn hoá link theo provider của nó; null nếu link không hợp lệ với mọi provider. */
export function normalizeUrlFor(rawUrl: string): NormalizedUrl | null {
  const trimmed = (rawUrl || '').trim();
  if (!trimmed) return null;
  const candidate = /^[a-z][a-z0-9+.-]*:\/\//i.test(trimmed) ? trimmed : `https://${trimmed}`;
  let parsed: URL;
  try {
    parsed = new URL(candidate);
  } catch {
    return null;
  }
  if (parsed.protocol !== 'http:' && parsed.protocol !== 'https:') return null;
  if (!parsed.hostname) return null;

  const provider = detectPlatform(candidate);
  const normalized = provider.normalizeUrl(candidate);
  if (!normalized) return null;
  return { platform: provider.id, url: normalized };
}

/** Lấy thông tin video bằng đúng provider của link (đã chuẩn hoá). */
export async function getInfoForUrl(rawUrl: string): Promise<{ provider: PlatformProvider; info: YtdlpInfo; url: string }> {
  const normalized = normalizeUrlFor(rawUrl);
  if (!normalized) {
    throw new AppError('Link video không hợp lệ. Hãy dán link YouTube, TikTok hoặc trang video được hỗ trợ khác.', 400);
  }
  const provider = providerFor(normalized.platform) as PlatformProvider;
  const info = await provider.getInfo(normalized.url);
  return { provider, info, url: normalized.url };
}

/* ------------------------------- Cache resolve ------------------------------- */

const CACHE_TTL_MS = 24 * 60 * 60 * 1000;
const CACHE_MAX = 400;

interface CacheEntry {
  value: ResolvedVideo;
  at: number;
}

const cache = new Map<string, CacheEntry>();
const inflight = new Map<string, Promise<ResolvedVideo>>();

export function clearResolveCache(): void {
  cache.clear();
  inflight.clear();
}

function platformOf(input: ResolveInput): PlatformId {
  const source = (input.source || '').trim().toLowerCase();
  if (source === 'youtube' || source === 'tiktok' || source === 'facebook' || source === 'generic') {
    return source;
  }
  // Không khai source: đoán theo URI mà app công khai, mặc định YouTube.
  const uri = input.mediaUri || '';
  if (uri) {
    if (tiktokProvider.matchesUrl(uri)) return 'tiktok';
    if (facebookProvider.matchesUrl(uri)) return 'facebook';
    if (youtubeProvider.matchesUrl(uri)) return 'youtube';
  }
  return 'youtube';
}

function cacheKey(platform: PlatformId, input: ResolveInput): string {
  const duration = Number.isFinite(input.duration) ? Math.round(Number(input.duration) || 0) : 0;
  const media = (input.mediaId || '').trim() || (input.mediaUri || '').trim();
  return `${platform}|${normalizeText(input.title || '')}|${normalizeText(input.artist || '')}|${duration}|${media}`;
}

/**
 * Nhận diện video đang phát: chuyển cho provider của nền tảng app đang phát.
 * YouTube tìm theo tên; TikTok/Facebook dùng media ID/URI hoặc trang tác giả.
 */
export async function resolveByMetadata(input: ResolveInput): Promise<ResolvedVideo> {
  const title = (input.title || '').trim();
  const artist = (input.artist || '').trim().slice(0, 200);
  const rawDuration = Number(input.duration);
  const duration = Number.isFinite(rawDuration) && rawDuration > 0 ? rawDuration : undefined;
  const mediaId = (input.mediaId || '').trim().slice(0, 300);
  const mediaUri = (input.mediaUri || '').trim().slice(0, 1000);

  if (!title && !mediaId && !mediaUri) {
    throw new AppError('Thiếu tên video để nhận diện.', 400);
  }
  if (title.length > 300) throw new AppError('Tên video quá dài.', 400);

  const platform = platformOf({ ...input, title, artist, duration, mediaId, mediaUri });
  const key = cacheKey(platform, { title, artist, duration, mediaId, mediaUri });
  const now = Date.now();
  const hit = cache.get(key);
  if (hit && now - hit.at < CACHE_TTL_MS) {
    return { ...hit.value, cached: true };
  }
  if (hit) cache.delete(key);

  const pending = inflight.get(key);
  if (pending) return pending;

  const provider = providerFor(platform) as PlatformProvider;
  const task = provider
    .resolve({ title, artist, duration, source: platform, mediaId, mediaUri })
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

export type { PlatformId, PlatformProvider, ResolveInput, ResolvedVideo } from './types';
export { youtubeProvider, tiktokProvider, facebookProvider, uploadProvider, genericProvider };
