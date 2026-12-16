const NON_SPEECH = /^[\s[\](){}♪♫\-–—.,!?…:;"'“”‘’]*$/;

export function cleanText(value: string): string {
  return value
    .replace(/\u200b/g, '')
    .replace(/<[^>]*>/g, ' ')
    .replace(/\s+/g, ' ')
    .trim();
}

export function isNonSpeech(value: string): boolean {
  const text = cleanText(value);
  if (!text) return true;
  if (NON_SPEECH.test(text)) return true;
  const inner = text.replace(/^[\[(]/, '').replace(/[\])]$/, '').trim();
  if (text.startsWith('[') && text.endsWith(']')) {
    if (/^(music|applause|laughter|nhạc|vỗ tay|tiếng cười|âm nhạc| cheering|silence)$/i.test(inner)) {
      return true;
    }
  }
  if (text.startsWith('(') && text.endsWith(')')) {
    if (/^(music|applause|laughter|nhạc|vỗ tay|tiếng cười|âm nhạc|cheering|silence)$/i.test(inner)) {
      return true;
    }
  }
  return false;
}

export function dedupeTexts(values: string[]): string {
  const output: string[] = [];
  for (const raw of values) {
    const text = cleanText(raw);
    if (!text) continue;
    const previous = output[output.length - 1];
    if (previous) {
      if (previous === text) continue;
      if (previous.endsWith(text) && text.length > 3) continue;
      if (text.startsWith(previous) && previous.length > 12) {
        output[output.length - 1] = text;
        continue;
      }
    }
    output.push(text);
  }
  return output.join(' ').replace(/\s+/g, ' ').trim();
}

export function baseLanguage(code: string): string {
  return code.trim().toLowerCase().split(/[-_]/)[0] || '';
}

const LANGUAGE_LABELS: Record<string, string> = {
  vi: 'tiếng Việt',
  en: 'tiếng Anh',
  ja: 'tiếng Nhật',
  ko: 'tiếng Hàn',
  zh: 'tiếng Trung',
  fr: 'tiếng Pháp',
  de: 'tiếng Đức',
  es: 'tiếng Tây Ban Nha',
  pt: 'tiếng Bồ Đào Nha',
  ru: 'tiếng Nga',
  th: 'tiếng Thái',
  id: 'tiếng Indonesia',
  ms: 'tiếng Mã Lai',
  it: 'tiếng Ý',
  hi: 'tiếng Hindi',
  ar: 'tiếng Ả Rập',
  tr: 'tiếng Thổ Nhĩ Kỳ',
  nl: 'tiếng Hà Lan',
  pl: 'tiếng Ba Lan',
  sv: 'tiếng Thụy Điển',
  da: 'tiếng Đan Mạch',
  fi: 'tiếng Phần Lan',
  no: 'tiếng Na Uy',
  cs: 'tiếng Séc',
  uk: 'tiếng Ukraina',
  ro: 'tiếng Romania',
  hu: 'tiếng Hungary',
  el: 'tiếng Hy Lạp',
  he: 'tiếng Do Thái',
  fa: 'tiếng Ba Tư',
  bn: 'tiếng Bengal',
  ta: 'tiếng Tamil',
  te: 'tiếng Telugu',
  ur: 'tiếng Urdu',
  km: 'tiếng Khmer',
  lo: 'tiếng Lào',
  my: 'tiếng Miến Điện',
  fil: 'tiếng Philippines',
  tl: 'tiếng Philippines',
  sw: 'tiếng Swahili',
};

export function languageLabel(code: string): string {
  return LANGUAGE_LABELS[baseLanguage(code)] || code || 'không xác định';
}

export function truncateText(value: string, max: number): string {
  if (value.length <= max) return value;
  return `${value.slice(0, max).trimEnd()}…`;
}

export function formatSrtTime(seconds: number): string {
  const totalMs = Math.max(0, Math.round(seconds * 1000));
  const hours = Math.floor(totalMs / 3_600_000);
  const minutes = Math.floor((totalMs % 3_600_000) / 60_000);
  const secs = Math.floor((totalMs % 60_000) / 1000);
  const millis = totalMs % 1000;
  const pad = (value: number, length = 2) => String(value).padStart(length, '0');
  return `${pad(hours)}:${pad(minutes)}:${pad(secs)},${pad(millis, 3)}`;
}

export function filenameSafe(value: string, fallback = 'video'): string {
  const cleaned = value
    .normalize('NFD')
    .replace(/[\u0300-\u036f]/g, '')
    .replace(/[^A-Za-z0-9 _.-]/g, '')
    .replace(/\s+/g, ' ')
    .trim()
    .slice(0, 80);
  return cleaned || fallback;
}
