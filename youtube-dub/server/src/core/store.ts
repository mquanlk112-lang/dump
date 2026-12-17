import { config, isVoiceName, type VoiceName } from '../config';
import type {
  AnalysisMeta,
  ChunkState,
  PublicJob,
  SourceData,
  VoiceJobData,
} from '../types';
import { readJson, writeJsonAtomic } from '../utils/fs';
import {
  analysisFile,
  decodeJobId,
  encodeJobId,
  isSafeVideoId,
  jobFile,
  normalizeVoiceKey,
  sourceFile,
  voiceKeyFor,
} from '../paths';

export interface JobBundle {
  jobId: string;
  videoId: string;
  voiceKey: string;
  voice: VoiceName;
  rate: number;
  source: SourceData | null;
  analysis: AnalysisMeta | null;
  voiceJob: VoiceJobData | null;
}

export function buildChunks(
  duration: number,
  chunkSeconds: number,
  segments: Array<{ start: number; end: number }> = [],
): ChunkState[] {
  const total = Math.max(1, Math.ceil(duration / chunkSeconds));
  const starts: number[] = [0];
  let previous = 0;
  // Căn mốc khối về đầu đoạn nếu có đoạn phụ đề vắt qua mốc, để không cắt mất tiếng.
  for (let k = 1; k < total; k += 1) {
    const target = k * chunkSeconds;
    const crossing = segments.find(
      (segment) => segment.start < target && segment.end > target && segment.start > previous + 0.5,
    );
    const boundary = crossing ? crossing.start : target;
    starts.push(Math.min(Math.max(boundary, previous + 0.5), duration));
    previous = starts[starts.length - 1];
  }
  const chunks: ChunkState[] = [];
  for (let index = 0; index < total; index += 1) {
    const start = starts[index];
    const end = index + 1 < total ? starts[index + 1] : duration;
    chunks.push({ index, start, end: Math.min(duration, Math.max(start, end)), status: 'pending' });
  }
  return chunks;
}

export function parseVoiceKey(voiceKey: string): { voice: VoiceName; rate: number } | null {
  const match = /^([a-z][a-z-]*)-r(\d{2,4})(?:-v\d+)?$/.exec(voiceKey);
  if (!match) return null;
  if (!isVoiceName(match[1])) return null;
  const voice = match[1] as VoiceName;
  const rate = Number(match[2]) / 100;
  if (!Number.isFinite(rate) || rate < 0.5 || rate > 2) return null;
  return { voice, rate };
}

export async function loadSource(videoId: string): Promise<SourceData | null> {
  return readJson<SourceData>(sourceFile(videoId));
}

export async function saveSource(source: SourceData): Promise<void> {
  source.updatedAt = new Date().toISOString();
  await writeJsonAtomic(sourceFile(source.videoId), source);
}

export async function loadAnalysis(videoId: string): Promise<AnalysisMeta | null> {
  return readJson<AnalysisMeta>(analysisFile(videoId));
}

export async function saveAnalysis(meta: AnalysisMeta): Promise<void> {
  if (!meta.videoId) throw new Error('Thiếu videoId khi lưu analysis');
  meta.updatedAt = new Date().toISOString();
  await writeJsonAtomic(analysisFile(meta.videoId), meta);
}

export async function updateAnalysis(
  videoId: string,
  patch: Partial<AnalysisMeta>,
): Promise<AnalysisMeta> {
  const current = (await loadAnalysis(videoId)) || {
    status: 'analyzing' as const,
    videoId,
    createdAt: new Date().toISOString(),
    updatedAt: new Date().toISOString(),
  };
  const next: AnalysisMeta = {
    ...current,
    ...patch,
    videoId,
    createdAt: current.createdAt || new Date().toISOString(),
    updatedAt: new Date().toISOString(),
  };
  await writeJsonAtomic(analysisFile(videoId), next);
  return next;
}

export async function loadVoiceJob(
  videoId: string,
  voiceKey: string,
): Promise<VoiceJobData | null> {
  return readJson<VoiceJobData>(jobFile(videoId, voiceKey));
}

export async function saveVoiceJob(job: VoiceJobData): Promise<void> {
  job.updatedAt = new Date().toISOString();
  await writeJsonAtomic(jobFile(job.videoId, voiceKeyFor(job.voice, job.rate)), job);
}

export function makeVoiceJob(
  videoId: string,
  voice: VoiceName,
  rate: number,
  duration: number,
  segments: Array<{ start: number; end: number }> = [],
): VoiceJobData {
  const now = new Date().toISOString();
  return {
    videoId,
    voice,
    rate,
    chunkSeconds: config.chunkSeconds,
    chunks: buildChunks(duration, config.chunkSeconds, segments),
    createdAt: now,
    updatedAt: now,
  };
}

export async function getOrCreateVoiceJob(
  videoId: string,
  voice: VoiceName,
  rate: number,
  duration: number,
  segments: Array<{ start: number; end: number }> = [],
): Promise<VoiceJobData> {
  if (!isSafeVideoId(videoId)) {
    throw new Error('videoId không hợp lệ');
  }
  const key = voiceKeyFor(voice, rate);
  const existing = await loadVoiceJob(videoId, key);
  if (existing) return existing;
  const job = makeVoiceJob(videoId, voice, rate, duration, segments);
  await saveVoiceJob(job);
  return job;
}

export function jobIdFor(videoId: string, voice: VoiceName, rate: number): string {
  return encodeJobId(videoId, voiceKeyFor(voice, rate));
}

export async function loadBundle(jobId: string): Promise<JobBundle | null> {
  const decoded = decodeJobId(jobId);
  if (!decoded) return null;
  const { videoId } = decoded;
  const voiceKey = normalizeVoiceKey(decoded.voiceKey);
  if (!voiceKey) return null;
  const parsed = parseVoiceKey(voiceKey);
  if (!parsed) return null;

  const [source, analysis, voiceJob] = await Promise.all([
    loadSource(videoId),
    loadAnalysis(videoId),
    loadVoiceJob(videoId, voiceKey),
  ]);

  if (!source && !analysis && !voiceJob) return null;

  return {
    jobId: encodeJobId(videoId, voiceKey),
    videoId,
    voiceKey,
    voice: parsed.voice,
    rate: parsed.rate,
    source,
    analysis,
    voiceJob,
  };
}

export function allChunksDone(job: VoiceJobData | null): boolean {
  return Boolean(job && job.chunks.length > 0 && job.chunks.every((chunk) => chunk.status === 'done'));
}

export function publicJob(bundle: JobBundle): PublicJob {
  const { source, analysis, voiceJob } = bundle;
  const duration = source?.duration || analysis?.duration || 0;
  const chunks = voiceJob?.chunks || [];
  const done = chunks.filter((chunk) => chunk.status === 'done').length;

  let status: PublicJob['status'];
  if (source) {
    status = allChunksDone(voiceJob) ? 'done' : 'ready';
  } else if (analysis?.status === 'error') {
    status = 'error';
  } else {
    status = 'analyzing';
  }

  const updatedCandidates = [
    source?.updatedAt,
    analysis?.updatedAt,
    voiceJob?.updatedAt,
    source?.createdAt,
    analysis?.createdAt,
    voiceJob?.createdAt,
  ].filter((value): value is string => Boolean(value));
  const updatedAt = updatedCandidates.sort().at(-1) || new Date().toISOString();

  return {
    id: bundle.jobId,
    videoId: bundle.videoId,
    url: source?.url || analysis?.url,
    title: source?.title || analysis?.title || 'Video',
    description: source?.description || analysis?.description || '',
    duration,
    language: source?.language || '',
    sourceType: source?.sourceType || 'unknown',
    isUpload: Boolean(source?.upload || analysis?.upload),
    uploadKind: source?.upload?.kind || analysis?.upload?.kind,
    voice: voiceJob?.voice || bundle.voice,
    rate: voiceJob?.rate || bundle.rate,
    chunkSeconds: voiceJob?.chunkSeconds || config.chunkSeconds,
    status,
    error: !source && analysis?.status === 'error' ? analysis.error : undefined,
    analysisMessage: !source && analysis?.status === 'analyzing' ? analysis.message : undefined,
    chunks,
    segments: source?.segments || [],
    progress: { done, total: chunks.length },
    createdAt: source?.createdAt || analysis?.createdAt || new Date().toISOString(),
    updatedAt,
  };
}
