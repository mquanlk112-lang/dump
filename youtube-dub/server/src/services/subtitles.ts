import fs from 'node:fs/promises';
import { AppError } from '../utils/errors';
import { baseLanguage, cleanText, dedupeTexts, formatSrtTime, isNonSpeech } from '../utils/text';
import type { Segment } from '../types';
import type { YtdlpInfo } from './ytdlp';

export interface Cue {
  start: number;
  end: number;
  text: string;
}

export interface TrackChoice {
  code: string;
  manual: boolean;
  language: string;
}

function trackKeys(map: Record<string, unknown> | undefined): string[] {
  if (!map) return [];
  return Object.keys(map).filter(
    (key) =>
      key &&
      !key.startsWith('live_chat') &&
      !key.toLowerCase().includes('danmaku') &&
      !key.toLowerCase().includes('comments'),
  );
}

function preferTrack(keys: string[], original: string): string {
  if (!keys.length) return '';
  if (original) {
    const orig = keys.find((key) => key.toLowerCase() === `${original}-orig`);
    if (orig) return orig;
    const exact = keys.find((key) => key.toLowerCase() === original);
    if (exact) return exact;
  }
  const anyOrig = keys.find((key) => key.toLowerCase().endsWith('-orig'));
  if (anyOrig) return anyOrig;
  return keys[0];
}

export function detectOriginalLanguage(info: YtdlpInfo): string {
  const autoKeys = trackKeys(info.automatic_captions);
  const autoOrig = autoKeys.find((key) => key.toLowerCase().endsWith('-orig'));
  const rawDeclared = (info.language || '').trim();
  const declared = /^(na|none|null|unknown|und)$/i.test(rawDeclared) ? '' : baseLanguage(rawDeclared);
  if (declared) return declared;
  if (autoOrig) return baseLanguage(autoOrig);
  return '';
}

export function pickSubtitleTrack(info: YtdlpInfo): TrackChoice | null {
  const original = detectOriginalLanguage(info);
  const manualKeys = trackKeys(info.subtitles);
  const autoKeys = trackKeys(info.automatic_captions);
  const autoOrig = autoKeys.find((key) => key.toLowerCase().endsWith('-orig'));

  if (manualKeys.length) {
    const code = preferTrack(manualKeys, original);
    const language = baseLanguage(code);
    if (language === 'vi' && original && original !== 'vi') {
      if (autoOrig) {
        return { code: autoOrig, manual: false, language: baseLanguage(autoOrig) };
      }
      return null;
    }
    return { code, manual: true, language };
  }

  if (autoKeys.length) {
    const code = preferTrack(autoKeys, original);
    return { code, manual: false, language: baseLanguage(code) };
  }

  return null;
}

interface Json3Event {
  tStartMs?: number;
  dDurationMs?: number;
  segs?: Array<{ utf8?: string }>;
  aAppend?: number;
}

interface Json3File {
  events?: Json3Event[];
}

export async function parseSubtitleFile(file: string): Promise<Cue[]> {
  let raw: string;
  try {
    raw = await fs.readFile(file, 'utf8');
  } catch {
    throw new AppError('Không đọc được file phụ đề đã tải.', 500);
  }

  let data: Json3File;
  try {
    data = JSON.parse(raw) as Json3File;
  } catch {
    throw new AppError('File phụ đề không phải json3 hợp lệ.', 502);
  }

  const events = Array.isArray(data.events) ? data.events : [];
  const cues: Cue[] = [];

  for (let index = 0; index < events.length; index += 1) {
    const event = events[index];
    const startMs = Number(event.tStartMs);
    if (!Number.isFinite(startMs) || startMs < 0) continue;
    const text = cleanText((event.segs || []).map((seg) => seg.utf8 || '').join(''));
    if (!text || isNonSpeech(text)) continue;

    let durationMs = Number(event.dDurationMs);
    if (!Number.isFinite(durationMs) || durationMs <= 0) {
      const nextStart = Number(events[index + 1]?.tStartMs);
      durationMs = Number.isFinite(nextStart) && nextStart > startMs ? nextStart - startMs : 2000;
    }

    cues.push({
      start: startMs / 1000,
      end: (startMs + Math.max(200, durationMs)) / 1000,
      text,
    });
  }

  cues.sort((a, b) => a.start - b.start);
  return cues;
}

function splitLongCue(cue: Cue, maxSeconds: number): Cue[] {
  const duration = cue.end - cue.start;
  if (duration <= maxSeconds) return [cue];
  const words = cue.text.split(/\s+/).filter(Boolean);
  if (words.length < 2) return [cue];
  const partsByTime = Math.ceil(duration / maxSeconds);
  const partsByWords = Math.ceil(words.length / 2);
  const parts = Math.max(1, Math.min(partsByTime, partsByWords, 30));
  const perPart = Math.ceil(words.length / parts);
  const actualParts = Math.ceil(words.length / perPart);
  const output: Cue[] = [];
  for (let index = 0; index < actualParts; index += 1) {
    const text = words.slice(index * perPart, (index + 1) * perPart).join(' ');
    if (!text) continue;
    output.push({
      start: cue.start + (duration * index) / actualParts,
      end: cue.start + (duration * (index + 1)) / actualParts,
      text,
    });
  }
  return output;
}

export function mergeCues(inputCues: Cue[], maxSeconds = 15): Segment[] {
  const segments: Segment[] = [];
  const cues = inputCues.flatMap((cue) => splitLongCue(cue, maxSeconds));
  let current: { start: number; end: number; texts: string[] } | null = null;

  const flush = () => {
    if (!current) return;
    const text = dedupeTexts(current.texts);
    if (text && !isNonSpeech(text)) {
      segments.push({
        id: 0,
        start: Math.max(0, current.start),
        end: Math.max(current.start + 0.5, current.end),
        text,
      });
    }
    current = null;
  };

  for (const cue of cues) {
    if (!cue.text || isNonSpeech(cue.text)) continue;
    let start = Math.max(0, cue.start);
    let end = Math.max(start + 0.4, cue.end);

    if (end - start > maxSeconds) {
      end = start + maxSeconds;
    }

    if (
      current &&
      start - current.end <= 2 &&
      Math.max(current.end, end) - current.start <= maxSeconds
    ) {
      current.end = Math.max(current.end, end);
      current.texts.push(cue.text);
    } else {
      flush();
      current = { start, end, texts: [cue.text] };
    }
  }
  flush();

  segments.sort((a, b) => a.start - b.start);
  segments.forEach((segment, index) => {
    segment.id = index + 1;
  });
  return segments;
}

export function cuesToSegments(cues: Cue[]): Segment[] {
  return mergeCues(cues);
}

export function buildSrt(segments: Segment[]): string {
  const translated = segments.filter((segment) => (segment.translation || '').trim());
  return translated
    .map((segment, index) => {
      const start = formatSrtTime(segment.start);
      const end = formatSrtTime(Math.max(segment.end, segment.start + 0.5));
      return `${index + 1}\n${start} --> ${end}\n${(segment.translation || '').trim()}\n`;
    })
    .join('\n');
}
