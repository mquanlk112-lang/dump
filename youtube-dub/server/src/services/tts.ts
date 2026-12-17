import fs from 'node:fs/promises';
import path from 'node:path';
import { config, voiceDef, type VoiceName } from '../config';
import type { Segment } from '../types';
import { AppError, ExternalError, errorMessage, truncate } from '../utils/errors';
import { ensureDir, fileSize } from '../utils/fs';
import { apiLimiter } from './limiter';
import { createLimiter, sleep, withRetry } from '../utils/retry';
import { run } from '../utils/exec';
import { cleanText } from '../utils/text';

const GOOGLE_TTS_USER_AGENT =
  'Mozilla/5.0 (Linux; Android 13) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/126.0 Mobile Safari/537.36';
// Edge-TTS đôi khi bị Microsoft giới hạn/ngắt kết nối; tạm chuyển sang Google TTS miễn phí
// trong vài chục giây rồi thử lại Edge-TTS để giọng đọc không bị kẹt cả khối.
const EDGE_COOLDOWN_MIN_MS = 60_000;
const EDGE_COOLDOWN_MAX_MS = 10 * 60_000;
const EDGE_FAILURE_THRESHOLD = 2;
const EDGE_FAST_FAIL_MS = 8_000;

// Tách giới hạn riêng cho Edge-TTS để một tiến trình Edge bị treo không chiếm chỗ
// của các request Google Translate/Google TTS dự phòng.
const edgeLimiter = createLimiter(Math.max(1, Math.min(4, config.requestConcurrency)));

let edgeCooldownUntil = 0;
let edgeCooldownMs = EDGE_COOLDOWN_MIN_MS;
let edgeFailureStreak = 0;

class EdgeSkippedError extends Error {
  constructor() {
    super('Edge-TTS đang tạm nghỉ, dùng Google TTS dự phòng.');
    this.name = 'EdgeSkippedError';
  }
}

function speechText(value: string): string {
  return cleanText(
    value
      .replace(/>>\s*/g, ' ')
      .replace(/\[\s*_+\s*\]/g, ' ')
      .replace(/[\u{1F000}-\u{1FAFF}\u{2600}-\u{27BF}\u{FE0F}]/gu, ' ')
      .replace(/\s+/g, ' '),
  ).slice(0, 3000);
}

/** Chia câu thành các mảnh <= max ký tự (giới hạn của Google Translate TTS). */
function splitForGoogleTts(text: string, max = 180): string[] {
  const sentences = text
    .split(/(?<=[.!?…;:])\s+/u)
    .map((part) => part.trim())
    .filter(Boolean);
  const lines: string[] = [];
  let current = '';

  const flush = () => {
    if (current.trim()) lines.push(current.trim());
    current = '';
  };

  const pushWords = (sentence: string) => {
    for (const rawWord of sentence.split(/\s+/)) {
      let word = rawWord;
      if (!word) continue;
      while (word.length > max) {
        flush();
        lines.push(word.slice(0, max));
        word = word.slice(max);
      }
      if (!word) continue;
      if (!current) {
        current = word;
      } else if (current.length + 1 + word.length <= max) {
        current += ` ${word}`;
      } else {
        flush();
        current = word;
      }
    }
  };

  for (const sentence of sentences) {
    if (sentence.length <= max) {
      if (current && current.length + 1 + sentence.length > max) flush();
      current = current ? `${current} ${sentence}` : sentence;
    } else {
      pushWords(sentence);
    }
  }
  flush();
  return lines;
}

async function fetchGoogleTtsPiece(text: string): Promise<Buffer> {
  const url =
    'https://translate.google.com/translate_tts?ie=UTF-8&client=tw-ob&tl=vi' +
    `&total=1&idx=0&textlen=${text.length}&q=${encodeURIComponent(text)}`;

  let response: Response;
  try {
    response = await fetch(url, {
      headers: {
        'User-Agent': GOOGLE_TTS_USER_AGENT,
        Accept: 'audio/mpeg,*/*',
      },
      signal: AbortSignal.timeout(30_000),
    });
  } catch {
    throw new ExternalError('Không kết nối được Google TTS miễn phí.', { retryable: true });
  }

  if (!response.ok) {
    const retryAfter = Number(response.headers.get('retry-after'));
    throw new ExternalError(`Google TTS lỗi ${response.status}.`, {
      status: response.status,
      retryable: response.status === 429 || response.status >= 500,
      retryAfterMs: Number.isFinite(retryAfter) && retryAfter > 0 ? retryAfter * 1000 : undefined,
    });
  }

  const contentType = response.headers.get('content-type') || '';
  const buffer = Buffer.from(await response.arrayBuffer());
  if (!contentType.toLowerCase().includes('audio') || buffer.length < 300) {
    throw new ExternalError('Google TTS trả về dữ liệu không hợp lệ.', { retryable: true });
  }
  return buffer;
}

async function synthesizeGoogleText(text: string, rate: number, output: string): Promise<void> {
  const pieces = splitForGoogleTts(text);
  if (!pieces.length) throw new AppError('Đoạn dịch rỗng, không thể tạo giọng đọc.', 422);

  const buffers: Buffer[] = [];
  for (const piece of pieces) {
    const buffer = await withRetry(
      () => apiLimiter(() => fetchGoogleTtsPiece(piece)),
      { max: Math.min(config.retryMax, 2), baseMs: 600, label: 'Google TTS' },
    );
    buffers.push(buffer);
  }

  const raw = `${output}.${process.pid}.${Date.now()}.raw.mp3`;
  await fs.writeFile(raw, Buffer.concat(buffers));
  try {
    if (Math.abs(rate - 1) > 0.005) {
      const tempo = Math.min(1.5, Math.max(0.5, rate));
      await run(
        config.ffmpegPath,
        [
          '-y',
          '-i',
          raw,
          '-filter:a',
          `atempo=${tempo.toFixed(3)}`,
          '-c:a',
          'libmp3lame',
          '-b:a',
          '64k',
          '-ar',
          '44100',
          '-ac',
          '1',
          output,
        ],
        { timeoutMs: 90_000, maxBuffer: 8 * 1024 * 1024 },
      );
    } else {
      await fs.rename(raw, output);
      return;
    }
  } finally {
    await fs.rm(raw, { force: true }).catch(() => undefined);
  }
}

async function synthesizeEdgeText(
  segment: Segment,
  voice: VoiceName,
  text: string,
  rateArg: string,
  output: string,
): Promise<void> {
  const voiceInfo = voiceDef(voice);
  const maxRetries = config.ttsFallbackEnabled ? Math.min(config.retryMax, 1) : config.retryMax;
  let lastError: unknown;

  for (let attempt = 0; attempt <= maxRetries; attempt += 1) {
    const startedAt = Date.now();
    try {
      await edgeLimiter(async () => {
        // Kiểm tra lại sau khi xếp hàng: các đoạn khác có thể vừa kích hoạt tạm nghỉ Edge.
        if (config.ttsFallbackEnabled && Date.now() < edgeCooldownUntil) {
          throw new EdgeSkippedError();
        }
        await run(
          config.edgeTtsPath,
          [
            '--voice',
            voiceInfo.id,
            `--rate=${rateArg}`,
            '--no-progress',
            '--text',
            text,
            '--write-media',
            output,
          ],
          { timeoutMs: config.edgeTtsTimeoutMs, retryable: true },
        );
      });
      if ((await fileSize(output)) < 200) {
        throw new ExternalError('Edge-TTS trả về file rỗng.', { retryable: true });
      }
      return;
    } catch (error) {
      lastError = error;
      if (error instanceof EdgeSkippedError) throw error;
      if (attempt >= maxRetries) break;
      // Lỗi nhanh (kết nối bị ngắt) thì thử lại 1 lần; treo lâu thì chuyển ngay sang dự phòng.
      if (config.ttsFallbackEnabled && Date.now() - startedAt > EDGE_FAST_FAIL_MS) break;
      const waitMs = 600 + Math.floor(Math.random() * 300);
      console.warn(
        `[retry] Edge-TTS đoạn ${segment.id}: lần ${attempt + 1} thất bại, chờ ${waitMs}ms`,
      );
      await sleep(waitMs);
    }
  }
  throw lastError;
}


let rubberbandAvailable: boolean | null = null;

async function hasRubberband(): Promise<boolean> {
  if (rubberbandAvailable !== null) return rubberbandAvailable;
  try {
    const { stdout } = await run(config.ffmpegPath, ['-hide_banner', '-filters'], {
      timeoutMs: 15_000,
      maxBuffer: 1024 * 1024,
    });
    rubberbandAvailable = /\brubberband\b/.test(stdout);
  } catch {
    rubberbandAvailable = false;
  }
  return rubberbandAvailable;
}

/** Đổi cao độ giọng đọc (pitch) để tạo biến thể giọng nghe khác, giữ nguyên tốc độ. */
async function pitchShiftFile(input: string, output: string, pitch: number): Promise<void> {
  const staged = `${output}.pitch.tmp.mp3`;
  try {
    const filter = (await hasRubberband())
      ? `rubberband=pitch=${pitch.toFixed(3)}`
      : `asetrate=44100*${pitch.toFixed(3)},atempo=${(1 / pitch).toFixed(4)},aresample=44100`;
    await run(
      config.ffmpegPath,
      [
        '-y', '-i', input,
        '-filter:a', filter,
        '-c:a', 'libmp3lame', '-b:a', '64k', '-ar', '44100', '-ac', '1',
        staged,
      ],
      { timeoutMs: 180_000, maxBuffer: 8 * 1024 * 1024 },
    );
    await fs.rename(staged, output);
  } catch (error) {
    await fs.rm(staged, { force: true }).catch(() => undefined);
    throw error;
  }
}

export async function synthesizeSegment(
  segment: Segment,
  voice: VoiceName,
  rate: number,
  outputDir: string,
): Promise<string | null> {
  const text = speechText(segment.translation || '');
  if (!text) return null;

  await ensureDir(outputDir);
  const final = path.join(outputDir, `${segment.id}.mp3`);
  if ((await fileSize(final)) > 500) return final;

  const def = voiceDef(voice);
  const pitch = def.pitch ?? 1;
  const finalize = async (tmp: string): Promise<string> => {
    if (Math.abs(pitch - 1) <= 0.01) {
      await fs.rename(tmp, final);
      return final;
    }
    try {
      await pitchShiftFile(tmp, final, pitch);
      await fs.rm(tmp, { force: true }).catch(() => undefined);
    } catch (error) {
      console.warn(`[tts] đổi cao độ giọng ${voice} lỗi, dùng giọng gốc: ${errorMessage(error)}`);
      await fs.rename(tmp, final);
    }
    return final;
  };

  const percent = Math.round((rate - 1) * 100);
  const rateArg = `${percent >= 0 ? '+' : ''}${percent}%`;
  const stamp = `${process.pid}.${Date.now()}`;
  const edgeTmp = path.join(outputDir, `${segment.id}.${stamp}.edge.tmp.mp3`);
  const googleTmp = path.join(outputDir, `${segment.id}.${stamp}.google.tmp.mp3`);

  let edgeError: unknown = null;
  const edgeAllowed = def.engine === 'edge' && Date.now() >= edgeCooldownUntil;

  if (edgeAllowed) {
    try {
      await synthesizeEdgeText(segment, voice, text, rateArg, edgeTmp);
      edgeFailureStreak = 0;
      edgeCooldownUntil = 0;
      edgeCooldownMs = EDGE_COOLDOWN_MIN_MS;
      return finalize(edgeTmp);
    } catch (error) {
      await fs.rm(edgeTmp, { force: true }).catch(() => undefined);
      if (error instanceof EdgeSkippedError) {
        edgeError = null;
      } else {
        edgeError = error;
        edgeFailureStreak += 1;
        console.warn(
          `[tts] Edge-TTS đoạn ${segment.id} thất bại: ${truncate(errorMessage(error), 200)}`,
        );
        if (!config.ttsFallbackEnabled) {
          throw new AppError(
            `Tạo giọng đọc cho đoạn ${segment.id} thất bại. Edge-TTS có thể đang bị giới hạn; hãy thử lại.`,
            502,
          );
        }
        if (edgeFailureStreak >= EDGE_FAILURE_THRESHOLD) {
          edgeFailureStreak = 0;
          edgeCooldownUntil = Date.now() + edgeCooldownMs;
          console.warn(
            `[tts] Edge-TTS lỗi liên tiếp, tạm dùng Google TTS miễn phí trong ${Math.round(
              edgeCooldownMs / 1000,
            )}s.`,
          );
          edgeCooldownMs = Math.min(EDGE_COOLDOWN_MAX_MS, edgeCooldownMs * 2);
        }
      }
    }
  }

  try {
    await synthesizeGoogleText(text, rate, googleTmp);
    return finalize(googleTmp);
  } catch (fallbackError) {
    await fs.rm(googleTmp, { force: true }).catch(() => undefined);
    console.error(
      `[tts] Google TTS đoạn ${segment.id} cũng lỗi: ${errorMessage(fallbackError)}`,
    );
    const detail = edgeError ? 'Edge-TTS và Google TTS đều lỗi' : 'Google TTS lỗi';
    throw new AppError(
      `Tạo giọng đọc cho đoạn ${segment.id} thất bại (${detail}). Hãy thử lại.`,
      502,
    );
  }
}
