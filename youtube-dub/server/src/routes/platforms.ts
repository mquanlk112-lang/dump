import { Router, type NextFunction, type Request, type Response } from 'express';
import { AppError } from '../utils/errors';
import {
  PROVIDERS,
  normalizeUrlFor,
  providerFor,
  resolveByMetadata,
} from '../providers/index';
import type { PlatformId } from '../providers/types';

/**
 * API riêng cho từng nền tảng để test độc lập trước khi gộp vào /api/jobs:
 * - GET  /api/platforms                 -> danh sách provider + khả năng của từng cái
 * - POST /api/platforms/:id/info        -> provider tự chuẩn hoá link rồi lấy thông tin (không tạo job)
 * - POST /api/platforms/:id/resolve     -> nhận diện video đang phát bằng đúng provider đó
 */
const router = Router();

type Handler = (req: Request, res: Response, next: NextFunction) => Promise<unknown>;

function wrap(handler: Handler) {
  return (req: Request, res: Response, next: NextFunction) => {
    Promise.resolve(handler(req, res, next)).catch(next);
  };
}

function requireProvider(id: string) {
  const provider = providerFor(id);
  if (!provider) {
    throw new AppError(`Nền tảng không tồn tại: ${id}. Các nền tảng có sẵn: ${PROVIDERS.map((p) => p.id).join(', ')}.`, 404);
  }
  return provider;
}

router.get(
  '/',
  wrap(async (_req, res) => {
    res.json({
      platforms: PROVIDERS.map((provider) => ({
        id: provider.id,
        label: provider.label,
        capabilities: provider.capabilities,
      })),
    });
  }),
);

router.post(
  '/:id/info',
  wrap(async (req, res) => {
    const provider = requireProvider(req.params.id);
    if (provider.id === 'upload') {
      throw new AppError('Provider file tải lên không dùng link. Hãy gọi POST /api/jobs/upload kèm file.', 400);
    }
    const rawUrl = typeof req.body?.url === 'string' ? req.body.url : '';
    const normalized = normalizeUrlFor(rawUrl);
    if (!normalized || normalized.platform !== provider.id) {
      throw new AppError(
        `Link này không thuộc ${provider.label}. Provider ${provider.id} chỉ nhận link ${provider.label}.`,
        400,
      );
    }
    const info = await provider.getInfo(normalized.url);
    res.json({
      platform: provider.id,
      id: info.id,
      title: info.title || 'Video',
      channel: info.channel || info.uploader || '',
      duration: info.duration || 0,
      url: normalized.url,
      webpageUrl: info.webpage_url || normalized.url,
      extractor: info.extractor || '',
    });
  }),
);

router.post(
  '/:id/resolve',
  wrap(async (req, res) => {
    const provider = requireProvider(req.params.id);
    const title = typeof req.body?.title === 'string' ? req.body.title : '';
    const artist = typeof req.body?.artist === 'string' ? req.body.artist : '';
    const duration = req.body?.duration === undefined ? undefined : Number(req.body.duration);
    const mediaId = typeof req.body?.mediaId === 'string' ? req.body.mediaId : '';
    const mediaUri = typeof req.body?.mediaUri === 'string' ? req.body.mediaUri : '';
    const resolved = await resolveByMetadata({
      title,
      artist,
      duration,
      source: provider.id as PlatformId,
      mediaId,
      mediaUri,
    });
    res.json(resolved);
  }),
);

export default router;
