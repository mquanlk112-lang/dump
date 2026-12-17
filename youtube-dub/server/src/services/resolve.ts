/**
 * Lớp tương thích cũ: logic nhận diện đã được tách vào providers/ theo từng nền tảng
 * (youtube.ts / tiktok.ts / facebook.ts / generic.ts). File này chỉ chuyển tiếp để
 * các nơi import cũ (routes/jobs.ts...) không phải sửa.
 */
export type { ResolveInput, ResolvedVideo } from '../providers/types';
export { clearResolveCache, resolveByMetadata } from '../providers/index';

import type { ResolveInput, ResolvedVideo } from '../providers/types';
import { resolveByMetadata } from '../providers/index';

export async function resolveVideo(input: ResolveInput): Promise<ResolvedVideo> {
  return resolveByMetadata(input);
}
