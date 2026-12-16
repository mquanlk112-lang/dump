import type { PublicJob, Voice } from './types';

const BASE = '/api';

export class ApiError extends Error {
  status: number;

  constructor(message: string, status: number) {
    super(message);
    this.name = 'ApiError';
    this.status = status;
  }
}

async function request<T>(url: string, init?: RequestInit): Promise<T> {
  let response: Response;
  try {
    response = await fetch(url, init);
  } catch {
    throw new ApiError('Không kết nối được máy chủ. Hãy kiểm tra server đang chạy.', 0);
  }

  const raw = await response.text();
  let data: unknown = null;
  if (raw) {
    try {
      data = JSON.parse(raw);
    } catch {
      data = null;
    }
  }

  if (!response.ok) {
    const message =
      data && typeof data === 'object' && typeof (data as { error?: unknown }).error === 'string'
        ? (data as { error: string }).error
        : `Máy chủ trả về lỗi ${response.status}.`;
    throw new ApiError(message, response.status);
  }

  return data as T;
}

export async function createJob(input: {
  url: string;
  voice: Voice;
  rate: number;
}): Promise<PublicJob> {
  const data = await request<{ job: PublicJob }>(`${BASE}/jobs`, {
    method: 'POST',
    headers: { 'Content-Type': 'application/json' },
    body: JSON.stringify(input),
  });
  return data.job;
}

export async function uploadJob(file: File, voice: Voice, rate: number): Promise<PublicJob> {
  const form = new FormData();
  form.append('file', file);
  form.append('voice', voice);
  form.append('rate', String(rate));
  const data = await request<{ job: PublicJob }>(`${BASE}/jobs/upload`, {
    method: 'POST',
    body: form,
  });
  return data.job;
}

export async function changeVoice(
  jobId: string,
  voice: Voice,
  rate: number,
): Promise<PublicJob> {
  const data = await request<{ job: PublicJob }>(
    `${BASE}/jobs/${encodeURIComponent(jobId)}/voice`,
    {
      method: 'POST',
      headers: { 'Content-Type': 'application/json' },
      body: JSON.stringify({ voice, rate }),
    },
  );
  return data.job;
}

export async function getJob(jobId: string): Promise<PublicJob> {
  const data = await request<{ job: PublicJob }>(`${BASE}/jobs/${encodeURIComponent(jobId)}`);
  return data.job;
}

export async function requestPriority(jobId: string, index: number): Promise<void> {
  await request<{ ok: boolean }>(`${BASE}/jobs/${encodeURIComponent(jobId)}/priority`, {
    method: 'POST',
    headers: { 'Content-Type': 'application/json' },
    body: JSON.stringify({ index }),
  });
}

export async function retryChunk(jobId: string, index: number): Promise<PublicJob> {
  const data = await request<{ ok: boolean; job: PublicJob }>(
    `${BASE}/jobs/${encodeURIComponent(jobId)}/retry`,
    {
      method: 'POST',
      headers: { 'Content-Type': 'application/json' },
      body: JSON.stringify({ index }),
    },
  );
  return data.job;
}

export function chunkAudioUrl(jobId: string, index: number): string {
  return `${BASE}/jobs/${encodeURIComponent(jobId)}/chunks/${index}/audio`;
}

export function fullAudioUrl(jobId: string): string {
  return `${BASE}/jobs/${encodeURIComponent(jobId)}/audio`;
}

export function srtUrl(jobId: string): string {
  return `${BASE}/jobs/${encodeURIComponent(jobId)}/subtitles.srt`;
}

export function sourceMediaUrl(jobId: string): string {
  return `${BASE}/jobs/${encodeURIComponent(jobId)}/source-media`;
}
