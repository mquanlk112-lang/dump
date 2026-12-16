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

const dataDir = resolveFromRoot(process.env.DATA_DIR || 'data');
const cacheDir = resolveFromRoot(process.env.CACHE_DIR || path.join(dataDir, 'cache'));
const cookiesRaw = (process.env.COOKIES_PATH || '').trim();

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

  requestConcurrency: Math.max(1, Math.floor(numberEnv('REQUEST_CONCURRENCY', 3))),
  retryMax: Math.max(0, Math.floor(numberEnv('RETRY_MAX', 5))),
  retryBaseMs: Math.max(200, Math.floor(numberEnv('RETRY_BASE_MS', 1200))),

  chunkSeconds: Math.max(60, Math.floor(numberEnv('CHUNK_SECONDS', 300))),
  sttChunkSeconds: Math.max(60, Math.min(900, Math.floor(numberEnv('STT_CHUNK_SECONDS', 600)))),

  cacheTtlDays: Math.max(1, numberEnv('CACHE_TTL_DAYS', 7)),
  cookiesPath: cookiesRaw ? resolveFromRoot(cookiesRaw) : '',
  ytdlpPath: (process.env.YTDLP_PATH || 'yt-dlp').trim(),
  ytdlpJsRuntime: (process.env.YTDLP_JS_RUNTIME || 'node').trim(),
  ffmpegPath: (process.env.FFMPEG_PATH || 'ffmpeg').trim(),
  ffprobePath: (process.env.FFPROBE_PATH || 'ffprobe').trim(),
  edgeTtsPath: (process.env.EDGE_TTS_PATH || 'edge-tts').trim(),
  maxUploadMb: Math.max(1, numberEnv('MAX_UPLOAD_MB', 2048)),
  trustProxy: boolEnv('TRUST_PROXY', false),
} as const;

export const VOICES = {
  female: {
    id: 'vi-VN-HoaiMyNeural',
    label: 'Nữ — HoaiMy',
  },
  male: {
    id: 'vi-VN-NamMinhNeural',
    label: 'Nam — NamMinh',
  },
} as const;

export type VoiceName = keyof typeof VOICES;

export function isVoiceName(value: unknown): value is VoiceName {
  return value === 'female' || value === 'male';
}

export function normalizeRate(value: unknown): number {
  const n = typeof value === 'number' ? value : Number(value);
  if (!Number.isFinite(n)) return 1;
  return Math.round(Math.min(1.5, Math.max(0.7, n)) * 100) / 100;
}
