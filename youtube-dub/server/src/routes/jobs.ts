import crypto from 'node:crypto';
import fs from 'node:fs';
import fsp from 'node:fs/promises';
import path from 'node:path';
import { Router, type NextFunction, type Request, type Response } from 'express';
import multer from 'multer';
import { config, isVoiceName, normalizeRate, type VoiceName } from '../config';
import type { UploadInfo } from '../types';
import { AppError } from '../utils/errors';
import { ensureDir, exists, moveFile } from '../utils/fs';
import {
  allChunksDone,
  getOrCreateVoiceJob,
  jobIdFor,
  loadAnalysis,
  loadBundle,
  loadSource,
  publicJob,
  updateAnalysis,
  type JobBundle,
} from '../core/store';
import { isAnalysisActive, resumeAnalysisIfNeeded, startAnalysisForInfo, startUploadAnalysis } from '../core/analysis';
import { ensureProcessing } from '../core/processor';
import { chunkFile, fullAudioFile, videoDir } from '../paths';
import { buildSrt, detectOriginalLanguage, pickSubtitleTrack } from '../services/subtitles';
import { getInfoForUrl, normalizeUrlFor } from '../providers/index';
import { probeUploadFile } from '../providers/generic';
import { resolveVideo } from '../services/resolve';
import { concatMp3, contentDisposition } from '../services/audio';

fs.mkdirSync(config.tmpDir, { recursive: true });

const VIDEO_EXTS = new Set([
  '.mp4', '.m4v', '.mkv', '.webm', '.mov', '.avi', '.ts', '.3gp', '.flv', '.wmv', '.mpg', '.mpeg',
]);
const AUDIO_EXTS = new Set([
  '.mp3', '.wav', '.m4a', '.aac', '.ogg', '.opus', '.flac', '.wma', '.aiff', '.amr',
]);
const ALLOWED_EXTS = new Set([...VIDEO_EXTS, ...AUDIO_EXTS]);

const MIME_BY_EXT: Record<string, string> = {
  '.mp4': 'video/mp4',
  '.m4v': 'video/mp4',
  '.mkv': 'video/x-matroska',
  '.webm': 'video/webm',
  '.mov': 'video/quicktime',
  '.avi': 'video/x-msvideo',
  '.ts': 'video/mp2t',
  '.3gp': 'video/3gpp',
  '.mp3': 'audio/mpeg',
  '.wav': 'audio/wav',
  '.m4a': 'audio/mp4',
  '.aac': 'audio/aac',
  '.ogg': 'audio/ogg',
  '.opus': 'audio/ogg',
  '.flac': 'audio/flac',
  '.wma': 'audio/x-ms-wma',
};

const EXT_BY_MIME: Record<string, string> = {
  'audio/mpeg': '.mp3',
  'audio/mp3': '.mp3',
  'audio/wav': '.wav',
  'audio/x-wav': '.wav',
  'audio/mp4': '.m4a',
  'audio/x-m4a': '.m4a',
  'audio/aac': '.aac',
  'audio/ogg': '.ogg',
  'audio/opus': '.opus',
  'audio/flac': '.flac',
  'audio/webm': '.webm',
  'video/mp4': '.mp4',
  'video/webm': '.webm',
  'video/quicktime': '.mov',
  'video/x-matroska': '.mkv',
  'video/x-msvideo': '.avi',
  'video/mp2t': '.ts',
};

const upload = multer({
  dest: config.tmpDir,
  limits: {
    fileSize: config.maxUploadMb * 1024 * 1024,
    files: 1,
  },
  fileFilter: (_req, file, callback) => {
    const ext = path.extname(file.originalname || '').toLowerCase();
    const mime = (file.mimetype || '').toLowerCase();
    const mimeOk =
      mime.startsWith('audio/') ||
      mime.startsWith('video/') ||
      mime === 'application/octet-stream' ||
      mime === '';
    if (mimeOk || ALLOWED_EXTS.has(ext)) {
      callback(null, true);
    } else {
      callback(new AppError('Chỉ chấp nhận file audio hoặc video.', 400));
    }
  },
});

const router = Router();

type Handler = (req: Request, res: Response, next: NextFunction) => Promise<unknown>;

function wrap(handler: Handler) {
  return (req: Request, res: Response, next: NextFunction) => {
    Promise.resolve(handler(req, res, next)).catch(next);
  };
}

function hashFile(file: string): Promise<string> {
  return new Promise((resolve, reject) => {
    const hash = crypto.createHash('sha256');
    const stream = fs.createReadStream(file);
    stream.on('data', (chunk) => hash.update(chunk));
    stream.on('end', () => resolve(hash.digest('hex')));
    stream.on('error', reject);
  });
}

function readVoiceAndRate(body: Record<string, unknown>): { voice: VoiceName; rate: number } {
  const voice = isVoiceName(body.voice) ? body.voice : 'female';
  const rate = normalizeRate(body.rate ?? 1);
  return { voice, rate };
}

function parseIndex(value: unknown): number {
  const index = Number(value);
  if (!Number.isInteger(index) || index < 0 || index > 100_000) {
    throw new AppError('Chỉ số khối không hợp lệ.', 400);
  }
  return index;
}

function jobTitle(bundle: JobBundle): string {
  return bundle.source?.title || bundle.analysis?.title || 'Video';
}

async function requireBundle(jobId: string): Promise<JobBundle> {
  const bundle = await loadBundle(jobId);
  if (!bundle) throw new AppError('Không tìm thấy tác vụ. Có thể cache đã bị xoá; hãy dịch lại.', 404);
  return bundle;
}

router.post(
  '/',
  wrap(async (req, res) => {
    const rawUrl = typeof req.body?.url === 'string' ? req.body.url : '';
    // Chọn provider theo link rồi chuẩn hoá bằng chính API của nền tảng đó
    // (VD TikTok: www.tiktok.com/video/<id> -> m.tiktok.com/v/<id>.html).
    const normalized = normalizeUrlFor(rawUrl);
    if (!normalized) {
      throw new AppError(
        'Link video không hợp lệ. Hãy dán link YouTube, TikTok hoặc trang video được hỗ trợ khác.',
        400,
      );
    }
    const url = normalized.url;
    const { voice, rate } = readVoiceAndRate(req.body || {});

    const { info } = await getInfoForUrl(url);
    const videoId = info.id;
    const original = detectOriginalLanguage(info);
    const track = pickSubtitleTrack(info);
    if (original === 'vi' || track?.language === 'vi') {
      throw new AppError('Video này đã là tiếng Việt nên không cần lồng tiếng.', 422);
    }

    const dir = videoDir(videoId);
    await ensureDir(dir);

    let source = await loadSource(videoId);
    if (source) {
      if (source.language === 'vi') {
        throw new AppError('Video này đã là tiếng Việt nên không cần lồng tiếng.', 422);
      }
      const analysis = await loadAnalysis(videoId);
      if (!analysis || analysis.status !== 'done') {
        await updateAnalysis(videoId, {
          status: 'done',
          message: undefined,
          error: undefined,
          title: source.title,
          description: source.description,
          duration: source.duration,
          url: source.url,
          upload: source.upload,
        });
      }
    } else {
      const analysis = await loadAnalysis(videoId);
      if (!analysis || analysis.status !== 'analyzing') {
        await updateAnalysis(videoId, {
          status: 'analyzing',
          message: 'Đang chuẩn bị phân tích video…',
          error: undefined,
          title: info.title || 'Video',
          description: info.description || '',
          duration: info.duration,
          url,
        });
      }
      if (!isAnalysisActive(videoId)) {
        void startAnalysisForInfo(info, url);
      }
    }

    const duration = source?.duration || Number(info.duration) || 0;
    await getOrCreateVoiceJob(videoId, voice, rate, duration, source?.segments || []);
    const jobId = jobIdFor(videoId, voice, rate);
    await ensureProcessing(jobId);

    const bundle = await loadBundle(jobId);
    if (!bundle) throw new AppError('Không tạo được tác vụ lồng tiếng.', 500);
    res.json({ job: publicJob(bundle) });
  }),
);

// Nhận diện video đang phát từ metadata (tiêu đề + kênh/tác giả + thời lượng) cho bong bóng Android.
router.post(
  '/resolve',
  wrap(async (req, res) => {
    const title = typeof req.body?.title === 'string' ? req.body.title : '';
    const artist = typeof req.body?.artist === 'string' ? req.body.artist : '';
    const duration = req.body?.duration === undefined ? undefined : Number(req.body.duration);
    const rawSource = req.body?.source;
    const source =
      rawSource === 'tiktok' || rawSource === 'facebook' || rawSource === 'generic'
        ? rawSource
        : 'youtube';
    const mediaId = typeof req.body?.mediaId === 'string' ? req.body.mediaId : '';
    const mediaUri = typeof req.body?.mediaUri === 'string' ? req.body.mediaUri : '';
    const resolved = await resolveVideo({ title, artist, duration, source, mediaId, mediaUri });
    res.json(resolved);
  }),
);

router.post(
  '/upload',
  upload.single('file'),
  wrap(async (req, res) => {
    const file = req.file;
    if (!file) throw new AppError('Chưa chọn file audio hoặc video để tải lên.', 400);

    try {
      const { voice, rate } = readVoiceAndRate(req.body || {});
      const hash = await hashFile(file.path);
      const videoId = `upload-${hash.slice(0, 20)}`;
      const dir = videoDir(videoId);
      await ensureDir(dir);

      const originalName = file.originalname || 'media';
      const rawExt = path.extname(originalName).toLowerCase();
      const ext = ALLOWED_EXTS.has(rawExt)
        ? rawExt
        : EXT_BY_MIME[(file.mimetype || '').toLowerCase()] || '.bin';
      const mime =
        file.mimetype && file.mimetype !== 'application/octet-stream'
          ? file.mimetype
          : MIME_BY_EXT[ext] || 'application/octet-stream';
      const kind: UploadInfo['kind'] =
        mime.startsWith('video/') || VIDEO_EXTS.has(ext) ? 'video' : 'audio';
      const uploadInfo: UploadInfo = {
        file: `media${ext}`,
        kind,
        mime,
        originalName: originalName.slice(0, 300),
      };
      const mediaPath = path.join(dir, uploadInfo.file);

      const hadMedia = await exists(mediaPath);
      if (!hadMedia) await moveFile(file.path, mediaPath);

      // Provider upload: kiểm tra file trực tiếp bằng ffprobe, không qua yt-dlp/link.
      const probe = await probeUploadFile(mediaPath);
      if (!probe.hasAudio) {
        if (!hadMedia) await fsp.rm(mediaPath, { force: true });
        throw new AppError(
          'File tải lên không có âm thanh hoặc không phải audio/video hợp lệ. Hãy chọn file khác.',
          422,
        );
      }

      const duration = probe.duration;
      const title =
        (typeof req.body?.title === 'string' && req.body.title.trim().slice(0, 200)) ||
        originalName.replace(/\.[^.]+$/, '').slice(0, 200) ||
        'File đã tải lên';

      let source = await loadSource(videoId);
      if (source) {
        if (source.language === 'vi') {
          throw new AppError('Video này đã là tiếng Việt nên không cần lồng tiếng.', 422);
        }
        const analysis = await loadAnalysis(videoId);
        if (!analysis || analysis.status !== 'done') {
          await updateAnalysis(videoId, {
            status: 'done',
            message: undefined,
            error: undefined,
            title: source.title,
            duration: source.duration,
            upload: source.upload,
          });
        }
      } else {
        const analysis = await loadAnalysis(videoId);
        if (!analysis || analysis.status !== 'analyzing') {
          await updateAnalysis(videoId, {
            status: 'analyzing',
            message: 'Đang chuẩn bị nhận dạng audio…',
            error: undefined,
            title,
            duration,
            upload: uploadInfo,
          });
        }
        if (!isAnalysisActive(videoId)) {
          void startUploadAnalysis(videoId, mediaPath, title, duration, uploadInfo);
        }
      }

      await getOrCreateVoiceJob(videoId, voice, rate, source?.duration || duration, source?.segments || []);
      const jobId = jobIdFor(videoId, voice, rate);
      await ensureProcessing(jobId);

      const bundle = await loadBundle(jobId);
      if (!bundle) throw new AppError('Không tạo được tác vụ lồng tiếng.', 500);
      res.json({ job: publicJob(bundle) });
    } finally {
      await fsp.rm(file.path, { force: true }).catch(() => undefined);
    }
  }),
);

router.post(
  '/:id/voice',
  wrap(async (req, res) => {
    const bundle = await requireBundle(req.params.id);
    if (!bundle.source) {
      throw new AppError('Video đang phân tích, hãy đợi xong rồi đổi giọng nhé.', 409);
    }
    const { voice, rate } = readVoiceAndRate(req.body || {});
    await getOrCreateVoiceJob(
      bundle.videoId,
      voice,
      rate,
      bundle.source.duration,
      bundle.source.segments,
    );
    const nextJobId = jobIdFor(bundle.videoId, voice, rate);
    await ensureProcessing(nextJobId);
    const fresh = await requireBundle(nextJobId);
    if (!fresh) throw new AppError('Không tạo được tác vụ lồng tiếng.', 500);
    res.json({ job: publicJob(fresh) });
  }),
);

router.get(
  '/:id',
  wrap(async (req, res) => {
    let bundle = await requireBundle(req.params.id);
    if (bundle.source) {
      await ensureProcessing(bundle.jobId);
      bundle = await requireBundle(bundle.jobId);
    } else if (bundle.analysis?.status === 'analyzing') {
      void resumeAnalysisIfNeeded(bundle.videoId);
    }
    res.json({ job: publicJob(bundle) });
  }),
);

router.post(
  '/:id/priority',
  wrap(async (req, res) => {
    const bundle = await requireBundle(req.params.id);
    const index = parseIndex(req.body?.index);
    if (!bundle.source) {
      if (bundle.analysis?.status === 'analyzing') {
        void resumeAnalysisIfNeeded(bundle.videoId);
        res.status(202).json({ ok: true, queued: true });
        return;
      }
      throw new AppError('Chưa có nguồn video để xử lý khối.', 409);
    }
    const processor = await ensureProcessing(bundle.jobId, false);
    if (!processor) throw new AppError('Không khởi tạo được bộ xử lý.', 500);
    const ok = await processor.setPriority(index);
    res.status(ok ? 202 : 409).json({ ok });
  }),
);

router.post(
  '/:id/retry',
  wrap(async (req, res) => {
    const bundle = await requireBundle(req.params.id);
    const index = parseIndex(req.body?.index);
    if (!bundle.source) throw new AppError('Nguồn video chưa sẵn sàng.', 409);
    const processor = await ensureProcessing(bundle.jobId, false);
    if (!processor) throw new AppError('Không khởi tạo được bộ xử lý.', 500);
    const ok = await processor.retry(index);
    if (!ok) throw new AppError('Khối này không ở trạng thái lỗi hoặc chờ xử lý.', 409);
    const fresh = await requireBundle(bundle.jobId);
    res.json({ ok: true, job: publicJob(fresh) });
  }),
);

router.get(
  '/:id/chunks/:index/audio',
  wrap(async (req, res) => {
    const index = parseIndex(req.params.index);
    const bundle = await requireBundle(req.params.id);
    if (!bundle.voiceJob) throw new AppError('Chưa có dữ liệu giọng đọc.', 404);
    const chunk = bundle.voiceJob.chunks[index];
    if (!chunk) throw new AppError('Khối không tồn tại.', 404);
    if (chunk.status !== 'done') {
      throw new AppError('Khối này chưa xử lý xong.', 409);
    }
    const file = chunkFile(bundle.videoId, bundle.voiceKey, index);
    if (!(await exists(file))) {
      throw new AppError('File audio của khối không còn trong cache.', 404);
    }
    res.setHeader('Cache-Control', 'public, max-age=3600');
    res.type('audio/mpeg');
    res.sendFile(file, (error) => {
      if (error && !res.headersSent) res.status(404).end();
    });
  }),
);

const fullBuilds = new Map<string, Promise<void>>();

async function buildFullAudio(bundle: JobBundle): Promise<void> {
  const existing = fullBuilds.get(bundle.jobId);
  if (existing) return existing;
  const job = bundle.voiceJob;
  if (!job || !bundle.source || !allChunksDone(job)) {
    throw new AppError('Chưa xử lý xong tất cả các khối.', 409);
  }
  const task = (async () => {
    const files: string[] = [];
    for (const chunk of job.chunks) {
      const file = chunkFile(bundle.videoId, bundle.voiceKey, chunk.index);
      if (!(await exists(file))) {
        throw new AppError(`Thiếu file audio của khối ${chunk.index + 1}. Hãy thử lại khối đó.`, 409);
      }
      files.push(file);
    }
    await concatMp3(files, fullAudioFile(bundle.videoId, bundle.voiceKey));
  })();
  fullBuilds.set(bundle.jobId, task);
  try {
    await task;
  } finally {
    fullBuilds.delete(bundle.jobId);
  }
}

router.get(
  '/:id/audio',
  wrap(async (req, res) => {
    const bundle = await requireBundle(req.params.id);
    if (!bundle.source || !bundle.voiceJob || !allChunksDone(bundle.voiceJob)) {
      throw new AppError('Chưa xử lý xong tất cả các khối để tải MP3.', 409);
    }
    const file = fullAudioFile(bundle.videoId, bundle.voiceKey);
    if (!(await exists(file))) {
      await buildFullAudio(bundle);
    }
    const filename = `${jobTitle(bundle)} - lồng tiếng.mp3`;
    res.setHeader('Content-Disposition', contentDisposition(filename));
    res.setHeader('Cache-Control', 'public, max-age=3600');
    res.type('audio/mpeg');
    res.sendFile(file, (error) => {
      if (error && !res.headersSent) res.status(404).end();
    });
  }),
);

router.get(
  '/:id/subtitles.srt',
  wrap(async (req, res) => {
    const bundle = await requireBundle(req.params.id);
    if (!bundle.source || !allChunksDone(bundle.voiceJob)) {
      throw new AppError('Chưa xử lý xong tất cả các khối để tải phụ đề.', 409);
    }
    const srt = buildSrt(bundle.source.segments);
    res.setHeader('Content-Type', 'application/x-subrip; charset=utf-8');
    res.setHeader(
      'Content-Disposition',
      contentDisposition(`${jobTitle(bundle)} - phụ đề.srt`),
    );
    res.send(srt);
  }),
);

router.get(
  '/:id/source-media',
  wrap(async (req, res) => {
    const bundle = await requireBundle(req.params.id);
    const uploadInfo = bundle.source?.upload;
    if (!uploadInfo) throw new AppError('Video này không phải file tải lên.', 404);
    const file = path.join(videoDir(bundle.videoId), uploadInfo.file);
    if (!(await exists(file))) throw new AppError('Không tìm thấy file media gốc trong cache.', 404);
    res.setHeader('Content-Type', uploadInfo.mime || 'application/octet-stream');
    res.setHeader('Accept-Ranges', 'bytes');
    res.sendFile(file, (error) => {
      if (error && !res.headersSent) res.status(404).end();
    });
  }),
);

export default router;
