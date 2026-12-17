import path from 'node:path';
import { config } from './config';

/**
 * Tăng mỗi khi cách ghép audio/giọng đọc thay đổi để job cũ tự tạo lại.
 * Job ID cũ không có hậu tố phiên bản vẫn được tự ánh xạ sang phiên bản mới.
 */
export const AUDIO_CACHE_VERSION = 5;

export function isSafeVideoId(value: string): boolean {
  return /^[A-Za-z0-9_-]{1,80}$/.test(value);
}

export function isSafeVoiceKey(value: string): boolean {
  return /^[a-z][a-z-]*-r\d{2,4}(?:-v\d+)?$/.test(value);
}

export function voiceKeyFor(voice: string, rate: number): string {
  return `${voice}-r${Math.round(rate * 100)}-v${AUDIO_CACHE_VERSION}`;
}

/** Bỏ hậu tố phiên bản cũ (nếu có) và gắn phiên bản cache hiện tại. */
export function normalizeVoiceKey(value: string): string | null {
  const match = /^([a-z][a-z-]*-r\d{2,4})(?:-v\d+)?$/.exec(value);
  if (!match) return null;
  return `${match[1]}-v${AUDIO_CACHE_VERSION}`;
}

export function encodeJobId(videoId: string, voiceKey: string): string {
  return Buffer.from(`${videoId}\n${voiceKey}`, 'utf8').toString('base64url');
}

export function decodeJobId(jobId: string): { videoId: string; voiceKey: string } | null {
  try {
    const decoded = Buffer.from(jobId, 'base64url').toString('utf8');
    const [videoId, voiceKey] = decoded.split('\n');
    if (!videoId || !voiceKey) return null;
    if (!isSafeVideoId(videoId) || !isSafeVoiceKey(voiceKey)) return null;
    const normalizedVoiceKey = normalizeVoiceKey(voiceKey);
    if (!normalizedVoiceKey) return null;
    return { videoId, voiceKey: normalizedVoiceKey };
  } catch {
    return null;
  }
}

export function videoDir(videoId: string): string {
  return path.join(config.cacheDir, videoId);
}

export function voiceDir(videoId: string, voiceKey: string): string {
  return path.join(videoDir(videoId), voiceKey);
}

export function sourceFile(videoId: string): string {
  return path.join(videoDir(videoId), 'source.json');
}

export function analysisFile(videoId: string): string {
  return path.join(videoDir(videoId), 'analysis.json');
}

export function jobFile(videoId: string, voiceKey: string): string {
  return path.join(voiceDir(videoId, voiceKey), 'job.json');
}

export function chunksDir(videoId: string, voiceKey: string): string {
  return path.join(voiceDir(videoId, voiceKey), 'chunks');
}

export function chunkFile(videoId: string, voiceKey: string, index: number): string {
  return path.join(chunksDir(videoId, voiceKey), `chunk-${String(index).padStart(3, '0')}.mp3`);
}

export function segmentsDir(videoId: string, voiceKey: string): string {
  return path.join(voiceDir(videoId, voiceKey), 'segs');
}

export function fullAudioFile(videoId: string, voiceKey: string): string {
  return path.join(voiceDir(videoId, voiceKey), 'full.mp3');
}

export function sttDir(videoId: string): string {
  return path.join(videoDir(videoId), 'stt');
}

export function subsTmpDir(videoId: string): string {
  return path.join(videoDir(videoId), 'subs-tmp');
}
