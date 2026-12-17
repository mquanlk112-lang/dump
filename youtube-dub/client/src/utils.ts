import type { ChunkStatus, SourceType, Voice } from './types';

export const VOICE_LABELS: Record<Voice, string> = {
  female: 'Nữ — HoaiMy',
  male: 'Nam — NamMinh',
  'female-google': 'Nữ — Google',
  'female-high': 'Nữ cao — HoaiMy',
  'female-low': 'Nữ trầm — HoaiMy',
  'male-high': 'Nam trẻ — NamMinh',
  'male-low': 'Nam trầm — NamMinh',
};

const LANGUAGE_LABELS: Record<string, string> = {
  vi: 'Tiếng Việt',
  en: 'Tiếng Anh',
  ja: 'Tiếng Nhật',
  ko: 'Tiếng Hàn',
  zh: 'Tiếng Trung',
  fr: 'Tiếng Pháp',
  de: 'Tiếng Đức',
  es: 'Tiếng Tây Ban Nha',
  pt: 'Tiếng Bồ Đào Nha',
  ru: 'Tiếng Nga',
  th: 'Tiếng Thái',
  id: 'Tiếng Indonesia',
  ms: 'Tiếng Mã Lai',
  it: 'Tiếng Ý',
  hi: 'Tiếng Hindi',
  ar: 'Tiếng Ả Rập',
  tr: 'Tiếng Thổ Nhĩ Kỳ',
  nl: 'Tiếng Hà Lan',
  pl: 'Tiếng Ba Lan',
  sv: 'Tiếng Thụy Điển',
  da: 'Tiếng Đan Mạch',
  fi: 'Tiếng Phần Lan',
  no: 'Tiếng Na Uy',
  cs: 'Tiếng Séc',
  uk: 'Tiếng Ukraina',
  ro: 'Tiếng Romania',
  hu: 'Tiếng Hungary',
  el: 'Tiếng Hy Lạp',
  he: 'Tiếng Do Thái',
  fa: 'Tiếng Ba Tư',
  bn: 'Tiếng Bengal',
  ta: 'Tiếng Tamil',
  te: 'Tiếng Telugu',
  ur: 'Tiếng Urdu',
  km: 'Tiếng Khmer',
  lo: 'Tiếng Lào',
  my: 'Tiếng Miến Điện',
  fil: 'Tiếng Philippines',
  tl: 'Tiếng Philippines',
  sw: 'Tiếng Swahili',
};

export function baseLanguage(code: string): string {
  return (code || '').trim().toLowerCase().split(/[-_]/)[0] || '';
}

export function languageName(code: string): string {
  const base = baseLanguage(code);
  if (!base) return 'Chưa xác định';
  return LANGUAGE_LABELS[base] || base.toUpperCase();
}

export function sourceLabel(sourceType: SourceType | 'unknown'): string {
  switch (sourceType) {
    case 'subtitles':
      return 'Phụ đề thủ công';
    case 'auto-subtitles':
      return 'Phụ đề tự động';
    case 'audio':
      return 'Nhận dạng từ audio';
    default:
      return 'Đang phân tích';
  }
}

export function chunkStatusLabel(status: ChunkStatus): string {
  switch (status) {
    case 'pending':
      return 'Chờ';
    case 'processing':
      return 'Đang xử lý';
    case 'done':
      return 'Xong';
    case 'error':
      return 'Lỗi';
  }
}

export function formatTime(value: number, forceHours = false): string {
  const total = Math.max(0, Math.floor(Number.isFinite(value) ? value : 0));
  const hours = Math.floor(total / 3600);
  const minutes = Math.floor((total % 3600) / 60);
  const seconds = total % 60;
  const ss = String(seconds).padStart(2, '0');
  if (hours > 0 || forceHours) {
    return `${hours}:${String(minutes).padStart(2, '0')}:${ss}`;
  }
  return `${minutes}:${ss}`;
}

export function formatRate(rate: number): string {
  return `${rate.toFixed(2).replace(/0$/, '')}x`;
}

export function isIOS(): boolean {
  if (typeof navigator === 'undefined') return false;
  const ua = navigator.userAgent || '';
  const iPhoneLike = /iPad|iPhone|iPod/.test(ua);
  const iPadOS = navigator.platform === 'MacIntel' && navigator.maxTouchPoints > 1;
  return iPhoneLike || iPadOS;
}

export function clamp(value: number, min: number, max: number): number {
  return Math.max(min, Math.min(max, value));
}
