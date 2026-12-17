import os from 'node:os';
import path from 'node:path';
import dotenv from 'dotenv';

const rootDir = path.resolve(__dirname, '../..');
dotenv.config({ path: path.join(rootDir, '.env') });
dotenv.config();

function numberEnv(name: string, fallback: number): number {
  const raw = process.env[name];
  if (raw === undefined || raw.trim() === '') return fallback;
  const value = Number(raw);
  return Number.isFinite(value) ? value : fallback;
}

function boolEnv(name: string, fallback: boolean): boolean {
  const raw = process.env[name];
  if (raw === undefined) return fallback;
  return ['1', 'true', 'yes', 'on'].includes(raw.toLowerCase());
}

function resolveFromRoot(value: string): string {
  return path.isAbsolute(value) ? value : path.resolve(rootDir, value);
}

const cpuCount =
  typeof os.availableParallelism === 'function'
    ? os.availableParallelism()
    : os.cpus().length || 4;
const dataDir = resolveFromRoot(process.env.DATA_DIR || 'data');
const cacheDir = resolveFromRoot(process.env.CACHE_DIR || path.join(dataDir, 'cache'));
const cookiesRaw = (process.env.COOKIES_PATH || '').trim();
const whisperBinRaw = (process.env.WHISPER_CLI_PATH || '').trim();
const whisperModelRaw = (process.env.WHISPER_MODEL_PATH || '').trim();

export const config = {
  rootDir,
  port: numberEnv('PORT', 3000),
  clientDir: path.join(rootDir, 'client', 'dist'),
  dataDir,
  cacheDir,
  tmpDir: path.join(dataDir, 'tmp'),

  groqApiKey: (process.env.GROQ_API_KEY || '').trim(),
  groqModel: (process.env.GROQ_WHISPER_MODEL || 'whisper-large-v3-turbo').trim(),
  geminiApiKey: (process.env.GEMINI_API_KEY || '').trim(),
  geminiModel: (process.env.GEMINI_MODEL || 'gemini-2.5-flash').trim(),

  // auto: có key thì dùng dịch vụ trả phí (Gemini/Groq), không có key thì dùng phương án miễn phí.
  translateProvider: (process.env.TRANSLATE_PROVIDER || 'auto').trim().toLowerCase(),
  sttProvider: (process.env.STT_PROVIDER || 'auto').trim().toLowerCase(),
  localWhisperBin: whisperBinRaw
    ? resolveFromRoot(whisperBinRaw)
    : path.join(dataDir, 'whisper', 'whisper-cli'),
  localWhisperModel: whisperModelRaw
    ? resolveFromRoot(whisperModelRaw)
    : path.join(dataDir, 'whisper', 'ggml-tiny-q5_1.bin'),
  localWhisperThreads: Math.max(
    1,
    Math.min(
      16,
      Math.floor(numberEnv('WHISPER_THREADS', Math.min(6, Math.max(2, cpuCount - 2)))),
    ),
  ),
  localWhisperConcurrency: Math.max(1, Math.floor(numberEnv('WHISPER_CONCURRENCY', 1))),
  localWhisperTimeoutMs: Math.max(60, numberEnv('WHISPER_TIMEOUT_SECONDS', 1800)) * 1000,

  requestConcurrency: Math.max(1, Math.floor(numberEnv('REQUEST_CONCURRENCY', 3))),
  retryMax: Math.max(0, Math.floor(numberEnv('RETRY_MAX', 5))),
  retryBaseMs: Math.max(200, Math.floor(numberEnv('RETRY_BASE_MS', 1200))),

  chunkSeconds: Math.max(60, Math.floor(numberEnv('CHUNK_SECONDS', 120))),
  sttChunkSeconds: Math.max(60, Math.min(900, Math.floor(numberEnv('STT_CHUNK_SECONDS', 600)))),

  cacheTtlDays: Math.max(1, numberEnv('CACHE_TTL_DAYS', 7)),
  cookiesPath: cookiesRaw ? resolveFromRoot(cookiesRaw) : '',
  ytdlpPath: (process.env.YTDLP_PATH || 'yt-dlp').trim(),
  ytdlpJsRuntime: (process.env.YTDLP_JS_RUNTIME || 'node').trim(),
  ffmpegPath: (process.env.FFMPEG_PATH || 'ffmpeg').trim(),
  ffprobePath: (process.env.FFPROBE_PATH || 'ffprobe').trim(),
  edgeTtsPath: (process.env.EDGE_TTS_PATH || 'edge-tts').trim(),
  edgeTtsTimeoutMs: Math.max(8, numberEnv('EDGE_TTS_TIMEOUT_SECONDS', 35)) * 1000,
  edgeTtsConcurrency: Math.max(1, Math.min(12, Math.floor(numberEnv('EDGE_TTS_CONCURRENCY', 5)))),
  ttsFallbackEnabled: boolEnv('TTS_FALLBACK_ENABLED', true),
  maxUploadMb: Math.max(1, numberEnv('MAX_UPLOAD_MB', 8192)),
  trustProxy: boolEnv('TRUST_PROXY', false),
} as const;

export interface VoiceDef {
  id: string;
  label: string;
  engine: 'edge' | 'google';
  base: 'female' | 'male';
  pitch?: number;
}

// female/male là hai giọng Edge-TTS gốc (tương thích cache cũ). Các giọng còn lại:
// female-google dùng Google Translate TTS; các giọng *high/*low là biến thể cao độ
// (pitch shift) của giọng gốc, tạo giọng nghe khác rõ rệt mà vẫn chuẩn tiếng Việt.
export const VOICES = {
  female: {
    id: 'vi-VN-HoaiMyNeural',
    label: 'Nữ — HoaiMy',
    engine: 'edge',
    base: 'female',
  },
  male: {
    id: 'vi-VN-NamMinhNeural',
    label: 'Nam — NamMinh',
    engine: 'edge',
    base: 'male',
  },
  'female-google': {
    id: '',
    label: 'Nữ — Google',
    engine: 'google',
    base: 'female',
  },
  'female-high': {
    id: 'vi-VN-HoaiMyNeural',
    label: 'Nữ cao — HoaiMy',
    engine: 'edge',
    base: 'female',
    pitch: 1.18,
  },
  'female-low': {
    id: 'vi-VN-HoaiMyNeural',
    label: 'Nữ trầm — HoaiMy',
    engine: 'edge',
    base: 'female',
    pitch: 0.88,
  },
  'male-high': {
    id: 'vi-VN-NamMinhNeural',
    label: 'Nam trẻ — NamMinh',
    engine: 'edge',
    base: 'male',
    pitch: 1.16,
  },
  'male-low': {
    id: 'vi-VN-NamMinhNeural',
    label: 'Nam trầm — NamMinh',
    engine: 'edge',
    base: 'male',
    pitch: 0.85,
  },
} satisfies Record<string, VoiceDef>;

export type VoiceName = keyof typeof VOICES;

export function isVoiceName(value: unknown): value is VoiceName {
  return typeof value === 'string' && Object.prototype.hasOwnProperty.call(VOICES, value);
}

export function voiceDef(name: VoiceName): VoiceDef {
  return VOICES[name] as VoiceDef;
}

export function normalizeRate(value: unknown): number {
  const n = typeof value === 'number' ? value : Number(value);
  if (!Number.isFinite(n)) return 1;
  return Math.round(Math.min(1.5, Math.max(0.7, n)) * 100) / 100;
}
