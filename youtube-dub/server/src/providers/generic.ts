import { AppError } from '../utils/errors';
import { ffprobeDuration, hasAudioStream } from '../services/audio';
import type { PlatformProvider, ResolveInput, ResolvedVideo } from './types';
import type { YtdlpInfo } from '../services/ytdlp';

/**
 * Provider "trang khác": mọi link http(s) mà yt-dlp hỗ trợ ngoài YouTube/TikTok/Facebook
 * (Dailymotion, Vimeo, trang nhúng...). Tạo job bằng link trực tiếp chạy qua yt-dlp;
 * nhận diện tự động trong app chỉ khi MediaSession công khai URI http.
 */

export const genericProvider: PlatformProvider = {
  id: 'generic',
  label: 'Video trực tuyến khác',
  capabilities: {
    resolveByTitle: false,
    resolveByMediaId: true,
    directUrl: true,
    subtitles: true,
    upload: false,
  },

  matchesUrl(): boolean {
    // Phương án cuối cùng: chỉ dùng khi không provider chuyên biệt nào khớp.
    return true;
  },

  normalizeUrl(url: string): string | null {
    return url || null;
  },

  internalId(info: YtdlpInfo, url: string): string {
    // Quy ước cũ ở services/ytdlp.ts (legacyInternalId) được gọi qua getInfo ở đó;
    // ở đây chỉ dự phòng nếu nơi khác cần ID nhanh.
    const raw = (info.id || '').trim();
    if (/^[A-Za-z0-9_-]{11}$/.test(raw) && /youtube|youtu\.be/.test(url)) return raw;
    return raw;
  },

  async getInfo(url: string): Promise<YtdlpInfo> {
    const { getInfo } = await import('../services/ytdlp');
    return getInfo(url);
  },

  async resolve(input: ResolveInput): Promise<ResolvedVideo> {
    const uri = (input.mediaUri || '').trim();
    if (/^https?:\/\//i.test(uri)) {
      return {
        videoId: '',
        url: uri,
        title: input.title || 'Video',
        channel: input.artist || '',
        duration: Number(input.duration) || 0,
        score: 0.95,
        platform: 'generic',
      };
    }
    throw new AppError(
      'Trang video này chưa tự nhận diện được trong app. Hãy mở app Lồng tiếng video và dán link video, hoặc tải file lên.',
      422,
    );
  },
};

/**
 * Provider file tải lên (MP3/audio/video trong máy): không qua yt-dlp, không qua link.
 * Nhận dạng lời nói trực tiếp từ file bằng Whisper. Đây là đường chạy độc lập hẳn
 * với ba provider link ở trên.
 */
export interface UploadProbe {
  duration: number;
  hasAudio: boolean;
}

export async function probeUploadFile(mediaPath: string): Promise<UploadProbe> {
  const hasAudio = await hasAudioStream(mediaPath).catch(() => false);
  if (!hasAudio) return { duration: 0, hasAudio: false };
  const duration = await ffprobeDuration(mediaPath).catch(() => 0);
  return { duration, hasAudio: true };
}

export const uploadProvider: PlatformProvider = {
  id: 'upload',
  label: 'File tải lên (MP3/audio/video)',
  capabilities: {
    resolveByTitle: false,
    resolveByMediaId: false,
    directUrl: false,
    subtitles: false,
    upload: true,
  },

  matchesUrl(): boolean {
    return false;
  },

  normalizeUrl(): string | null {
    return null;
  },

  internalId(): string {
    return '';
  },

  async getInfo(): Promise<YtdlpInfo> {
    throw new AppError('File tải lên không lấy thông tin qua link. Hãy dùng endpoint tải file /api/jobs/upload.', 400);
  },

  async resolve(): Promise<ResolvedVideo> {
    throw new AppError(
      'File tải lên không nhận diện qua metadata. Hãy tải file audio/video lên trực tiếp.',
      400,
    );
  },
};
