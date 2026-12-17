/** Chấm điểm khớp tiêu đề/kênh/thời lượng dùng chung cho các provider tìm kiếm. */

export function normalizeText(input: string): string {
  return input
    .normalize('NFD')
    .replace(/[\u0300-\u036f]/g, '')
    .replace(/đ/g, 'd')
    .replace(/Đ/g, 'D')
    .toLowerCase()
    .replace(/[^a-z0-9]+/g, ' ')
    .trim();
}

export function tokens(input: string): Set<string> {
  const normalized = normalizeText(input);
  if (!normalized) return new Set();
  return new Set(normalized.split(/\s+/).filter(Boolean));
}

export function dice(a: string, b: string): number {
  const ta = tokens(a);
  const tb = tokens(b);
  if (ta.size === 0 || tb.size === 0) return 0;
  if (normalizeText(a) === normalizeText(b)) return 1;
  let common = 0;
  for (const token of ta) {
    if (tb.has(token)) common += 1;
  }
  return (2 * common) / (ta.size + tb.size);
}

/**
 * Độ khớp tiêu đề có xử lý trường hợp một bên là bản rút gọn/cắt ngắn của bên kia
 * (TikTok cắt tiêu đề ở trang tác giả, YouTube thử nghiệm tiêu đề A/B...).
 */
export function titleSimilarity(a: string, b: string): number {
  const base = dice(a, b);
  const na = normalizeText(a);
  const nb = normalizeText(b);
  if (!na || !nb) return base;
  const shorter = na.length <= nb.length ? na : nb;
  const longer = na.length <= nb.length ? nb : na;
  // Bên ngắn nằm trọn trong bên dài (bỏ dấu câu ở cuối) -> gần như trùng khớp.
  const shorterCore = shorter.replace(/\s+/g, ' ').trim();
  if (shorterCore.length >= 12 && longer.includes(shorterCore)) return Math.max(base, 0.92);
  const shorterHead = shorterCore.split(' ').slice(0, 8).join(' ');
  if (shorterHead.length >= 20 && longer.startsWith(shorterHead)) return Math.max(base, 0.88);
  return base;
}

/** So tên kênh kiểu "Dre Blunt" với "DreBluntJA" vẫn khớp, thay vì bắt buộc giống từng chữ. */
export function channelSimilarity(artist: string, channel: string): number {
  if (!artist.trim() || !channel.trim()) return 0;
  const na = normalizeText(artist);
  const nb = normalizeText(channel);
  if (!na || !nb) return 0;
  if (na === nb) return 1;
  const ca = na.replace(/\s+/g, '');
  const cb = nb.replace(/\s+/g, '');
  if (ca.length >= 4 && cb.length >= 4 && (ca.includes(cb) || cb.includes(ca))) return 0.94;
  return dice(artist, channel);
}

/**
 * Tiêu đề trên MediaSession có thể kèm ngày/giờ (livestream) hoặc timestamp.
 * Bỏ phần đó trước khi tìm kiếm để không làm loãng truy vấn.
 */
export function cleanTitle(title: string): string {
  return title
    .replace(/\b20\d{2}[-/.]\d{1,2}[-/.]\d{1,2}(?:[ T]\d{1,2}:\d{2}(?::\d{2})?)?\b/g, ' ')
    .replace(/\b\d{1,2}:\d{2}(?::\d{2})?\b/g, ' ')
    .replace(/\s+/g, ' ')
    .trim();
}

export function durationTolerance(duration: number): number {
  if (duration <= 120) return 2;
  if (duration <= 600) return Math.max(3, duration * 0.02);
  if (duration <= 3600) return Math.max(10, duration * 0.025);
  // Video tổng hợp/livestream dài có thể bị cắt bớt hoặc đổi thời lượng vài phút.
  return Math.max(30, duration * 0.035);
}
