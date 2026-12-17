import fs from 'node:fs/promises';
import path from 'node:path';
import { config } from '../config';
import { AppError } from '../utils/errors';
import { run } from '../utils/exec';
import { ensureDir, listFiles, moveFile, removeDir, fileSize } from '../utils/fs';
import { filenameSafe } from '../utils/text';

export async function ffprobeDuration(file: string): Promise<number> {
  const { stdout } = await run(
    config.ffprobePath,
    [
      '-v',
      'error',
      '-show_entries',
      'format=duration',
      '-of',
      'default=noprint_wrappers=1:nokey=1',
      file,
    ],
    { timeoutMs: 30_000, maxBuffer: 1024 * 1024 },
  );
  const value = Number(stdout.trim());
  if (!Number.isFinite(value) || value <= 0) {
    throw new AppError('Không đọc được thời lượng file media.', 422);
  }
  return value;
}

export async function hasAudioStream(file: string): Promise<boolean> {
  try {
    const { stdout } = await run(
      config.ffprobePath,
      [
        '-v',
        'error',
        '-select_streams',
        'a',
        '-show_entries',
        'stream=codec_type',
        '-of',
        'csv=p=0',
        file,
      ],
      { timeoutMs: 30_000, maxBuffer: 1024 * 1024 },
    );
    return stdout.trim().includes('audio');
  } catch {
    return false;
  }
}

export async function normalizeAudio(input: string, output: string): Promise<void> {
  await ensureDir(path.dirname(output));
  await run(
    config.ffmpegPath,
    [
      '-y',
      '-i',
      input,
      '-vn',
      '-ac',
      '1',
      '-ar',
      '16000',
      '-c:a',
      'libmp3lame',
      '-b:a',
      '64k',
      output,
    ],
    { timeoutMs: 360 * 60_000, maxBuffer: 8 * 1024 * 1024 },
  );
}

export async function splitAudio(input: string, outDir: string, seconds: number): Promise<string[]> {
  await removeDir(outDir);
  await ensureDir(outDir);
  await run(
    config.ffmpegPath,
    [
      '-y',
      '-i',
      input,
      '-map',
      '0:a:0',
      '-f',
      'segment',
      '-segment_time',
      String(seconds),
      '-reset_timestamps',
      '1',
      '-c',
      'copy',
      path.join(outDir, 'chunk-%03d.mp3'),
    ],
    { timeoutMs: 360 * 60_000, maxBuffer: 8 * 1024 * 1024 },
  );
  const files = (await listFiles(outDir))
    .filter((file) => file.endsWith('.mp3'))
    .sort((a, b) => a.localeCompare(b));
  if (!files.length) {
    throw new AppError('Không cắt được audio thành khối.', 500);
  }
  return files;
}

export interface ChunkAudioSegment {
  segment: {
    id: number;
    start: number;
    end: number;
    translation?: string;
  };
  file: string;
}

export interface AssembleChunkOptions {
  chunkStart: number;
  chunkEnd: number;
  segments: ChunkAudioSegment[];
  output: string;
}

export async function assembleChunkAudio(options: AssembleChunkOptions): Promise<void> {
  const length = Math.max(0.5, options.chunkEnd - options.chunkStart);
  await ensureDir(path.dirname(options.output));
  const tmp = `${options.output}.${process.pid}.${Date.now()}.tmp.mp3`;

  const usable: Array<{
    file: string;
    start: number;
    end: number;
    duration: number;
  }> = [];

  for (const item of options.segments) {
    if (!item.segment.translation || !item.segment.translation.trim()) continue;
    const size = await fileSize(item.file);
    if (size < 200) continue;
    let duration = 0;
    try {
      duration = await ffprobeDuration(item.file);
    } catch {
      continue;
    }
    if (duration <= 0.05) continue;
    usable.push({
      file: item.file,
      start: Math.max(options.chunkStart, item.segment.start),
      end: Math.min(options.chunkEnd, Math.max(item.segment.end, item.segment.start + 0.5)),
      duration,
    });
  }

  if (!usable.length) {
    await run(
      config.ffmpegPath,
      [
        '-y',
        '-f',
        'lavfi',
        '-t',
        length.toFixed(3),
        '-i',
        'anullsrc=r=44100:cl=mono',
        '-c:a',
        'libmp3lame',
        '-b:a',
        '64k',
        '-ar',
        '44100',
        '-ac',
        '1',
        tmp,
      ],
      { timeoutMs: 120_000, maxBuffer: 8 * 1024 * 1024 },
    );
    await moveFile(tmp, options.output);
    return;
  }

  usable.sort((a, b) => a.start - b.start);

  // Xếp các đoạn giọng đọc thành một luồng tuần tự duy nhất: mỗi đoạn đặt đúng vị trí bắt đầu
  // bằng khoảng lặng đệm nối tiếp đoạn trước, không dùng amix theo timestamp.
  // (Đặt adelay sau atempo khiến một số bản ffmpeg mất tác dụng hẹn giờ khi amix theo PTS,
  // làm nhiều giọng chồng lên nhau ở đầu khối; concat tuần tự tránh lỗi đó.)
  const pieces: Array<
    | { kind: 'silence'; duration: number }
    | { kind: 'speech'; fileIndex: number; tempo: number; duration: number }
  > = [];
  let cursor = 0;
  usable.forEach((item, index) => {
    const delaySeconds = Math.max(0, item.start - options.chunkStart);
    const nextStart =
      index + 1 < usable.length ? usable[index + 1].start - options.chunkStart : length;
    const slotEnd = Math.min(length, Math.max(delaySeconds + 0.2, nextStart));
    const available = Math.max(0.2, slotEnd - delaySeconds);
    const tempo = Math.min(1.5, Math.max(1, item.duration / available));
    const speechDuration = Math.min(item.duration / tempo, available);
    const gap = delaySeconds - cursor;
    if (gap > 0.001) pieces.push({ kind: 'silence', duration: gap });
    pieces.push({ kind: 'speech', fileIndex: index, tempo, duration: speechDuration });
    cursor = delaySeconds + speechDuration;
  });

  const args: string[] = [
    '-y',
    '-f',
    'lavfi',
    '-i',
    'anullsrc=r=44100:cl=mono',
  ];
  for (const item of usable) {
    args.push('-i', item.file);
  }

  const filters: string[] = [];
  const silenceCount = pieces.filter((piece) => piece.kind === 'silence').length;
  if (silenceCount > 1) {
    const labels = Array.from({ length: silenceCount }, (_, i) => `[sil${i}]`).join('');
    filters.push(`[0:a]asplit=${silenceCount}${labels}`);
  }
  const pieceLabels: string[] = [];
  let silenceIndex = 0;
  pieces.forEach((piece, pieceIndex) => {
    const label = `p${pieceIndex}`;
    pieceLabels.push(`[${label}]`);
    if (piece.kind === 'silence') {
      const source = silenceCount === 1 ? '[0:a]' : `[sil${silenceIndex}]`;
      filters.push(
        `${source}atrim=0:${piece.duration.toFixed(3)},aresample=44100,aformat=sample_fmts=fltp:channel_layouts=mono[${label}]`,
      );
      silenceIndex += 1;
    } else {
      const parts: string[] = [];
      if (piece.tempo > 1.001) parts.push(`atempo=${piece.tempo.toFixed(4)}`);
      parts.push(`atrim=0:${piece.duration.toFixed(3)}`);
      parts.push('aresample=44100');
      parts.push('aformat=sample_fmts=fltp:channel_layouts=mono');
      filters.push(`[${piece.fileIndex + 1}:a]${parts.join(',')}[${label}]`);
    }
  });
  filters.push(
    `${pieceLabels.join('')}concat=n=${pieces.length}:v=0:a=1[cat]`,
    `[cat]apad,atrim=0:${length.toFixed(3)}[out]`,
  );

  args.push(
    '-filter_complex',
    filters.join(';'),
    '-map',
    '[out]',
    '-c:a',
    'libmp3lame',
    '-b:a',
    '64k',
    '-ar',
    '44100',
    '-ac',
    '1',
    tmp,
  );

  await run(config.ffmpegPath, args, {
    timeoutMs: Math.max(180_000, Math.round(length * 1500)),
    maxBuffer: 16 * 1024 * 1024,
  });
  await moveFile(tmp, options.output);
}

export async function concatMp3(files: string[], output: string): Promise<void> {
  if (!files.length) throw new AppError('Chưa có khối audio nào để ghép.', 400);
  await ensureDir(path.dirname(output));
  const listFile = `${output}.${process.pid}.list.txt`;
  const content = files
    .map((file) => `file '${file.replace(/'/g, "'\\''")}'`)
    .join('\n');
  await fs.writeFile(listFile, content, 'utf8');
  const tmp = `${output}.${process.pid}.${Date.now()}.tmp.mp3`;

  try {
    await run(
      config.ffmpegPath,
      ['-y', '-f', 'concat', '-safe', '0', '-i', listFile, '-c', 'copy', tmp],
      { timeoutMs: 15 * 60_000, maxBuffer: 8 * 1024 * 1024 },
    );
  } catch {
    await run(
      config.ffmpegPath,
      [
        '-y',
        '-f',
        'concat',
        '-safe',
        '0',
        '-i',
        listFile,
        '-c:a',
        'libmp3lame',
        '-b:a',
        '64k',
        '-ar',
        '44100',
        '-ac',
        '1',
        tmp,
      ],
      { timeoutMs: 20 * 60_000, maxBuffer: 8 * 1024 * 1024 },
    );
  } finally {
    await fs.rm(listFile, { force: true });
  }

  await moveFile(tmp, output);
}

export function contentDisposition(filename: string): string {
  const safe = filenameSafe(filename, 'download');
  return `attachment; filename="${safe}"; filename*=UTF-8''${encodeURIComponent(filename)}`;
}
