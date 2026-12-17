import path from 'node:path';
import type { SourceData, UploadInfo } from '../types';
import { AppError, errorMessage } from '../utils/errors';
import { ensureDir, listFiles, removeDir } from '../utils/fs';
import { sttDir, videoDir } from '../paths';
import {
  loadAnalysis,
  loadSource,
  saveSource,
  updateAnalysis,
} from './store';
import {
  detectOriginalLanguage,
  mergeCues,
  parseSubtitleFile,
  pickSubtitleTrack,
} from '../services/subtitles';
import { downloadSubtitles, getInfo, type YtdlpInfo } from '../services/ytdlp';
import { detectPlatform } from '../providers/index';
import { transcribeMedia } from '../services/stt';
import { notifySourceReady } from './processor';

const inFlight = new Map<string, Promise<void>>();

export function isAnalysisActive(videoId: string): boolean {
  return inFlight.has(videoId);
}

async function setMessage(videoId: string, message: string): Promise<void> {
  await updateAnalysis(videoId, { status: 'analyzing', message, error: undefined });
}

async function fail(videoId: string, error: unknown): Promise<void> {
  const message = errorMessage(error);
  console.error(`[analysis] ${videoId}: ${message}`);
  await updateAnalysis(videoId, {
    status: 'error',
    error: message,
    message: undefined,
  });
}

async function finish(videoId: string, source: SourceData): Promise<void> {
  await saveSource(source);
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
  await removeDir(sttDir(videoId));
  await removeDir(path.join(videoDir(videoId), 'subs-tmp'));
  notifySourceReady(videoId);
  console.log(
    `[analysis] ${videoId}: xong (${source.sourceType}, ${source.language}, ${source.segments.length} đoạn)`,
  );
}

function baseSource(
  info: YtdlpInfo,
  url: string,
  language: string,
  sourceType: SourceData['sourceType'],
  segments: SourceData['segments'],
  upload?: UploadInfo,
): SourceData {
  const now = new Date().toISOString();
  return {
    videoId: info.id,
    url,
    title: info.title || 'Video',
    description: info.description || '',
    duration: Number(info.duration) || 0,
    language,
    sourceType,
    segments,
    upload,
    createdAt: now,
    updatedAt: now,
  };
}

async function runInfoAnalysis(info: YtdlpInfo, url: string): Promise<void> {
  const videoId = info.id;
  await ensureDir(videoDir(videoId));

  const cached = await loadSource(videoId);
  if (cached) {
    if (cached.language === 'vi') {
      await fail(videoId, new AppError('Video này đã là tiếng Việt nên không cần lồng tiếng.', 422));
      return;
    }
    await updateAnalysis(videoId, {
      status: 'done',
      message: undefined,
      error: undefined,
      title: cached.title,
      duration: cached.duration,
      url: cached.url,
      upload: cached.upload,
    });
    notifySourceReady(videoId);
    return;
  }

  await updateAnalysis(videoId, {
    status: 'analyzing',
    message: 'Đang kiểm tra phụ đề của video…',
    error: undefined,
    title: info.title || 'Video',
    description: info.description || '',
    duration: info.duration,
    url,
  });

  const original = detectOriginalLanguage(info);
  // Chỉ nền tảng có phụ đề dùng được mới đi đường phụ đề; TikTok/Facebook đi thẳng audio.
  const track = detectPlatform(url).capabilities.subtitles ? pickSubtitleTrack(info) : null;

  if (original === 'vi' || track?.language === 'vi') {
    throw new AppError('Video này đã là tiếng Việt nên không cần lồng tiếng.', 422);
  }

  if (track) {
    await setMessage(videoId, 'Đang tải phụ đề có sẵn…');
    try {
      const file = await downloadSubtitles(url, track.code, track.manual, path.join(videoDir(videoId), 'subs-tmp'));
      const cues = await parseSubtitleFile(file);
      const segments = mergeCues(cues, 15);
      if (segments.length) {
        const language = track.language || original;
        if (language === 'vi') {
          throw new AppError('Video này đã là tiếng Việt nên không cần lồng tiếng.', 422);
        }
        const source = baseSource(
          info,
          url,
          language,
          track.manual ? 'subtitles' : 'auto-subtitles',
          segments,
        );
        await finish(videoId, source);
        return;
      }
      console.warn('[analysis] phụ đề không có câu nào dùng được, chuyển sang audio');
    } catch (error) {
      if (error instanceof AppError && error.status === 422) throw error;
      console.warn(`[analysis] không dùng được phụ đề: ${errorMessage(error)}`);
    }
  }

  await setMessage(videoId, 'Không có phụ đề dùng được, đang tải audio…');
  const result = await transcribeMedia({
    videoId,
    url,
    onProgress: (message) => setMessage(videoId, message),
  });

  if (result.language === 'vi') {
    throw new AppError('Video này đã là tiếng Việt nên không cần lồng tiếng.', 422);
  }

  const segments = mergeCues(result.cues, 15);
  if (!segments.length) {
    throw new AppError('Không nhận dạng được lời nói trong video. Hãy thử video khác.', 422);
  }

  const source = baseSource(
    info,
    url,
    result.language || original,
    'audio',
    segments,
  );
  await finish(videoId, source);
}

async function runUploadAnalysis(
  videoId: string,
  mediaPath: string,
  title: string,
  duration: number,
  upload: UploadInfo,
): Promise<void> {
  await ensureDir(videoDir(videoId));
  const cached = await loadSource(videoId);
  if (cached) {
    await updateAnalysis(videoId, {
      status: 'done',
      message: undefined,
      error: undefined,
      title: cached.title,
      duration: cached.duration,
      upload: cached.upload,
    });
    notifySourceReady(videoId);
    return;
  }

  await updateAnalysis(videoId, {
    status: 'analyzing',
    message: 'Đang chuẩn bị nhận dạng audio từ file tải lên…',
    error: undefined,
    title,
    duration,
    upload,
  });

  const result = await transcribeMedia({
    videoId,
    mediaPath,
    onProgress: (message) => setMessage(videoId, message),
  });

  if (result.language === 'vi') {
    throw new AppError('Video này đã là tiếng Việt nên không cần lồng tiếng.', 422);
  }

  const segments = mergeCues(result.cues, 15);
  if (!segments.length) {
    throw new AppError('Không nhận dạng được lời nói trong file đã tải lên.', 422);
  }

  const now = new Date().toISOString();
  const source: SourceData = {
    videoId,
    title,
    description: '',
    duration,
    language: result.language,
    sourceType: 'audio',
    segments,
    upload,
    createdAt: now,
    updatedAt: now,
  };
  await finish(videoId, source);
}

export function startAnalysisForInfo(info: YtdlpInfo, url: string): Promise<void> {
  const videoId = info.id;
  const current = inFlight.get(videoId);
  if (current) return current;

  const task = runInfoAnalysis(info, url)
    .catch((error) => fail(videoId, error))
    .finally(() => {
      inFlight.delete(videoId);
    });

  inFlight.set(videoId, task);
  return task;
}

export function startUploadAnalysis(
  videoId: string,
  mediaPath: string,
  title: string,
  duration: number,
  upload: UploadInfo,
): Promise<void> {
  const current = inFlight.get(videoId);
  if (current) return current;

  const task = runUploadAnalysis(videoId, mediaPath, title, duration, upload)
    .catch((error) => fail(videoId, error))
    .finally(() => {
      inFlight.delete(videoId);
    });

  inFlight.set(videoId, task);
  return task;
}

export async function resumeAnalysisIfNeeded(videoId: string): Promise<void> {
  if (inFlight.has(videoId)) return;
  const source = await loadSource(videoId);
  if (source) {
    if (source.language === 'vi') {
      await fail(videoId, new AppError('Video này đã là tiếng Việt nên không cần lồng tiếng.', 422));
      return;
    }
    notifySourceReady(videoId);
    return;
  }

  const meta = await loadAnalysis(videoId);
  if (!meta || meta.status !== 'analyzing') return;

  if (meta.upload) {
    const mediaPath = path.join(videoDir(videoId), meta.upload.file);
    const files = await listFiles(path.dirname(mediaPath));
    if (!files.includes(mediaPath)) {
      await fail(videoId, new AppError('Không tìm thấy file media đã tải lên để tiếp tục.', 410));
      return;
    }
    await startUploadAnalysis(
      videoId,
      mediaPath,
      meta.title || 'File đã tải lên',
      meta.duration || 0,
      meta.upload,
    );
    return;
  }

  if (!meta.url) {
    await fail(videoId, new AppError('Thiếu link video để tiếp tục phân tích.', 410));
    return;
  }

  try {
    await setMessage(videoId, 'Đang khôi phục phân tích video…');
    const info = await getInfo(meta.url);
    await startAnalysisForInfo(info, meta.url);
  } catch (error) {
    await fail(videoId, error);
  }
}
