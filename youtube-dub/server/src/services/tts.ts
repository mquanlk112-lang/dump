import fs from 'node:fs/promises';
import path from 'node:path';
import { config, VOICES, type VoiceName } from '../config';
import { AppError } from '../utils/errors';
import { ensureDir, fileSize } from '../utils/fs';
import { withRetry } from '../utils/retry';
import { run } from '../utils/exec';
import { cleanText } from '../utils/text';
import { apiLimiter } from './limiter';
import type { Segment } from '../types';

function speechText(value: string): string {
  return cleanText(
    value
      .replace(/[\u{1F000}-\u{1FAFF}\u{2600}-\u{27BF}\u{FE0F}]/gu, ' ')
      .replace(/\s+/g, ' '),
  ).slice(0, 3000);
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

  const voiceInfo = VOICES[voice];
  const percent = Math.round((rate - 1) * 100);
  const rateArg = `${percent >= 0 ? '+' : ''}${percent}%`;
  const tmp = path.join(outputDir, `${segment.id}.${process.pid}.${Date.now()}.tmp.mp3`);

  try {
    await withRetry(
      async () => {
        await apiLimiter(() =>
          run(
            config.edgeTtsPath,
            [
              '--voice',
              voiceInfo.id,
              `--rate=${rateArg}`,
              '--text',
              text,
              '--write-media',
              tmp,
            ],
            { timeoutMs: 150_000, retryable: true },
          ),
        );
        if ((await fileSize(tmp)) < 200) {
          throw new AppError('Edge-TTS trả về file rỗng.', 502);
        }
      },
      { label: `Edge-TTS đoạn ${segment.id}` },
    );
  } catch (error) {
    await fs.rm(tmp, { force: true });
    throw new AppError(
      `Tạo giọng đọc cho đoạn ${segment.id} thất bại. Edge-TTS có thể đang bị giới hạn; hãy thử lại.`,
      502,
    );
  }

  await fs.rename(tmp, final);
  return final;
}
