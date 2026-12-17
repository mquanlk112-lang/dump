import fsSync from 'node:fs';
import fs from 'node:fs/promises';
import path from 'node:path';
import { config } from '../config';
import { AppError, ExternalError, errorMessage, truncate } from '../utils/errors';
import { run } from '../utils/exec';
import { ensureDir, fileSize, listFiles, readJson, writeJsonAtomic } from '../utils/fs';
import { createLimiter, withRetry } from '../utils/retry';
import { baseLanguage, cleanText, isNonSpeech } from '../utils/text';
import { downloadAudio } from './ytdlp';
import { ffprobeDuration, normalizeAudio, splitAudio } from './audio';
import { apiLimiter } from './limiter';
import type { Cue } from './subtitles';

interface SttMeta {
  language?: string;
  duration?: number;
  createdAt: string;
  updatedAt: string;
}

interface GroqSegment {
  start?: number;
  end?: number;
  text?: string;
}

interface GroqResponse {
  text?: string;
  language?: string;
  segments?: GroqSegment[];
}

interface SttChunkResult {
  language?: string;
  segments: Array<{ start: number; end: number; text: string }>;
}

interface LocalWhisperItem {
  offsets?: { from?: number; to?: number };
  text?: string;
}

interface LocalWhisperJson {
  result?: { language?: string };
  transcription?: LocalWhisperItem[];
  text?: string;
}

export type SttProvider = 'groq' | 'local-whisper';

/** Chọn nhà cung cấp nhận dạng audio: auto = có GROQ_API_KEY thì Groq, không có thì Whisper cục bộ. */
export function activeSttProvider(): SttProvider {
  const raw = (config.sttProvider || 'auto').toLowerCase();
  if (raw === 'groq') return 'groq';
  if (['local', 'local-whisper', 'whisper', 'whisper-cpp', 'free'].includes(raw)) {
    return 'local-whisper';
  }
  return config.groqApiKey ? 'groq' : 'local-whisper';
}

function canExecute(file: string): boolean {
  try {
    fsSync.accessSync(file, fsSync.constants.X_OK);
    return true;
  } catch {
    return false;
  }
}

function canRead(file: string): boolean {
  try {
    fsSync.accessSync(file, fsSync.constants.R_OK);
    return true;
  } catch {
    return false;
  }
}

export function localWhisperAvailable(): boolean {
  return canExecute(config.localWhisperBin) && canRead(config.localWhisperModel);
}

export function sttProviderReady(): boolean {
  return activeSttProvider() === 'groq' ? Boolean(config.groqApiKey) : localWhisperAvailable();
}

function assertLocalWhisperReady(): void {
  if (localWhisperAvailable()) return;
  const missing: string[] = [];
  if (!canExecute(config.localWhisperBin)) missing.push(`chương trình ${config.localWhisperBin}`);
  if (!canRead(config.localWhisperModel)) missing.push(`model ${config.localWhisperModel}`);
  throw new AppError(
    `Chưa có Whisper cục bộ (thiếu ${missing.join(' và ')}). Hãy chạy "bash server/scripts/setup-local-whisper.sh" hoặc đặt WHISPER_CLI_PATH / WHISPER_MODEL_PATH trong .env, hoặc điền GROQ_API_KEY để dùng Groq.`,
    500,
  );
}

const localWhisperLimiter = createLimiter(config.localWhisperConcurrency);

export interface TranscribeOptions {
  videoId: string;
  mediaPath?: string;
  url?: string;
  onProgress?: (message: string) => void | Promise<void>;
}

export interface TranscribeResult {
  language: string;
  cues: Cue[];
  duration: number;
}

const LANGUAGE_NAMES: Record<string, string> = {
  vietnamese: 'vi',
  english: 'en',
  japanese: 'ja',
  korean: 'ko',
  chinese: 'zh',
  french: 'fr',
  german: 'de',
  spanish: 'es',
  portuguese: 'pt',
  russian: 'ru',
  thai: 'th',
  indonesian: 'id',
  malay: 'ms',
  italian: 'it',
  hindi: 'hi',
  arabic: 'ar',
  turkish: 'tr',
  dutch: 'nl',
  polish: 'pl',
  swedish: 'sv',
  danish: 'da',
  finnish: 'fi',
  norwegian: 'no',
  czech: 'cs',
  ukrainian: 'uk',
  romanian: 'ro',
  hungarian: 'hu',
  greek: 'el',
  hebrew: 'he',
  persian: 'fa',
  bengali: 'bn',
  tamil: 'ta',
  telugu: 'te',
  urdu: 'ur',
  khmer: 'km',
  lao: 'lo',
  burmese: 'my',
  filipino: 'fil',
  tagalog: 'tl',
  swahili: 'sw',
};

function mapLanguage(value: string | undefined): string {
  if (!value) return '';
  const raw = value.trim().toLowerCase();
  if (!raw) return '';
  if (/^[a-z]{2,3}$/.test(raw)) return raw;
  const first = raw.split(/[-_ ]/)[0];
  if (LANGUAGE_NAMES[raw]) return LANGUAGE_NAMES[raw];
  if (LANGUAGE_NAMES[first]) return LANGUAGE_NAMES[first];
  return '';
}

async function requestGroq(
  file: string,
  language: string,
  includeTimestamps: boolean,
): Promise<GroqResponse> {
  if (!config.groqApiKey) {
    throw new AppError('Chưa cấu hình GROQ_API_KEY trong .env nên không thể nhận dạng audio.', 500);
  }

  const size = await fileSize(file);
  if (size <= 0) throw new AppError('File audio để nhận dạng bị rỗng.', 500);
  if (size > 25 * 1024 * 1024) {
    throw new AppError(
      'Khối audio lớn hơn 25MB. Hãy giảm STT_CHUNK_SECONDS trong .env rồi thử lại.',
      413,
    );
  }

  const buffer = await import('node:fs/promises').then((fs) => fs.readFile(file));
  const form = new FormData();
  form.append('model', config.groqModel);
  form.append('response_format', 'verbose_json');
  form.append('temperature', '0');
  if (includeTimestamps) form.append('timestamp_granularities[]', 'segment');
  if (language && /^[a-z]{2,3}$/.test(language)) form.append('language', language);
  form.append('file', new Blob([new Uint8Array(buffer)], { type: 'audio/mpeg' }), 'chunk.mp3');

  const response = await apiLimiter(() =>
    fetch('https://api.groq.com/openai/v1/audio/transcriptions', {
      method: 'POST',
      headers: { Authorization: `Bearer ${config.groqApiKey}` },
      body: form,
      signal: AbortSignal.timeout(300_000),
    }),
  );

  if (!response.ok) {
    const body = await response.text().catch(() => '');
    const retryAfter = Number(response.headers.get('retry-after'));
    const options = {
      status: response.status,
      retryable: response.status === 429 || response.status >= 500,
      retryAfterMs: Number.isFinite(retryAfter) && retryAfter > 0 ? retryAfter * 1000 : undefined,
    };
    if (response.status === 401 || response.status === 403) {
      throw new ExternalError(
        'Groq từ chối API key. Hãy kiểm tra GROQ_API_KEY trong .env.',
        { ...options, retryable: false },
      );
    }
    if (response.status === 413) {
      throw new ExternalError('File audio quá lớn đối với Groq.', {
        ...options,
        retryable: false,
      });
    }
    throw new ExternalError(
      `Groq lỗi ${response.status}: ${truncate(body, 500)}`,
      options,
    );
  }

  try {
    return (await response.json()) as GroqResponse;
  } catch {
    throw new ExternalError('Groq trả về dữ liệu không hợp lệ.', { retryable: true });
  }
}

function whisperLanguage(language: string): string {
  const code = mapLanguage(language);
  if (!code) return 'auto';
  if (code === 'fil') return 'tl';
  return /^[a-z]{2}$/.test(code) ? code : 'auto';
}

async function transcribeChunkLocal(
  file: string,
  language: string,
  chunkDuration: number,
): Promise<SttChunkResult> {
  assertLocalWhisperReady();

  const dir = path.dirname(file);
  const stamp = `${process.pid}-${Date.now()}-${Math.random().toString(36).slice(2, 8)}`;
  const prefix = path.join(dir, `.whisper-${stamp}`);
  const jsonPath = `${prefix}.json`;
  const args = [
    '-m',
    config.localWhisperModel,
    '-f',
    file,
    '-l',
    whisperLanguage(language),
    '-t',
    String(config.localWhisperThreads),
    '-np',
    '-oj',
    '-of',
    prefix,
  ];

  let raw = '';
  try {
    await localWhisperLimiter(() =>
      run(config.localWhisperBin, args, {
        timeoutMs: config.localWhisperTimeoutMs,
        maxBuffer: 8 * 1024 * 1024,
      }),
    );
    raw = await fs.readFile(jsonPath, 'utf8');
  } catch (error) {
    throw new ExternalError(
      `Whisper cục bộ nhận dạng thất bại: ${truncate(errorMessage(error), 500)}`,
      { retryable: false },
    );
  } finally {
    await Promise.all([fs.rm(jsonPath, { force: true }), fs.rm(prefix, { force: true })]).catch(
      () => undefined,
    );
  }

  let data: LocalWhisperJson;
  try {
    data = JSON.parse(raw) as LocalWhisperJson;
  } catch {
    throw new ExternalError('Whisper cục bộ trả về dữ liệu không hợp lệ.', { retryable: false });
  }

  const detected = mapLanguage(data.result?.language) || mapLanguage(language);
  if (detected === 'vi') {
    throw new AppError('Video này đã là tiếng Việt nên không cần lồng tiếng.', 422);
  }

  const segments: SttChunkResult['segments'] = [];
  const rawSegments = Array.isArray(data.transcription) ? data.transcription : [];

  for (const item of rawSegments) {
    const text = cleanText(item?.text || '');
    if (!text || isNonSpeech(text)) continue;
    let start = Number(item?.offsets?.from) / 1000;
    let end = Number(item?.offsets?.to) / 1000;
    if (!Number.isFinite(start) || start < 0) start = 0;
    if (!Number.isFinite(end) || end <= start) end = Math.min(chunkDuration, start + 2);
    start = Math.min(start, chunkDuration);
    end = Math.min(Math.max(end, start + 0.4), chunkDuration);
    if (end <= start) continue;
    segments.push({ start, end, text });
  }

  if (!segments.length) {
    const text = cleanText(data.text || '');
    if (text && !isNonSpeech(text)) {
      segments.push({ start: 0, end: chunkDuration, text });
    }
  }

  segments.sort((a, b) => a.start - b.start);
  return { language: detected, segments };
}

async function transcribeChunkGroq(
  file: string,
  language: string,
  chunkDuration: number,
): Promise<SttChunkResult> {
  if (!config.groqApiKey) {
    throw new AppError(
      'Đang đặt STT_PROVIDER=groq nhưng chưa có GROQ_API_KEY trong .env. Hãy xoá/đổi thành auto để dùng Whisper cục bộ miễn phí.',
      500,
    );
  }

  let includeTimestamps = true;
  let response: GroqResponse;

  try {
    response = await withRetry(
      async () => {
        try {
          return await requestGroq(file, language, includeTimestamps);
        } catch (error) {
          if (
            includeTimestamps &&
            error instanceof ExternalError &&
            error.status === 400 &&
            error.message.toLowerCase().includes('timestamp')
          ) {
            includeTimestamps = false;
            return await requestGroq(file, language, false);
          }
          throw error;
        }
      },
      { label: 'Groq Whisper' },
    );
  } catch (error) {
    if (error instanceof ExternalError && error.status === 429) {
      throw new AppError('Groq đang giới hạn tốc độ. Vui lòng thử lại sau ít phút.', 429);
    }
    throw error;
  }

  const detected = mapLanguage(response.language);
  if (detected === 'vi') {
    throw new AppError('Video này đã là tiếng Việt nên không cần lồng tiếng.', 422);
  }

  const segments: SttChunkResult['segments'] = [];
  const rawSegments = Array.isArray(response.segments) ? response.segments : [];

  for (const item of rawSegments) {
    const text = cleanText(item.text || '');
    if (!text || isNonSpeech(text)) continue;
    let start = Number(item.start);
    let end = Number(item.end);
    if (!Number.isFinite(start) || start < 0) start = 0;
    if (!Number.isFinite(end) || end <= start) end = Math.min(chunkDuration, start + 2);
    start = Math.min(start, chunkDuration);
    end = Math.min(Math.max(end, start + 0.4), chunkDuration);
    if (end <= start) continue;
    segments.push({ start, end, text });
  }

  if (!segments.length) {
    const text = cleanText(response.text || '');
    if (text && !isNonSpeech(text)) {
      segments.push({ start: 0, end: chunkDuration, text });
    }
  }

  segments.sort((a, b) => a.start - b.start);
  return { language: detected, segments };
}

async function transcribeChunk(
  file: string,
  language: string,
  chunkDuration: number,
): Promise<SttChunkResult> {
  if (activeSttProvider() === 'local-whisper') {
    return transcribeChunkLocal(file, language, chunkDuration);
  }
  return transcribeChunkGroq(file, language, chunkDuration);
}

export async function transcribeMedia(options: TranscribeOptions): Promise<TranscribeResult> {
  const provider = activeSttProvider();
  if (provider === 'groq' && !config.groqApiKey) {
    throw new AppError(
      'Đang đặt STT_PROVIDER=groq nhưng chưa có GROQ_API_KEY trong .env. Hãy xoá/đổi thành auto để dùng Whisper cục bộ miễn phí.',
      500,
    );
  }
  if (provider === 'local-whisper') assertLocalWhisperReady();

  const dir = path.join(config.cacheDir, options.videoId, 'stt');
  await ensureDir(dir);
  const normalized = path.join(dir, 'audio.mp3');

  let sourcePath = options.mediaPath || '';
  if (!sourcePath) {
    const existing = (await listFiles(dir)).find(
      (file) => path.basename(file).startsWith('source.') && !file.endsWith('.part'),
    );
    sourcePath = existing || '';
  }

  if ((await fileSize(normalized)) < 1000) {
    if (!sourcePath) {
      if (!options.url) {
        throw new AppError('Không có nguồn audio để nhận dạng.', 400);
      }
      await options.onProgress?.('Đang tải audio từ YouTube…');
      sourcePath = await downloadAudio(options.url, dir);
    }
    await options.onProgress?.('Đang chuẩn hoá audio (mono 16kHz)…');
    await normalizeAudio(sourcePath, normalized);
  }

  const duration = await ffprobeDuration(normalized);
  const metaPath = path.join(dir, 'meta.json');
  const meta = (await readJson<SttMeta>(metaPath)) || {
    createdAt: new Date().toISOString(),
    updatedAt: new Date().toISOString(),
  };
  meta.duration = duration;
  meta.updatedAt = new Date().toISOString();
  await writeJsonAtomic(metaPath, meta);

  const chunksDir = path.join(dir, 'chunks');
  let chunkFiles = (await listFiles(chunksDir))
    .filter((file) => file.endsWith('.mp3'))
    .sort((a, b) => a.localeCompare(b));

  if (!chunkFiles.length) {
    await options.onProgress?.('Đang cắt audio thành các khối…');
    chunkFiles = await splitAudio(normalized, chunksDir, config.sttChunkSeconds);
  }

  const chunkDurations: number[] = [];
  for (const file of chunkFiles) {
    chunkDurations.push(await ffprobeDuration(file));
  }

  const results: SttChunkResult[] = [];
  let detectedLanguage = mapLanguage(meta.language);

  for (let index = 0; index < chunkFiles.length; index += 1) {
    const resultPath = path.join(dir, `result-${String(index).padStart(3, '0')}.json`);
    const cached = await readJson<SttChunkResult>(resultPath);
    if (cached && Array.isArray(cached.segments)) {
      results.push(cached);
      if (!detectedLanguage && cached.language) {
        detectedLanguage = mapLanguage(cached.language);
        meta.language = detectedLanguage;
      }
      continue;
    }

    await options.onProgress?.(
      `Đang nhận dạng audio bằng ${
        provider === 'local-whisper' ? 'Whisper cục bộ' : 'Groq Whisper'
      }: khối ${index + 1}/${chunkFiles.length}…`,
    );
    const result = await transcribeChunk(
      chunkFiles[index],
      detectedLanguage,
      chunkDurations[index],
    );

    if (result.language) {
      detectedLanguage = result.language;
      if (!meta.language) {
        meta.language = result.language;
        meta.updatedAt = new Date().toISOString();
        await writeJsonAtomic(metaPath, meta);
      }
    }

    await writeJsonAtomic(resultPath, result);
    results.push(result);
  }

  const cues: Cue[] = [];
  let offset = 0;
  for (let index = 0; index < results.length; index += 1) {
    for (const segment of results[index].segments) {
      const start = offset + segment.start;
      const end = offset + segment.end;
      if (end <= start) continue;
      cues.push({
        start,
        end,
        text: segment.text,
      });
    }
    offset += chunkDurations[index];
  }

  cues.sort((a, b) => a.start - b.start);
  return {
    language: detectedLanguage || baseLanguage(meta.language || ''),
    cues,
    duration,
  };
}
