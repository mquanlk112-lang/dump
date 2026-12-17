import fs from 'node:fs/promises';
import path from 'node:path';
import { config } from '../config';
import { AppError } from '../utils/errors';
import { run } from '../utils/exec';
import { createLimiter } from '../utils/retry';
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

/** Tìm đoạn có tiếng nói sau khi bỏ khoảng lặng đầu/cuối (giữ lại 20ms đệm). */
async function speechBounds(
  file: string,
  duration: number,
): Promise<{ start: number; end: number }> {
  try {
    const { stderr } = await run(
      config.ffmpegPath,
      [
        '-hide_banner',
        '-i',
        file,
        '-af',
        'silencedetect=noise=-45dB:d=0.08',
        '-f',
        'null',
        '-',
      ],
      { timeoutMs: 60_000, maxBuffer: 8 * 1024 * 1024 },
    );
    const intervals: Array<{ start: number; end: number }> = [];
    const re = /silence_(start|end):\s*([0-9.]+)/g;
    let match: RegExpExecArray | null;
    let pendingStart: number | null = null;
    while ((match = re.exec(stderr))) {
      const seconds = Number(match[2]);
      if (match[1] === 'start') {
        pendingStart = seconds;
      } else if (pendingStart !== null) {
        intervals.push({ start: pendingStart, end: seconds });
        pendingStart = null;
      }
    }
    if (pendingStart !== null) intervals.push({ start: pendingStart, end: duration });

    let start = 0;
    let end = duration;
    for (const interval of intervals) {
      if (interval.start <= 0.03) start = Math.max(start, interval.end - 0.02);
      if (interval.end >= duration - 0.03) end = Math.min(end, interval.start + 0.02);
    }
    if (end - start < 0.2) return { start: 0, end: duration };
    return { start: Math.max(0, start), end: Math.min(duration, end) };
  } catch {
    return { start: 0, end: duration };
  }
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
    fileDuration: number;
    trimStart: number;
    trimEnd: number;
    duration: number;
  }> = [];

  const detectLimiter = createLimiter(3);
  const detected = await Promise.all(
    options.segments.map(async (item) => {
      if (!item.segment.translation || !item.segment.translation.trim()) return null;
      const size = await fileSize(item.file);
      if (size < 200) return null;
      let fileDuration = 0;
      try {
        fileDuration = await ffprobeDuration(item.file);
      } catch {
        return null;
      }
      if (fileDuration <= 0.05) return null;
      const bounds = await detectLimiter(() => speechBounds(item.file, fileDuration));
      return { item, fileDuration, bounds };
    }),
  );

  for (const entry of detected) {
    if (!entry) continue;
    const { item, fileDuration, bounds } = entry;
    usable.push({
      file: item.file,
      start: Math.max(options.chunkStart, item.segment.start),
      end: Math.min(options.chunkEnd, Math.max(item.segment.end, item.segment.start + 0.5)),
      fileDuration,
      trimStart: bounds.start,
      trimEnd: bounds.end,
      duration: Math.max(0.05, bounds.end - bounds.start),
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
        '96k',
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
    | {
        kind: 'speech';
        fileIndex: number;
        fileDuration: number;
        trimStart: number;
        trimEnd: number;
        tempo: number;
        duration: number;
        truncated: boolean;
      }
  > = [];
  let cursor = 0;
  // Chừa một khe rất nhỏ trước đoạn kế tiếp để không nối hai file MP3 sát nhau gây tiếng "bụp".
  const articulationGapSeconds = 0.035;
  usable.forEach((item, index) => {
    const delaySeconds = Math.max(0, item.start - options.chunkStart);
    const nextStart =
      index + 1 < usable.length ? usable[index + 1].start - options.chunkStart : length;
    const slotEnd = Math.min(
      length,
      Math.max(delaySeconds + 0.2, nextStart - articulationGapSeconds),
    );
    const available = Math.max(0.2, slotEnd - delaySeconds);
    const tempo = Math.min(2, Math.max(1, item.duration / available));
    const speechDuration = Math.min(item.duration / tempo, available);
    const truncated = item.duration / tempo > available + 0.015;
    const gap = delaySeconds - cursor;
    if (gap > 0.001) pieces.push({ kind: 'silence', duration: gap });
    pieces.push({
      kind: 'speech',
      fileIndex: index,
      fileDuration: item.fileDuration,
      trimStart: item.trimStart,
      trimEnd: item.trimEnd,
      tempo,
      duration: speechDuration,
      truncated,
    });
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
      // Bỏ khoảng lặng đầu/cuối của file TTS để atempo chỉ tác động lên phần giọng đọc,
      // không làm giọng nhanh bất thường chỉ vì file có đuôi im lặng dài.
      if (piece.trimStart > 0.001 || piece.trimEnd < piece.fileDuration - 0.001) {
        parts.push(
          `atrim=start=${piece.trimStart.toFixed(3)}:end=${piece.trimEnd.toFixed(3)}`,
        );
        parts.push('asetpts=PTS-STARTPTS');
      }
      if (piece.tempo > 1.001) parts.push(`atempo=${piece.tempo.toFixed(4)}`);
      parts.push(`atrim=0:${piece.duration.toFixed(3)}`);
      parts.push('asetpts=PTS-STARTPTS');
      // Nếu vẫn còn dài hơn khung (hiếm khi phải đọc > 2x), vuốt nhỏ cuối câu
      // thay vì cắt ngang đột ngột.
      if (piece.truncated) {
        const fade = Math.min(0.06, Math.max(0.02, piece.duration * 0.3));
        parts.push(`afade=t=out:st=${Math.max(0, piece.duration - fade).toFixed(3)}:d=${fade.toFixed(3)}`);
      }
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
    '96k',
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
        '96k',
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
