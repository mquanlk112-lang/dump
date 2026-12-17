import { config } from '../config';
import type { Segment, SourceData } from '../types';
import { AppError, ExternalError, errorMessage, truncate } from '../utils/errors';
import { withRetry } from '../utils/retry';
import { cleanText, languageLabel, truncateText } from '../utils/text';
import { apiLimiter } from './limiter';

interface GeminiPart {
  text?: string;
  thought?: boolean;
}

interface GeminiCandidate {
  content?: { parts?: GeminiPart[] };
  finishReason?: string;
}

interface GeminiResponse {
  candidates?: GeminiCandidate[];
  promptFeedback?: { blockReason?: string };
}

interface TranslationItem {
  id: number;
  text: string;
}

export type TranslateProvider = 'gemini' | 'google-free';

/** Chọn nhà cung cấp dịch: auto = có GEMINI_API_KEY thì Gemini, không có thì Google Translate miễn phí. */
export function activeTranslateProvider(): TranslateProvider {
  const raw = (config.translateProvider || 'auto').toLowerCase();
  if (raw === 'gemini') return 'gemini';
  if (raw === 'google' || raw === 'google-free' || raw === 'free') return 'google-free';
  return config.geminiApiKey ? 'gemini' : 'google-free';
}

export function translateProviderReady(): boolean {
  const provider = activeTranslateProvider();
  return provider === 'google-free' || Boolean(config.geminiApiKey);
}

const RESPONSE_SCHEMA = {
  type: 'OBJECT',
  properties: {
    items: {
      type: 'ARRAY',
      items: {
        type: 'OBJECT',
        properties: {
          id: { type: 'INTEGER' },
          text: { type: 'STRING' },
        },
        required: ['id', 'text'],
      },
    },
  },
  required: ['items'],
};

const SYSTEM_PROMPT = [
  'Bạn là biên dịch viên và chuyên gia lồng tiếng video YouTube sang tiếng Việt.',
  'Bản dịch phải tự nhiên như lời người Việt nói, giữ đúng ý, sắc thái và thuật ngữ.',
  'Câu dịch cần đủ ngắn để đọc vừa thời lượng của từng đoạn, không lan man, không thêm bình luận.',
  'Luôn trả về JSON đúng schema, đủ tất cả id được yêu cầu.',
].join(' ');

async function callGemini(prompt: string): Promise<string> {
  if (!config.geminiApiKey) {
    throw new AppError('Chưa cấu hình GEMINI_API_KEY trong .env nên không thể dịch.', 500);
  }

  const url = `https://generativelanguage.googleapis.com/v1beta/models/${encodeURIComponent(
    config.geminiModel,
  )}:generateContent`;

  const body = {
    systemInstruction: {
      parts: [{ text: SYSTEM_PROMPT }],
    },
    contents: [
      {
        role: 'user',
        parts: [{ text: prompt }],
      },
    ],
    generationConfig: {
      temperature: 0.4,
      topP: 0.95,
      maxOutputTokens: 8192,
      responseMimeType: 'application/json',
      responseSchema: RESPONSE_SCHEMA,
    },
  };

  let response: Response;
  try {
    response = await fetch(url, {
      method: 'POST',
      headers: {
        'Content-Type': 'application/json',
        'x-goog-api-key': config.geminiApiKey,
      },
      body: JSON.stringify(body),
      signal: AbortSignal.timeout(180_000),
    });
  } catch (error) {
    throw new ExternalError('Không kết nối được tới Gemini. Kiểm tra mạng rồi thử lại.', {
      retryable: true,
    });
  }

  if (!response.ok) {
    const raw = await response.text().catch(() => '');
    const retryAfter = Number(response.headers.get('retry-after'));
    const options = {
      status: response.status,
      retryable: response.status === 429 || response.status >= 500,
      retryAfterMs: Number.isFinite(retryAfter) && retryAfter > 0 ? retryAfter * 1000 : undefined,
    };

    if (response.status === 401 || response.status === 403) {
      throw new ExternalError('Gemini từ chối API key. Hãy kiểm tra GEMINI_API_KEY trong .env.', {
        ...options,
        retryable: false,
      });
    }
    if (response.status === 404) {
      throw new ExternalError(
        `Không tìm thấy model Gemini "${config.geminiModel}". Hãy kiểm tra GEMINI_MODEL trong .env.`,
        { ...options, retryable: false },
      );
    }
    throw new ExternalError(`Gemini lỗi ${response.status}: ${truncate(raw, 500)}`, options);
  }

  const data = (await response.json().catch(() => null)) as GeminiResponse | null;
  if (!data) {
    throw new ExternalError('Gemini trả về dữ liệu không hợp lệ.', { retryable: true });
  }
  if (data.promptFeedback?.blockReason) {
    throw new AppError(
      `Gemini chặn nội dung này (${data.promptFeedback.blockReason}). Hãy thử video khác.`,
      422,
    );
  }

  const candidate = data.candidates?.[0];
  const text = (candidate?.content?.parts || [])
    .filter((part) => part.text && !part.thought)
    .map((part) => part.text || '')
    .join('')
    .trim();

  if (!text) {
    throw new ExternalError(
      `Gemini không trả về nội dung${candidate?.finishReason ? ` (${candidate.finishReason})` : ''}.`,
      { retryable: true },
    );
  }
  return text;
}

function parseItems(raw: string): TranslationItem[] {
  let text = raw.trim();
  if (text.startsWith('```')) {
    text = text.replace(/^```[a-zA-Z]*\s*/, '').replace(/```$/, '').trim();
  }
  const start = text.indexOf('{');
  const end = text.lastIndexOf('}');
  if (start >= 0 && end > start) text = text.slice(start, end + 1);

  let parsed: unknown;
  try {
    parsed = JSON.parse(text);
  } catch {
    throw new Error('JSON không hợp lệ');
  }

  let items: unknown;
  if (Array.isArray(parsed)) items = parsed;
  else if (parsed && typeof parsed === 'object' && Array.isArray((parsed as { items?: unknown }).items)) {
    items = (parsed as { items: unknown[] }).items;
  } else {
    throw new Error('Thiếu mảng items');
  }

  const output: TranslationItem[] = [];
  for (const item of items as Array<Record<string, unknown>>) {
    const id = Number(item?.id);
    const value = cleanText(String(item?.text ?? ''));
    if (Number.isFinite(id) && value) output.push({ id, text: value });
  }
  if (!output.length) throw new Error('Không có bản dịch');
  return output;
}

async function translateBatch(prompt: string): Promise<Map<number, string>> {
  let lastError: unknown;
  for (let attempt = 0; attempt < 2; attempt += 1) {
    const raw = await withRetry(() => apiLimiter(() => callGemini(prompt)), {
      label: 'Gemini dịch',
    });
    try {
      const items = parseItems(raw);
      return new Map(items.map((item) => [item.id, item.text]));
    } catch (error) {
      lastError = error;
    }
  }
  console.warn(`[gemini] JSON lỗi: ${(lastError as Error)?.message || 'không rõ'}`);
  throw new AppError('Gemini trả về bản dịch không đúng định dạng JSON. Hãy thử lại.', 502);
}

function buildPrompt(
  source: SourceData,
  batch: Segment[],
  previous: Segment[],
): string {
  const context = previous.map((segment) => ({
    id: segment.id,
    text: truncateText(segment.text, 220),
    translation: truncateText(segment.translation || '', 220),
  }));

  const items = batch.map((segment) => ({
    id: segment.id,
    dur: Math.max(0.5, Math.round((segment.end - segment.start) * 10) / 10),
    text: segment.text,
  }));

  return [
    'NGỮ CẢNH VIDEO',
    `- Tiêu đề: ${truncateText(source.title, 400)}`,
    `- Mô tả: ${truncateText(source.description, 1500) || '(không có)'}`,
    `- Ngôn ngữ gốc: ${languageLabel(source.language)} (${source.language || 'không rõ'})`,
    '',
    'NHIỆM VỤ',
    'Dịch các đoạn phụ đề dưới đây sang tiếng Việt tự nhiên như lời nói, giữ đúng ý và cảm xúc.',
    'Mỗi đoạn có "dur" là số giây sẽ đọc khi lồng tiếng. Hãy viết câu đủ ngắn để đọc vừa khoảng thời gian đó (khoảng 3 từ mỗi giây), không lan man.',
    'Giữ nguyên tên riêng và thuật ngữ khi phù hợp; không thêm chú thích, không đánh số, không giải thích.',
    'Bản dịch phải nối mạch tự nhiên với các đoạn trước.',
    '',
    'CÁC ĐOẠN TRƯỚC (chỉ để tham khảo, KHÔNG dịch lại):',
    JSON.stringify(context),
    '',
    'CÁC ĐOẠN CẦN DỊCH:',
    JSON.stringify(items),
    '',
    'Trả về đúng JSON dạng {"items":[{"id":1,"text":"..."}]} cho tất cả id ở trên, không thiếu id nào.',
  ].join('\n');
}

function decodeHtmlEntities(input: string): string {
  return input
    .replace(/&quot;/g, '"')
    .replace(/&#0*39;|&#x0*27;|&apos;/gi, "'")
    .replace(/&lt;/g, '<')
    .replace(/&gt;/g, '>')
    .replace(/&nbsp;/g, ' ')
    .replace(/&#(\d+);/g, (_m, code) => String.fromCodePoint(Number(code)))
    .replace(/&#x([0-9a-f]+);/gi, (_m, code) => String.fromCodePoint(parseInt(code, 16)))
    .replace(/&amp;/g, '&');
}

function extractGoogleText(item: unknown): string {
  if (typeof item === 'string') return item;
  if (Array.isArray(item)) {
    for (const part of item) {
      if (typeof part === 'string') return part;
      if (Array.isArray(part) && typeof part[0] === 'string') return part[0];
    }
    return '';
  }
  if (item && typeof item === 'object') {
    const value = (item as { translatedText?: unknown }).translatedText;
    if (typeof value === 'string') return value;
  }
  return '';
}

async function callGoogleTranslate(texts: string[]): Promise<string[]> {
  const url = 'https://clients5.google.com/translate_a/t?client=dict-chrome-ex&sl=auto&tl=vi';
  const body = new URLSearchParams();
  for (const text of texts) body.append('q', text);

  let response: Response;
  try {
    response = await fetch(url, {
      method: 'POST',
      headers: {
        'Content-Type': 'application/x-www-form-urlencoded; charset=UTF-8',
        'User-Agent':
          'Mozilla/5.0 (Linux; Android 13) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/126.0 Mobile Safari/537.36',
      },
      body: body.toString(),
      signal: AbortSignal.timeout(60_000),
    });
  } catch {
    throw new ExternalError('Không kết nối được Google Translate miễn phí. Kiểm tra mạng rồi thử lại.', {
      retryable: true,
    });
  }

  if (!response.ok) {
    const raw = await response.text().catch(() => '');
    const retryAfter = Number(response.headers.get('retry-after'));
    const options = {
      status: response.status,
      retryable: response.status === 429 || response.status >= 500,
      retryAfterMs: Number.isFinite(retryAfter) && retryAfter > 0 ? retryAfter * 1000 : undefined,
    };
    throw new ExternalError(
      `Google Translate lỗi ${response.status}: ${truncate(raw, 300) || 'không rõ'}`,
      options,
    );
  }

  let data: unknown;
  try {
    data = await response.json();
  } catch {
    throw new ExternalError('Google Translate trả về dữ liệu không hợp lệ.', {
      retryable: true,
    });
  }

  if (!Array.isArray(data)) {
    throw new ExternalError('Google Translate trả về dữ liệu không đúng định dạng.', {
      retryable: true,
    });
  }

  // Với 1 câu, API có thể trả [[bản dịch, ngôn ngữ]]; với nhiều câu trả [bản dịch, ngôn ngữ] cho từng câu.
  const rows: unknown[] =
    data.length === 1 && Array.isArray(data[0]) && texts.length > 1
      ? (data[0] as unknown[])
      : data;
  if (rows.length !== texts.length) {
    throw new ExternalError('Google Translate trả thiếu bản dịch.', { retryable: true });
  }

  return rows.map((item) => decodeHtmlEntities(extractGoogleText(item)));
}

async function translateGoogleBatch(batch: Segment[]): Promise<Map<number, string>> {
  const output = new Map<number, string>();
  const groups: Segment[][] = [];
  let current: Segment[] = [];
  let chars = 0;

  for (const segment of batch) {
    const length = segment.text.length;
    // Endpoint miễn phí của Google giới hạn kích thước body khá thấp: gửi nhóm nhỏ để ổn định.
    if (current.length && (current.length >= 8 || chars + length > 2400)) {
      groups.push(current);
      current = [];
      chars = 0;
    }
    current.push(segment);
    chars += length;
  }
  if (current.length) groups.push(current);

  await Promise.all(
    groups.map(async (group) => {
      const texts = group.map((segment) => segment.text.replace(/>>\s*/g, ' ').trim());
      try {
        const translated = await withRetry(
          () => apiLimiter(() => callGoogleTranslate(texts)),
          { max: Math.min(config.retryMax, 3), label: 'Google Translate' },
        );
        group.forEach((segment, index) => {
          const value = cleanText(translated[index] || '');
          if (value) output.set(segment.id, value);
        });
      } catch (groupError) {
        // Nếu cả nhóm bị ngắt kết nối (câu quá dài/ký tự lạ), thử lại từng câu riêng (song song).
        console.warn(
          `[google] dịch nhóm ${group.length} câu lỗi, thử từng câu: ${truncate(
            errorMessage(groupError),
            180,
          )}`,
        );
        await Promise.all(
          group.map(async (segment) => {
            const sourceText = segment.text.replace(/>>\s*/g, ' ').trim();
            const translated = await withRetry(
              () => apiLimiter(() => callGoogleTranslate([sourceText])),
              {
                max: Math.min(config.retryMax, 3),
                label: `Google Translate đoạn ${segment.id}`,
              },
            );
            const value = cleanText(translated[0] || '');
            if (value) output.set(segment.id, value);
          }),
        );
      }
    }),
  );
  return output;
}

export async function translateSegments(
  source: SourceData,
  targets: Segment[],
  onUpdate: () => Promise<void>,
): Promise<void> {
  const pending = targets.filter((segment) => !(segment.translation || '').trim());
  if (!pending.length) return;

  const provider = activeTranslateProvider();
  if (provider === 'gemini' && !config.geminiApiKey) {
    throw new AppError(
      'Đang đặt TRANSLATE_PROVIDER=gemini nhưng chưa có GEMINI_API_KEY trong .env. Hãy xoá/đổi thành auto để dùng Google Translate miễn phí.',
      500,
    );
  }

  const batchSize = 40;
  let translated = 0;

  for (let offset = 0; offset < pending.length; offset += batchSize) {
    let batch = pending.slice(offset, offset + batchSize);

    for (let round = 0; round < 2 && batch.length; round += 1) {
      const firstId = batch[0].id;
      let items: Map<number, string>;
      if (provider === 'gemini') {
        const previous = source.segments
          .filter(
            (segment) =>
              segment.id < firstId &&
              (segment.translation || '').trim().length > 0 &&
              segment.id >= firstId - 12,
          )
          .slice(-3);
        const prompt = buildPrompt(source, batch, previous);
        items = await translateBatch(prompt);
      } else {
        items = await translateGoogleBatch(batch);
      }
      const missing: Segment[] = [];

      for (const segment of batch) {
        const translation = items.get(segment.id);
        if (translation) {
          segment.translation = translation;
          translated += 1;
        } else {
          missing.push(segment);
        }
      }

      if (translated > 0) {
        source.updatedAt = new Date().toISOString();
        await onUpdate();
      }

      batch = missing;
      if (batch.length && round === 0) {
        console.warn(
          `[${provider === 'gemini' ? 'gemini' : 'google'}] thiếu ${batch.length} id, thử dịch lại riêng các đoạn thiếu`,
        );
      }
    }

    if (batch.length) {
      throw new AppError(
        provider === 'gemini'
          ? `Gemini không trả đủ bản dịch cho ${batch.length} đoạn. Hãy thử lại khối này.`
          : `Google Translate không trả đủ bản dịch cho ${batch.length} đoạn. Hãy thử lại khối này.`,
        502,
      );
    }
  }

  console.log(`[dich] đã dịch ${translated} đoạn (${provider})`);
}
