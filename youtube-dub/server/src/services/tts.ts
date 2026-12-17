import { spawn } from 'node:child_process';
import crypto from 'node:crypto';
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
const EDGE_COOLDOWN_MIN_MS = 30_000;
const EDGE_COOLDOWN_MAX_MS = 5 * 60_000;
const EDGE_FAILURE_THRESHOLD = 3;
// Mỗi mảnh Edge-TTS được thử lại tối đa 2 lần để giữ giọng đồng nhất.
const EDGE_MAX_RETRIES = 2;
// Tăng khi đổi cách tạo giọng/ghép audio để không dùng lại file cũ đã lỗi.
const TTS_CACHE_VERSION = 4;
const MAX_SPEECH_RATE = 2.0;
// Số ký tự tiếng Việt đọc được mỗi giây ở tốc độ 1.0 (đo với Edge-TTS).
const VI_CHARS_PER_SECOND = 17.0;
// Edge-TTS chèn khoảng lặng khá dài giữa các câu và sau câu cuối.
const VI_SENTENCE_PAUSE_SEC = 0.8;
const VI_COMMA_PAUSE_SEC = 0.18;

// Tách giới hạn riêng cho Edge-TTS để một tiến trình Edge bị treo không chiếm chỗ
// của các request Google Translate/Google TTS dự phòng.
const edgeLimiter = createLimiter(config.edgeTtsConcurrency);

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

/** Ước lượng thời gian đọc tiếng Việt (giây) ở tốc độ 1.0. */
function estimateSpeechSeconds(text: string): number {
  const compact = text.replace(/\s+/g, ' ').trim();
  if (!compact) return 0;
  const sentences = (compact.match(/[.!?…;:]+/g) || []).length;
  const commas = (compact.match(/[,،]+/g) || []).length;
  return Math.max(
    0.35,
    compact.length / VI_CHARS_PER_SECOND +
      Math.max(0, sentences - 1) * VI_SENTENCE_PAUSE_SEC +
      commas * VI_COMMA_PAUSE_SEC,
  );
}

/**
 * Chọn tốc độ đọc đủ nhanh để đoạn không bị cắt giữa câu nhưng không làm chậm
 * tốc độ người dùng đã chọn. Trả về hệ số so với tốc độ 1.0 (ví dụ 1.35).
 */
function fitSpeechRate(baseRate: number, text: string, maxDurationSec?: number): number {
  const requested = Math.max(0.5, Math.min(MAX_SPEECH_RATE, baseRate));
  if (!maxDurationSec || maxDurationSec <= 0) return requested;
  const target = Math.max(0.25, maxDurationSec * 0.95);
  const estimated = estimateSpeechSeconds(text);
  if (estimated <= target) return requested;
  const needed = estimated / target;
  return Math.min(MAX_SPEECH_RATE, Math.max(requested, needed));
}

function speechRateArg(rate: number): string {
  const percent = Math.round((rate - 1) * 100);
  return `${percent >= 0 ? '+' : ''}${percent}%`;
}

/** ffmpeg atempo chỉ nhận 0.5–2.0 mỗi filter, tốc độ lớn hơn thì nối nhiều filter. */
function atempoChain(rate: number): string {
  let remaining = Math.max(0.5, Math.min(4, rate));
  const parts: string[] = [];
  while (remaining > 2.0001) {
    parts.push('atempo=2.0');
    remaining /= 2;
  }
  if (remaining > 1.0001 || remaining < 0.9999) parts.push(`atempo=${remaining.toFixed(4)}`);
  return parts.join(',');
}

/** Đổi tỉ lệ pitch sang đơn vị Hz mà Edge-TTS nhận (--pitch=+20Hz). */
function edgePitchArg(base: 'female' | 'male', pitch?: number): string | null {
  if (!pitch || Math.abs(pitch - 1) < 0.01) return null;
  const baseHz = base === 'male' ? 120 : 200;
  const hz = Math.round((pitch - 1) * baseHz);
  if (!hz) return null;
  return `${hz > 0 ? '+' : ''}${hz}Hz`;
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

async function synthesizeGoogleText(
  text: string,
  rate: number,
  output: string,
  pitch = 1,
): Promise<void> {
  const pieces = splitForGoogleTts(text);
  if (!pieces.length) throw new AppError('Đoạn dịch rỗng, không thể tạo giọng đọc.', 422);

  // Tải các mảnh song song (apiLimiter vẫn giới hạn tổng request), thay vì nối tiếp từng mảnh.
  const buffers = await Promise.all(
    pieces.map((piece) =>
      withRetry(
        () => apiLimiter(() => fetchGoogleTtsPiece(piece)),
        { max: Math.min(config.retryMax, 2), baseMs: 600, label: 'Google TTS' },
      ),
    ),
  );

  const stamp = `${process.pid}.${Date.now()}.${Math.random().toString(36).slice(2, 8)}`;
  const pieceFiles: string[] = [];
  const inputs: string[] = [];
  try {
    for (let index = 0; index < buffers.length; index += 1) {
      const file = `${output}.${stamp}.piece-${index}.mp3`;
      pieceFiles.push(file);
      await fs.writeFile(file, buffers[index]);
      inputs.push('-i', file);
    }

    const filters: string[] = [];
    if (buffers.length > 1) {
      filters.push(
        `${buffers.map((_, index) => `[${index}:a]`).join('')}concat=n=${buffers.length}:v=0:a=1[cat]`,
      );
    }
    const chain: string[] = [];
    if (Math.abs(rate - 1) > 0.005) chain.push(atempoChain(rate));
    if (Math.abs(pitch - 1) > 0.01 && (await hasRubberband())) {
      chain.push(`rubberband=pitch=${pitch.toFixed(3)}`);
    }
    chain.push('aresample=44100', 'aformat=sample_fmts=fltp:channel_layouts=mono');
    const source = buffers.length > 1 ? '[cat]' : '[0:a]';
    filters.push(`${source}${chain.join(',')}[out]`);

    await run(
      config.ffmpegPath,
      [
        '-y',
        ...inputs,
        '-filter_complex',
        filters.join(';'),
        '-map',
        '[out]',
        '-c:a',
        'libmp3lame',
        '-b:a',
        '96k',
        '-ar',
        '44100',
        '-ac',
        '1',
        output,
      ],
      { timeoutMs: 180_000, maxBuffer: 8 * 1024 * 1024 },
    );
  } finally {
    await Promise.all(pieceFiles.map((file) => fs.rm(file, { force: true }))).catch(() => undefined);
  }
}

/** Chạy Edge-TTS và hủy nếu một lúc lâu không có thêm dữ liệu ghi ra file. */
async function runEdgeTts(args: string[], output: string): Promise<void> {
  const stallMs = 15_000;
  await new Promise<void>((resolve, reject) => {
    let settled = false;
    let lastSize = 0;
    let lastGrowth = Date.now();
    let stderr = '';
    let poll: NodeJS.Timeout | undefined;
    let timeout: NodeJS.Timeout | undefined;

    const child = spawn(config.edgeTtsPath, args, {
      stdio: ['ignore', 'ignore', 'pipe'],
      env: process.env,
      windowsHide: true,
    });

    const finish = (error?: Error) => {
      if (settled) return;
      settled = true;
      if (poll) clearInterval(poll);
      if (timeout) clearTimeout(timeout);
      if (error) reject(error);
      else resolve();
    };
    const abort = (message: string) => {
      try {
        child.kill('SIGKILL');
      } catch {
        // tiến trình đã thoát
      }
      finish(new ExternalError(message, { retryable: true }));
    };

    child.stderr?.on('data', (chunk: Buffer) => {
      stderr = `${stderr}${chunk.toString()}`.slice(-4000);
    });
    child.on('error', (error) => {
      finish(new ExternalError(`edge-tts thất bại: ${error.message}`, { retryable: true }));
    });
    child.on('close', (code) => {
      if (settled) return;
      if (code === 0) {
        finish();
      } else {
        finish(
          new ExternalError(
            `edge-tts thất bại (mã ${code}): ${truncate(stderr || 'không có thông tin lỗi', 500)}`,
            { retryable: true },
          ),
        );
      }
    });

    timeout = setTimeout(
      () => abort(`edge-tts quá ${Math.round(config.edgeTtsTimeoutMs / 1000)} giây.`),
      config.edgeTtsTimeoutMs,
    );
    poll = setInterval(() => {
      void fs
        .stat(output)
        .then((stat) => {
          if (stat.size > lastSize) {
            lastSize = stat.size;
            lastGrowth = Date.now();
          }
        })
        .catch(() => undefined);
      if (Date.now() - lastGrowth > stallMs) {
        abort('edge-tts không tạo thêm audio sau 15 giây.');
      }
    }, 1000);
  });
}

async function synthesizeEdgePiece(
  segment: Segment,
  pieceIndex: number,
  pieceCount: number,
  voiceInfo: ReturnType<typeof voiceDef>,
  text: string,
  rateArg: string,
  output: string,
  pitchArg: string | null,
): Promise<void> {
  const maxRetries = config.ttsFallbackEnabled
    ? Math.min(config.retryMax, EDGE_MAX_RETRIES)
    : config.retryMax;
  let lastError: unknown;
  const label = pieceCount > 1 ? `${segment.id} (mảnh ${pieceIndex + 1}/${pieceCount})` : segment.id;

  for (let attempt = 0; attempt <= maxRetries; attempt += 1) {
    try {
      await edgeLimiter(async () => {
        // Kiểm tra lại sau khi xếp hàng: các đoạn khác có thể vừa kích hoạt tạm nghỉ Edge.
        if (config.ttsFallbackEnabled && Date.now() < edgeCooldownUntil) {
          throw new EdgeSkippedError();
        }
        await runEdgeTts(
          [
            '--voice',
            voiceInfo.id,
            `--rate=${rateArg}`,
            ...(pitchArg ? [`--pitch=${pitchArg}`] : []),
            '--no-progress',
            '--text',
            text,
            '--write-media',
            output,
          ],
          output,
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
      // Edge-TTS hay bị ngắt kết nối/treo; thử lại trước khi đổi sang giọng Google.
      const waitMs = 600 + Math.floor(Math.random() * 300);
      console.warn(`[retry] Edge-TTS đoạn ${label}: lần ${attempt + 1} thất bại, chờ ${waitMs}ms`);
      await sleep(waitMs);
    }
  }
  throw lastError;
}

/** Nối các file MP3 cùng thông số của Edge-TTS, không giải mã lại để giữ chất lượng. */
async function concatEdgePieces(files: string[], output: string): Promise<void> {
  if (files.length === 1) {
    await fs.rename(files[0], output);
    return;
  }
  const listFile = `${output}.concat.txt`;
  const content = files
    .map((file) => `file '${file.replace(/'/g, "'\\''")}'`)
    .join('\n');
  await fs.writeFile(listFile, `${content}\n`, 'utf8');
  try {
    await run(
      config.ffmpegPath,
      [
        '-y',
        '-hide_banner',
        '-loglevel',
        'error',
        '-f',
        'concat',
        '-safe',
        '0',
        '-i',
        listFile,
        '-map',
        '0:a:0',
        '-c',
        'copy',
        output,
      ],
      { timeoutMs: 60_000, maxBuffer: 4 * 1024 * 1024 },
    );
  } finally {
    await fs.rm(listFile, { force: true }).catch(() => undefined);
  }
}

async function synthesizeEdgeText(
  segment: Segment,
  voice: VoiceName,
  text: string,
  rateArg: string,
  output: string,
  pitchArg: string | null,
): Promise<void> {
  const voiceInfo = voiceDef(voice);
  // Chia câu dài thành các mảnh ~170 ký tự và gọi Edge-TTS song song. Edge tổng hợp
  // gần như theo thời gian thực nên chia mảnh giúp đoạn dài không chặn cả khối audio.
  const pieces = splitForGoogleTts(text, 170);
  const stamp = `${process.pid}.${Date.now()}.${Math.random().toString(36).slice(2, 8)}`;
  const pieceFiles = pieces.map((_, index) => `${output}.${stamp}.edge-${index}.mp3`);
  try {
    const results = await Promise.allSettled(
      pieces.map((piece, index) =>
        synthesizeEdgePiece(
          segment,
          index,
          pieces.length,
          voiceInfo,
          piece,
          rateArg,
          pieceFiles[index],
          pitchArg,
        ),
      ),
    );
    const failed = results.find((result) => result.status === 'rejected');
    if (failed && failed.status === 'rejected') throw failed.reason;
    await concatEdgePieces(pieceFiles, output);
  } finally {
    await Promise.all(
      pieceFiles.map((file) => fs.rm(file, { force: true }).catch(() => undefined)),
    ).catch(() => undefined);
  }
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

export async function synthesizeSegment(
  segment: Segment,
  voice: VoiceName,
  rate: number,
  outputDir: string,
  options: { maxDurationSec?: number } = {},
): Promise<string | null> {
  const text = speechText(segment.translation || '');
  if (!text) return null;

  const def = voiceDef(voice);
  const pitch = def.pitch ?? 1;
  const fittedRate = fitSpeechRate(rate, text, options.maxDurationSec);
  const cacheKey = crypto
    .createHash('sha1')
    .update(
      JSON.stringify({
        v: TTS_CACHE_VERSION,
        voice,
        rate,
        fittedRate: Number(fittedRate.toFixed(3)),
        maxDurationSec: options.maxDurationSec ? Number(options.maxDurationSec.toFixed(2)) : null,
        text,
      }),
    )
    .digest('hex')
    .slice(0, 16);

  await ensureDir(outputDir);
  const final = path.join(outputDir, `${segment.id}-${cacheKey}.mp3`);
  if ((await fileSize(final)) > 500) return final;

  // Nếu thời gian tạm nghỉ Edge đã hết thì bắt đầu lại chuỗi lỗi, tránh lỗi cũ của
  // video trước làm video mới phải dùng giọng Google ngay từ đoạn đầu.
  if (Date.now() >= edgeCooldownUntil) {
    edgeCooldownUntil = 0;
    edgeFailureStreak = 0;
  }

  const rateArg = speechRateArg(fittedRate);
  const stamp = `${process.pid}.${Date.now()}.${Math.random().toString(36).slice(2, 6)}`;
  const edgeTmp = path.join(outputDir, `${segment.id}.${stamp}.edge.tmp.mp3`);
  const googleTmp = path.join(outputDir, `${segment.id}.${stamp}.google.tmp.mp3`);

  let edgeError: unknown = null;
  const edgeAllowed = def.engine === 'edge' && Date.now() >= edgeCooldownUntil;

  if (edgeAllowed) {
    try {
      await synthesizeEdgeText(
        segment,
        voice,
        text,
        rateArg,
        edgeTmp,
        edgePitchArg(def.base, def.pitch),
      );
      edgeFailureStreak = 0;
      edgeCooldownUntil = 0;
      edgeCooldownMs = EDGE_COOLDOWN_MIN_MS;
      await fs.rename(edgeTmp, final);
      return final;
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
    await synthesizeGoogleText(text, fittedRate, googleTmp, pitch);
    await fs.rename(googleTmp, final);
    return final;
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
