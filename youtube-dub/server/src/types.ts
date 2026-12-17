export type Voice =
  | 'female'
  | 'male'
  | 'female-google'
  | 'female-high'
  | 'female-low'
  | 'male-high'
  | 'male-low';
export type ChunkStatus = 'pending' | 'processing' | 'done' | 'error';
export type JobStatus = 'analyzing' | 'ready' | 'done' | 'error';
export type SourceType = 'subtitles' | 'auto-subtitles' | 'audio';

export interface Segment {
  id: number;
  start: number;
  end: number;
  text: string;
  translation?: string;
}

export interface ChunkState {
  index: number;
  start: number;
  end: number;
  status: ChunkStatus;
  error?: string;
}

export interface UploadInfo {
  file: string;
  kind: 'video' | 'audio';
  mime: string;
  originalName: string;
}

export interface SourceData {
  videoId: string;
  url?: string;
  title: string;
  description: string;
  duration: number;
  language: string;
  sourceType: SourceType;
  segments: Segment[];
  upload?: UploadInfo;
  createdAt: string;
  updatedAt: string;
}

export interface AnalysisMeta {
  status: 'analyzing' | 'done' | 'error';
  message?: string;
  error?: string;
  title?: string;
  description?: string;
  duration?: number;
  url?: string;
  videoId?: string;
  upload?: UploadInfo;
  createdAt: string;
  updatedAt: string;
}

export interface VoiceJobData {
  videoId: string;
  voice: Voice;
  rate: number;
  chunkSeconds: number;
  chunks: ChunkState[];
  createdAt: string;
  updatedAt: string;
}

export interface PublicJob {
  id: string;
  videoId: string;
  url?: string;
  title: string;
  description?: string;
  duration: number;
  language: string;
  sourceType: SourceType | 'unknown';
  isUpload: boolean;
  uploadKind?: 'video' | 'audio';
  voice: Voice;
  rate: number;
  chunkSeconds: number;
  status: JobStatus;
  error?: string;
  analysisMessage?: string;
  chunks: ChunkState[];
  segments: Segment[];
  progress: { done: number; total: number };
  createdAt: string;
  updatedAt: string;
}
