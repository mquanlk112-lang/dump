import fs from 'node:fs/promises';
import type { VoiceName } from '../config';
import type { Segment, VoiceJobData } from '../types';
import { AppError, errorMessage, truncate } from '../utils/errors';
import { ensureDir, fileSize } from '../utils/fs';
import { withVideoLock } from '../utils/retry';
import {
  chunkFile,
  decodeJobId,
  encodeJobId,
  fullAudioFile,
  isSafeVideoId,
  segmentsDir,
} from '../paths';
import { assembleChunkAudio } from '../services/audio';
import { translateSegments } from '../services/translate';
import { synthesizeSegment } from '../services/tts';
import {
  buildChunks,
  loadSource,
  loadVoiceJob,
  makeVoiceJob,
  saveSource,
  saveVoiceJob,
  parseVoiceKey,
} from './store';

const processors = new Map<string, JobProcessor>();

class JobProcessor {
  readonly jobId: string;
  readonly videoId: string;
  readonly voiceKey: string;
  readonly voice: VoiceName;
  readonly rate: number;
  job: VoiceJobData;
  private running = false;
  private kicked = false;
  private priority: number | null = null;

  constructor(
    jobId: string,
    videoId: string,
    voiceKey: string,
    voice: VoiceName,
    rate: number,
    job: VoiceJobData,
  ) {
    this.jobId = jobId;
    this.videoId = videoId;
    this.voiceKey = voiceKey;
    this.voice = voice;
    this.rate = rate;
    this.job = job;
  }

  kick(): void {
    this.kicked = true;
    if (this.running) return;
    this.running = true;
    void this.loop().finally(() => {
      this.running = false;
      if (this.kicked) {
        this.kicked = false;
        this.kick();
      }
    });
  }

  isBusy(): boolean {
    return this.running;
  }

  private pickNext(): number | null {
    if (this.priority !== null) {
      const index = this.priority;
      this.priority = null;
      const chunk = this.job.chunks[index];
      if (chunk && chunk.status === 'pending') return index;
    }
    const next = this.job.chunks.find((chunk) => chunk.status === 'pending');
    return next ? next.index : null;
  }

  private async alignPendingChunks(): Promise<void> {
    if (this.job.chunks.some((chunk) => chunk.status !== 'pending')) return;
    const source = await loadSource(this.videoId);
    if (!source) return;
    const duration = source.duration || this.job.chunks[this.job.chunks.length - 1]?.end || 0;
    if (duration <= 0) return;
    const aligned = buildChunks(duration, this.job.chunkSeconds, source.segments);
    const same =
      aligned.length === this.job.chunks.length &&
      aligned.every(
        (chunk, index) =>
          chunk.start === this.job.chunks[index].start &&
          chunk.end === this.job.chunks[index].end,
      );
    if (same) return;
    this.job.chunks = aligned;
    this.job.updatedAt = new Date().toISOString();
    await saveVoiceJob(this.job);
  }

  private async loop(): Promise<void> {
    try {
      await this.alignPendingChunks();
    } catch (error) {
      console.warn(`[dub] không căn được mốc khối: ${errorMessage(error)}`);
    }
    let consecutiveFailures = 0;
    while (true) {
      this.kicked = false;
      const index = this.pickNext();
      if (index === null) break;
      const ok = await this.processChunk(index);
      if (!ok) {
        // Một khối lỗi không nên chặn toàn bộ các khối phía sau; người dùng vẫn
        // xem được phần còn lại và có thể bấm thử lại riêng khối lỗi.
        consecutiveFailures += 1;
        if (consecutiveFailures >= 2) break;
        continue;
      }
      consecutiveFailures = 0;
    }
  }

  async setPriority(index: number): Promise<boolean> {
    const chunk = this.job.chunks[index];
    if (!chunk) return false;
    if (chunk.status !== 'pending') {
      if (chunk.status === 'error') return false;
      return true;
    }
    this.priority = index;
    this.kick();
    return true;
  }

  async retry(index: number): Promise<boolean> {
    const chunk = this.job.chunks[index];
    if (!chunk) return false;
    if (chunk.status === 'error') {
      await fs.rm(chunkFile(this.videoId, this.voiceKey, index), { force: true });
      await fs.rm(fullAudioFile(this.videoId, this.voiceKey), { force: true });
      chunk.status = 'pending';
      chunk.error = undefined;
      this.job.updatedAt = new Date().toISOString();
      await saveVoiceJob(this.job);
      this.priority = index;
      this.kick();
      return true;
    }
    if (chunk.status === 'pending') {
      this.priority = index;
      this.kick();
      return true;
    }
    return false;
  }

  private async processChunk(index: number): Promise<boolean> {
    const chunk = this.job.chunks[index];
    if (!chunk || chunk.status === 'done') return true;

    chunk.status = 'processing';
    chunk.error = undefined;
    this.job.updatedAt = new Date().toISOString();
    await saveVoiceJob(this.job);
    await fs.rm(fullAudioFile(this.videoId, this.voiceKey), { force: true });

    try {
      const initialSource = await loadSource(this.videoId);
      if (!initialSource) {
        throw new AppError('Nguồn video chưa sẵn sàng để xử lý khối.', 409);
      }

      const segmentIds = new Set(
        initialSource.segments
          .filter((segment) => segment.start >= chunk.start && segment.start < chunk.end)
          .map((segment) => segment.id),
      );

      if (segmentIds.size) {
        await withVideoLock(this.videoId, async () => {
          const source = await loadSource(this.videoId);
          if (!source) throw new AppError('Không tìm thấy nguồn video trong cache.', 409);
          const targets = source.segments.filter((segment) => segmentIds.has(segment.id));
          const missing = targets.filter((segment) => !(segment.translation || '').trim());
          if (missing.length) {
            console.log(
              `[dub] ${this.videoId} ${this.voiceKey} khối ${index}: cần dịch ${missing.length} đoạn`,
            );
            await translateSegments(source, missing, async () => {
              await saveSource(source);
            });
          }
        });
      }

      const source = await loadSource(this.videoId);
      if (!source) throw new AppError('Không tìm thấy nguồn video trong cache.', 409);

      const targets: Segment[] = source.segments
        .filter((segment) => segmentIds.has(segment.id) && (segment.translation || '').trim())
        .sort((a, b) => a.start - b.start);

      const outDir = segmentsDir(this.videoId, this.voiceKey);
      await ensureDir(outDir);

      const synthesized = await Promise.all(
        targets.map(async (segment, position) => {
          // Cho TTS biết còn bao nhiêu giây trước đoạn kế tiếp để tự tăng tốc
          // vừa đủ, tránh đọc dở dang rồi bị cắt ở cuối khối.
          const nextStart = targets[position + 1]?.start ?? chunk.end;
          const maxDurationSec = Math.max(0.4, Math.min(nextStart, chunk.end) - segment.start);
          const file = await synthesizeSegment(segment, this.voice, this.rate, outDir, {
            maxDurationSec,
          });
          return file ? { segment, file } : null;
        }),
      );

      const audioSegments = synthesized.filter(
        (item): item is { segment: Segment; file: string } => Boolean(item),
      );

      const output = chunkFile(this.videoId, this.voiceKey, index);
      await assembleChunkAudio({
        chunkStart: chunk.start,
        chunkEnd: chunk.end,
        segments: audioSegments,
        output,
      });

      if ((await fileSize(output)) < 200) {
        throw new AppError('Tạo file audio cho khối bị rỗng.', 500);
      }

      chunk.status = 'done';
      chunk.error = undefined;
      this.job.updatedAt = new Date().toISOString();
      await saveVoiceJob(this.job);
      console.log(
        `[dub] ${this.videoId} ${this.voiceKey} khối ${index + 1}/${this.job.chunks.length} xong`,
      );
      return true;
    } catch (error) {
      const message = truncate(errorMessage(error), 400) || 'Lỗi không xác định';
      chunk.status = 'error';
      chunk.error = message;
      this.job.updatedAt = new Date().toISOString();
      try {
        await saveVoiceJob(this.job);
      } catch (saveError) {
        console.error(`[dub] không lưu được trạng thái lỗi: ${errorMessage(saveError)}`);
      }
      console.error(
        `[dub] ${this.videoId} ${this.voiceKey} khối ${index} lỗi: ${message}`,
      );
      return false;
    }
  }
}

export function registerProcessor(
  jobId: string,
  videoId: string,
  voiceKey: string,
  voice: VoiceName,
  rate: number,
  job: VoiceJobData,
): JobProcessor {
  const existing = processors.get(jobId);
  if (existing) return existing;
  const processor = new JobProcessor(jobId, videoId, voiceKey, voice, rate, job);
  processors.set(jobId, processor);
  return processor;
}

export async function ensureProcessing(jobId: string, kick = true): Promise<JobProcessor | null> {
  const decoded = decodeJobId(jobId);
  if (!decoded || !isSafeVideoId(decoded.videoId)) return null;
  const parsed = parseVoiceKey(decoded.voiceKey);
  if (!parsed) return null;

  const canonicalJobId = encodeJobId(decoded.videoId, decoded.voiceKey);
  let processor = processors.get(canonicalJobId);
  let voiceJob = processor?.job || (await loadVoiceJob(decoded.videoId, decoded.voiceKey));

  if (!voiceJob) {
    const source = await loadSource(decoded.videoId);
    if (!source) return null;
    voiceJob = makeVoiceJob(
      decoded.videoId,
      parsed.voice,
      parsed.rate,
      source.duration,
      source.segments,
    );
    await saveVoiceJob(voiceJob);
  }

  if (!processor) {
    // Sau khi server khởi động lại, khối đang xử lý dở coi như chờ làm lại.
    // Các lỗi cũ kiểu "thiếu API key" / Edge-TTS bị giới hạn cũng cho chạy lại với chế độ miễn phí mới.
    let dirty = false;
    const legacyRetryable =
      /Chưa cấu hình (?:GEMINI|GROQ)_API_KEY|Edge-TTS có thể đang bị giới hạn/i;
    for (const chunk of voiceJob.chunks) {
      if (
        chunk.status === 'processing' ||
        (chunk.status === 'error' && chunk.error && legacyRetryable.test(chunk.error))
      ) {
        chunk.status = 'pending';
        chunk.error = undefined;
        dirty = true;
      }
    }
    if (dirty) await saveVoiceJob(voiceJob);
    processor = registerProcessor(
      canonicalJobId,
      decoded.videoId,
      decoded.voiceKey,
      parsed.voice,
      parsed.rate,
      voiceJob,
    );
  }

  if (kick) {
    const source = await loadSource(decoded.videoId);
    if (source) processor.kick();
  }
  return processor;
}

export function getProcessor(jobId: string): JobProcessor | null {
  const decoded = decodeJobId(jobId);
  if (!decoded) return null;
  return processors.get(encodeJobId(decoded.videoId, decoded.voiceKey)) || null;
}

export function notifySourceReady(videoId: string): void {
  for (const processor of processors.values()) {
    if (processor.videoId === videoId) processor.kick();
  }
}

export function isVideoBusy(videoId: string): boolean {
  for (const processor of processors.values()) {
    if (processor.videoId === videoId && processor.isBusy()) return true;
  }
  return false;
}

export function forgetProcessorsForVideo(videoId: string): void {
  for (const [jobId, processor] of processors) {
    if (processor.videoId === videoId && !processor.isBusy()) processors.delete(jobId);
  }
}
