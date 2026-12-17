import type { YtdlpInfo } from '../services/ytdlp';

/**
 * Mỗi nền tảng (YouTube, TikTok, Facebook, file tải lên, trang khác) là một
 * provider riêng có API chuẩn: chuẩn hoá link, lấy thông tin, nhận diện video
 * đang phát từ metadata. Bộ định tuyến ở providers/index.ts chọn provider
 * theo link/metadata rồi gọi xuống pipeline lồng tiếng dùng chung.
 */
export type PlatformId = 'youtube' | 'tiktok' | 'facebook' | 'upload' | 'generic';

export interface ResolveInput {
  title: string;
  artist?: string;
  duration?: number;
  /** Nền tảng app đang phát: youtube | tiktok | facebook | generic */
  source?: string;
  /** ID video do MediaSession công khai (nếu app có trả). */
  mediaId?: string;
  /** URI video do MediaSession công khai (nếu app có trả). */
  mediaUri?: string;
}

export interface ResolvedVideo {
  videoId: string;
  url: string;
  title: string;
  channel: string;
  duration: number;
  score: number;
  platform: PlatformId;
  cached?: boolean;
}

export interface PlatformCapabilities {
  /** Tự tìm video theo tên + kênh (chỉ YouTube làm được miễn phí). */
  resolveByTitle: boolean;
  /** Nhận diện từ ID/URI mà MediaSession công khai. */
  resolveByMediaId: boolean;
  /** Nhận link trực tiếp rồi tải audio/phụ đề bằng yt-dlp. */
  directUrl: boolean;
  /** Video có phụ đề dùng được (YouTube/generic). TikTok/Facebook thì nhận dạng từ audio. */
  subtitles: boolean;
  /** Nhận file tải lên trực tiếp không qua link. */
  upload: boolean;
}

export interface PlatformProvider {
  id: PlatformId;
  label: string;
  capabilities: PlatformCapabilities;
  /** Link này có thuộc nền tảng này không. */
  matchesUrl(url: string): boolean;
  /** Chuẩn hoá link về dạng provider xử lý ổn định nhất; null nếu không phải link của nền tảng. */
  normalizeUrl(url: string): string | null;
  /** ID nội bộ lưu cache, VD: YouTube giữ ID 11 ký tự, TikTok là "tiktok-<số>". */
  internalId(info: YtdlpInfo, url?: string): string;
  /** Lấy thông tin video từ link (đã chuẩn hoá). */
  getInfo(url: string): Promise<YtdlpInfo>;
  /** Nhận diện video đang phát từ metadata của app. */
  resolve(input: ResolveInput): Promise<ResolvedVideo>;
}
