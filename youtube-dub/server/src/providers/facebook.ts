import { AppError } from '../utils/errors';
import { fetchInfoRaw, sanitizeIdPart, type YtdlpInfo } from '../services/ytdlp';
import type { PlatformProvider, ResolveInput, ResolvedVideo } from './types';

/**
 * Provider Facebook: API riêng cho link facebook.com/fb.watch.
 * Facebook không có tìm kiếm công khai miễn phí nên nhận diện trong app chỉ
 * chạy khi MediaSession công khai ID/URI; còn lại dùng Chia sẻ/dán link.
 */

function isFacebookHost(url: string): boolean {
  try {
    const host = new URL(url).hostname.toLowerCase();
    return (
      host === 'facebook.com' ||
      host.endsWith('.facebook.com') ||
      host === 'fb.watch' ||
      host.endsWith('.fb.watch')
    );
  } catch {
    return false;
  }
}

function facebookIdFromUrl(raw: string): string | null {
  const text = (raw || '').trim();
  if (!text) return null;
  if (/^\d{8,}$/.test(text)) return text;
  const patterns = [
    /facebook\.com\/watch\/?\?v=(\d+)/i,
    /facebook\.com\/reel\/(\d+)/i,
    /facebook\.com\/[\w.-]+\/videos\/(\d+)/i,
    /facebook\.com\/video_redirect\/\?[^#]*?(\d+)/i,
  ];
  for (const pattern of patterns) {
    const match = text.match(pattern);
    if (match) return match[1];
  }
  return null;
}

const GUIDANCE =
  'Facebook chưa tự nhận diện được video này. Hãy bấm Chia sẻ → Lồng tiếng video trong Facebook, hoặc mở app Lồng tiếng video và dán link Facebook.';

export const facebookProvider: PlatformProvider = {
  id: 'facebook',
  label: 'Facebook',
  capabilities: {
    resolveByTitle: false,
    resolveByMediaId: true,
    directUrl: true,
    subtitles: false,
    upload: false,
  },

  matchesUrl(url: string): boolean {
    return isFacebookHost(url);
  },

  normalizeUrl(url: string): string | null {
    if (!isFacebookHost(url)) return null;
    const id = facebookIdFromUrl(url);
    // Reel giữ nguyên dạng /reel/, fb.watch giữ nguyên link ngắn để yt-dlp tự chuyển hướng.
    if (/facebook\.com\/reel\//i.test(url) && id) return `https://www.facebook.com/reel/${id}`;
    if (id && /[?&]v=\d+/.test(url)) return `https://www.facebook.com/watch/?v=${id}`;
    return url;
  },

  internalId(info: YtdlpInfo): string {
    const raw = (info.id || '').trim();
    return `facebook-${sanitizeIdPart(raw) || 'unknown'}`;
  },

  async getInfo(url: string): Promise<YtdlpInfo> {
    const normalized = this.normalizeUrl(url) || url;
    const info = await fetchInfoRaw(normalized);
    info.id = this.internalId(info);
    info.webpage_url = normalized;
    return info;
  },

  async resolve(input: ResolveInput): Promise<ResolvedVideo> {
    const uriId = facebookIdFromUrl(input.mediaUri || '');
    if (input.mediaUri && isFacebookHost(input.mediaUri)) {
      return {
        videoId: uriId ? `facebook-${uriId}` : '',
        url: this.normalizeUrl(input.mediaUri) || input.mediaUri,
        title: input.title || 'Video Facebook',
        channel: input.artist || '',
        duration: Number(input.duration) || 0,
        score: uriId ? 1 : 0.95,
        platform: 'facebook',
      };
    }
    const mediaId = (input.mediaId || '').trim();
    if (/^\d{8,}$/.test(mediaId)) {
      return {
        videoId: `facebook-${mediaId}`,
        url: `https://www.facebook.com/watch/?v=${mediaId}`,
        title: input.title || 'Video Facebook',
        channel: input.artist || '',
        duration: Number(input.duration) || 0,
        score: 1,
        platform: 'facebook',
      };
    }
    throw new AppError(GUIDANCE, 422);
  },
};
