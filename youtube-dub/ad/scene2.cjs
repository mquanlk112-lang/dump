'use strict';
const L = require('./lib.cjs');
const { W, H, B1, B2, COL, txt, txtC, gradText, drawPill, drawBackdrop, drawHeader, drawWave, rr, fillRR, circle, tri, measure, fitSize, fadeIn, inv, clamp, lerp, easeOutBack, easeOutQuint, easeOutCubic, easeInOutCubic, rgba, pop, pulse, drawSpinner, drawCheck, drawChevron, drawUploadIcon, drawDownloadIcon, icon, shadowFn } = L;
const { drawLondonScene } = require('./art.cjs');

function drawAppSidebar(ctx) {
  ctx.save();
  ctx.fillStyle = COL.panel; ctx.fillRect(0, 0, 252, 988);
  L.drawBrand(ctx, 22 + 20, 22 + 20, 42, 1, false);
  txt(ctx, 'Lồng tiếng video', 74, 40, { size: 18.6, fam: 'BVP-B', color: COL.sidebarText });
  txt(ctx, 'Nghe tiếng Việt', 74, 63, { size: 13.5, fam: 'BVP-M', color: COL.sidebarMuted });
  ctx.fillStyle = 'rgba(255,255,255,.08)'; ctx.fillRect(16, 90, 220, 1);
  txt(ctx, 'BẢNG ĐIỀU KHIỂN', 22, 116, { size: 12, fam: 'BVP-B', color: '#7d8490', ls: 1.5 });
  const navs = [['Lồng tiếng video', 'play', true], ['Đang xử lý', 'list', false], ['Cách hoạt động', 'help', false]];
  navs.forEach((n, i) => {
    const yy = 128 + i * 38;
    if (n[2]) { rr(ctx, 12, yy, 228, 34, 10); ctx.fillStyle = 'rgba(88,101,242,.26)'; ctx.fill(); }
    rr(ctx, 22, yy + 5, 24, 24, 8); ctx.fillStyle = n[2] ? '#5865f2' : 'rgba(255,255,255,.07)'; ctx.fill();
    if (n[1] === 'play') { tri(ctx, 35, yy + 17, 5.2, '#fff'); }
    else if (n[1] === 'list') { ctx.save(); ctx.strokeStyle = '#b7bdc7'; ctx.lineWidth = 2.3; ctx.lineCap = 'round'; [-5, 0, 5].forEach((dy, j) => { ctx.beginPath(); ctx.moveTo(31, yy + 17 + dy); ctx.lineTo(31 + (j === 0 ? 8 : 6), yy + 17 + dy); ctx.stroke(); }); ctx.restore(); }
    else txtC(ctx, '?', 34, yy + 17, { size: 16, fam: 'BVP-B', color: '#b7bdc7' });
    txt(ctx, n[0], 56, yy + 18, { size: 18, fam: 'BVP-SB', color: n[2] ? '#fff' : '#b7bdc7', baseline: 'middle' });
  });
  txt(ctx, 'GIỌNG ĐỌC', 22, 266, { size: 12, fam: 'BVP-B', color: '#7d8490', ls: 1.5 });
  const voiceLabels = ['Nữ — HoaiMy', 'Nam — NamMinh', 'Nữ — Google', 'Nữ cao — HoaiMy', 'Nữ trầm — HoaiMy', 'Nam trẻ — NamMinh', 'Nam trầm — NamMinh'];
  const dots = ['#5865f2', '#0866ff', '#22d3ee', '#ec4899', '#818cf8', '#f59e0b', '#38bdf8'];
  voiceLabels.forEach((v, i) => {
    const yy = 290 + i * 30.5;
    circle(ctx, 28, yy - 5, 4, dots[i]);
    txt(ctx, v, 42, yy, { size: 16.5, fam: 'BVP-M', color: '#aeb4be' });
  });
  rr(ctx, 14, 694, 224, 212, 18); ctx.fillStyle = '#1e2128'; ctx.fill(); ctx.strokeStyle = 'rgba(255,255,255,.08)'; ctx.lineWidth = 1.5; ctx.stroke();
  rr(ctx, 28, 710, 152, 30, 15); ctx.fillStyle = 'rgba(88,101,242,.33)'; ctx.fill();
  txtC(ctx, 'Miễn phí 100%', 104, 726, { size: 15, fam: 'BVP-B', color: '#C7D2FE' });
  txt(ctx, 'Không cần API key', 28, 778, { size: 21, fam: 'BVP-B', color: '#fff' });
  ['Google Translate +', 'Whisper cục bộ.', 'Edge-TTS ưu tiên,', 'Google TTS dự phòng.'].forEach((l, i) => txt(ctx, l, 28, 805 + i * 21, { size: 15, fam: 'BVP-M', color: '#aab0ba' }));
  txt(ctx, 'yt-dlp · ffmpeg · Edge-TTS', 20, 942, { size: 12.2, fam: 'BVP-M', color: '#6e7681' });
  txt(ctx, 'chạy trên máy của bạn', 20, 963, { size: 12.6, fam: 'BVP-M', color: '#6e7681' });
  ctx.restore();
}

function drawTopbar(ctx, t) {
  ctx.save();
  ctx.fillStyle = '#ffffff'; ctx.fillRect(252, 0, 700, 88);
  ctx.fillStyle = '#dfe3e8'; ctx.fillRect(252, 88, 700, 1.5);
  txt(ctx, 'BẢNG ĐIỀU KHIỂN', 276, 29, { size: 12.5, fam: 'BVP-B', color: COL.blue, ls: 1.6 });
  txt(ctx, 'Dán link, nghe tiếng Việt', 274, 68, { size: 34, fam: 'BVP-X', color: COL.text });
  // pill
  const pw = 126, px = 810, py = 26;
  rr(ctx, px, py, pw, 36, 18); ctx.fillStyle = '#e6f4ea'; ctx.fill();
  circle(ctx, px + 20, py + 18, 5, '#1f7a3d');
  txtC(ctx, 'Sẵn sàng', px + 70, py + 18, { size: 18, fam: 'BVP-B', color: '#1f7a3d' });
  ctx.restore();
}

function getUrlState(t) {
  const spans = [
    [6.18, 7.08, 0, 'youtube.com/watch?v=london-trip', 'youtube-red'],
    [7.14, 7.86, 1, 'tiktok.com/@travel/video/771...', 'tiktok-black'],
    [8.02, 8.66, 2, 'fb.watch/london-trip', 'facebook-blue'],
    [8.88, 9.48, 0, 'youtube.com/watch?v=london-trip', 'youtube-red'],
  ];
  if (t < 6.10) return { placeholder: true, focus: -1, icon: null, typed: '', typing: false, full: '' };
  const act = spans.find((s) => t >= s[0] - 0.06 && t <= s[1] + 0.05);
  if (act) {
    const p = clamp((t - act[0]) / (act[1] - act[0]));
    const n = Math.min(act[3].length, Math.floor(p * act[3].length + (t >= act[1] - 0.012 ? 1 : 0)));
    return { placeholder: false, focus: act[2], icon: act[4], typed: act[3].slice(0, Math.max(0, n)), typing: t < act[1], full: act[3] };
  }
  let prev = null; for (const s of spans) if (t >= s[0]) prev = s;
  if (!prev) return { placeholder: true, focus: 0, icon: null, typed: '', typing: false, full: '' };
  return { placeholder: false, focus: prev[2], icon: prev[4], typed: prev[3], typing: false, full: prev[3] };
}

function drawVoiceSelect(ctx, x, y, w, h, label, value) {
  txt(ctx, label, x, y - 8, { size: 14, fam: 'BVP-B', color: COL.muted });
  rr(ctx, x, y, w, h, 12); ctx.fillStyle = '#f5f6f8'; ctx.fill(); ctx.strokeStyle = '#dfe3e8'; ctx.lineWidth = 1.5; ctx.stroke();
  txt(ctx, value, x + 14, y + h / 2 + 1, { size: 19, fam: 'BVP-SB', color: COL.text, baseline: 'middle' });
  drawChevron(ctx, x + w - 18, y + h / 2, 11, COL.muted, 2.2, 'down');
}

function drawSearchCard(ctx, t, us) {
  const x = 270, y = 104, w = 658, h = 184;
  shadowFn(ctx, 18, 'rgba(15,23,42,.08)', 6, () => { rr(ctx, x, y, w, h, 22); ctx.fillStyle = '#fff'; ctx.fill(); });
  // input
  const ix = 288, iy = 124, iw = 498, ih = 68;
  rr(ctx, ix, iy, iw, ih, 16); ctx.fillStyle = '#fff'; ctx.fill();
  ctx.strokeStyle = (us.typing || (us.focus >= 0 && t < 10.5)) ? 'rgba(8,102,255,.55)' : '#dfe3e8'; ctx.lineWidth = 1.8; ctx.stroke();
  const cy = iy + ih / 2;
  if (us.placeholder) {
    // link glyph
    ctx.save(); ctx.strokeStyle = '#9aa3b2'; ctx.lineWidth = 2.4; ctx.lineCap = 'round';
    ctx.beginPath(); ctx.arc(ix + 26, cy, 8, 0.6, Math.PI * 1.6); ctx.stroke(); ctx.beginPath(); ctx.arc(ix + 36, cy, 8, Math.PI * 1.6, Math.PI * 2.6); ctx.stroke();
    ctx.beginPath(); ctx.moveTo(ix + 27, cy + 5); ctx.lineTo(ix + 35, cy - 5); ctx.stroke(); ctx.restore();
    txt(ctx, 'Dán link YouTube, TikTok, Facebook…', ix + 52, cy + 1, { size: 21, fam: 'BVP-M', color: COL.subtle, baseline: 'middle' });
  } else {
    icon(ctx, us.icon, ix + 26, cy, 24);
    txt(ctx, us.typed, ix + 48, cy + 1, { size: 21, fam: 'BVP-M', color: COL.text, baseline: 'middle' });
    if (t < 10.5) {
      const tw = measure(ctx, us.typed, 21, 'BVP-M');
      const showCur = us.typing || Math.floor(t * 2.6) % 2 === 0;
      if (showCur) { ctx.fillStyle = COL.blue; ctx.fillRect(ix + 50 + tw, cy - 15, 2.2, 30); }
    }
  }
  // button
  const bcx = 856, bcy = 158;
  const press = pulse(t, 10.10, 10.36);
  ctx.save(); ctx.translate(bcx, bcy); ctx.scale(1 - 0.075 * press, 1 - 0.075 * press);
  shadowFn(ctx, 14, 'rgba(8,102,255,.35)', 6, () => { rr(ctx, -58, -34, 116, 68, 16); ctx.fillStyle = press > 0.05 ? COL.blueDark : COL.blue; ctx.fill(); });
  txtC(ctx, 'Dịch', 0, 2, { size: 28, fam: 'BVP-B', color: '#fff' });
  ctx.restore();
  const rip = inv(t, 10.16, 10.56);
  if (rip > 0 && rip < 1) { ctx.save(); ctx.globalAlpha = (1 - rip) * 0.8; ctx.strokeStyle = '#7db3ff'; ctx.lineWidth = 4; ctx.beginPath(); ctx.arc(bcx, bcy, 44 + rip * 42, 0, Math.PI * 2); ctx.stroke(); ctx.restore(); }
  // controls
  drawVoiceSelect(ctx, 288, 222, 222, 44, 'Giọng đọc', 'Nữ — HoaiMy');
  drawVoiceSelect(ctx, 522, 222, 122, 44, 'Tốc độ đọc', '1.0x');
  txt(ctx, 'Link lỗi / video riêng tư?', 658, 214, { size: 14, fam: 'BVP-B', color: COL.muted });
  rr(ctx, 658, 222, 270, 44, 12); ctx.fillStyle = '#fff'; ctx.fill(); ctx.strokeStyle = '#c9ced6'; ctx.lineWidth = 1.6; ctx.stroke();
  drawUploadIcon(ctx, 678, 243, 20, COL.text, 2.3);
  txt(ctx, 'Tải file lên', 697, 245, { size: 19, fam: 'BVP-SB', color: COL.text });
}

const PLATFORMS = [
  { key: 'youtube', title: 'YouTube', sub: 'Video ngắn & video dài', icon: 'youtube-red', tint: '#fff2f4' },
  { key: 'tiktok', title: 'TikTok', sub: 'Tự nhận diện video', icon: 'tiktok-black', tint: '#f3f4f6' },
  { key: 'facebook', title: 'Facebook', sub: 'Video, reel, watch', icon: 'facebook-blue', tint: '#eef5ff' },
  { key: 'other', title: 'File / trang khác', sub: 'MP3, MP4, mọi link khác', icon: null, tint: '#eef8ff' },
];

function drawIdleCard(ctx, t, focus) {
  const a = 1 - inv(t, 10.50, 10.74);
  if (a <= 0) return;
  ctx.save(); ctx.globalAlpha = a;
  const cardIn = fadeIn(t, 6.02, 0.4);
  ctx.translate(0, (1 - cardIn) * 18);
  shadowFn(ctx, 18, 'rgba(15,23,42,.08)', 6, () => { rr(ctx, 270, 304, 658, 666, 24); ctx.fillStyle = '#fff'; ctx.fill(); });
  txt(ctx, 'Hỗ trợ mọi nền tảng', 294, 348, { size: 29, fam: 'BVP-X', color: COL.text });
  txt(ctx, 'Dán link hoặc tải file — yt-dlp lo phần còn lại', 294, 378, { size: 18, fam: 'BVP-M', color: COL.muted });
  const tileW = 300, tileH = 150;
  PLATFORMS.forEach((p, i) => {
    const col = i % 2, row = Math.floor(i / 2);
    const x = 294 + col * (tileW + 14), y = 400 + row * (tileH + 16);
    const active = i === focus;
    const enter = pop(t, 6.06 + i * 0.05, 0.4, 1.3);
    const sc = (0.94 + 0.06 * clamp(enter, 0, 1)) * (active ? 1.022 : 1);
    ctx.save(); ctx.translate(x + tileW / 2, y + tileH / 2); ctx.scale(sc, sc); ctx.translate(-(x + tileW / 2), -(y + tileH / 2));
    ctx.save();
    if (active) { ctx.shadowColor = 'rgba(8,102,255,.4)'; ctx.shadowBlur = 20; ctx.shadowOffsetY = 6; }
    rr(ctx, x, y, tileW, tileH, 20); ctx.fillStyle = active ? '#f4f9ff' : '#f7f8fa'; ctx.fill(); ctx.restore();
    rr(ctx, x, y, tileW, tileH, 20); ctx.strokeStyle = active ? COL.blue : '#e3e7ec'; ctx.lineWidth = active ? 3 : 1.6; ctx.stroke();
    // icon tile
    rr(ctx, x + 18, y + 22, 60, 60, 16); ctx.fillStyle = active ? '#fff' : '#fff'; ctx.fill(); ctx.strokeStyle = '#e6e9ee'; ctx.lineWidth = 1.3; ctx.stroke();
    if (p.icon) icon(ctx, p.icon, x + 48, y + 52, 34);
    else { drawUploadIcon(ctx, x + 48, y + 50, 28, COL.blue, 2.8); }
    txt(ctx, p.title, x + 92, y + 55, { size: 24, fam: 'BVP-X', color: COL.text });
    txt(ctx, p.sub, x + 92, y + 84, { size: 16, fam: 'BVP-M', color: COL.muted, maxWidth: tileW - 108 });
    if (active) drawCheck(ctx, x + tileW - 22, y + 22, 13, COL.blue, '#fff', 1, 2.6);
    // progress chip on active tile
    if (active) {
      const pulseW = 40 + 10 * Math.sin(t * 6);
      rr(ctx, x + 18, y + tileH - 32, 108, 20, 10); ctx.fillStyle = 'rgba(8,102,255,.1)'; ctx.fill();
      txtC(ctx, i === 3 ? 'Đang tải lên…' : 'Đang xử lý…', x + 72, y + tileH - 22, { size: 13.5, fam: 'BVP-B', color: COL.blueDark });
    }
    ctx.restore();
  });
  // flow strip
  rr(ctx, 294, 748, 610, 66, 18); ctx.fillStyle = '#eef5ff'; ctx.fill(); ctx.strokeStyle = '#cfe2ff'; ctx.lineWidth = 1.6; ctx.stroke();
  txtC(ctx, 'Dán link  →  AI lồng tiếng  →  Nghe & tải MP3, SRT', 599, 781, { size: 21, fam: 'BVP-B', color: COL.blueDark });
  // mini chips
  const labels = ['Không cần API key', '7 giọng đọc', 'Không giới hạn thời lượng'];
  const pad = 16, gap = 10; let total = 0; const ws = labels.map((s) => { const w = measure(ctx, s, 17.5, 'BVP-SB') + pad * 2; total += w; return w; }); total += gap * 2;
  let cx = 599 - total / 2;
  labels.forEach((s, i) => {
    rr(ctx, cx, 836, ws[i], 40, 20); ctx.fillStyle = '#f5f6f8'; ctx.fill(); ctx.strokeStyle = '#dfe3e8'; ctx.lineWidth = 1.4; ctx.stroke();
    txtC(ctx, s, cx + ws[i] / 2, 856, { size: 17.5, fam: 'BVP-SB', color: '#4b5563' });
    cx += ws[i] + gap;
  });
  txtC(ctx, 'Video dài được xử lý theo từng khối ~5 phút.', 599, 922, { size: 18, fam: 'BVP-M', color: COL.muted });
  ctx.restore();
}

function drawJobView(ctx, t) {
  const p = inv(t, 10.56, 10.96);
  if (p <= 0) return;
  const e = easeOutQuint(p);
  const s1 = 11.28, s2 = 12.38, s3 = 13.58, doneAt = 13.62;
  const done = t >= doneAt;
  ctx.save(); ctx.globalAlpha = Math.min(1, p * 1.5); ctx.translate(0, (1 - e) * 24);

  // header card
  shadowFn(ctx, 16, 'rgba(15,23,42,.07)', 5, () => { rr(ctx, 270, 304, 658, 80, 20); ctx.fillStyle = '#fff'; ctx.fill(); });
  txt(ctx, 'A Day in London — Travel Vlog', 290, 345, { size: 24, fam: 'BVP-X', color: COL.text });
  const stLabel = done ? 'Hoàn tất' : 'Đang lồng tiếng';
  const stW = measure(ctx, stLabel, 16.5, 'BVP-B');
  const pillW = stW + 48, pillX = 912 - pillW, pillY = 316;
  rr(ctx, pillX, pillY, pillW, 34, 17); ctx.fillStyle = done ? '#e6f4ea' : '#fff4e0'; ctx.fill();
  circle(ctx, pillX + 19, pillY + 17, 5, done ? '#1f7a3d' : '#d97706');
  txtC(ctx, stLabel, pillX + 19 + (pillW - 19) / 2 - 2, pillY + 17, { size: 16.5, fam: 'BVP-B', color: done ? '#1f7a3d' : '#a15c00' });
  txt(ctx, 'Tiếng Anh  ·  Phụ đề gốc  ·  00:12:48  ·  Nữ — HoaiMy  ·  1.0x', 290, 370, { size: 16, fam: 'BVP-M', color: COL.muted });

  // player card
  shadowFn(ctx, 18, 'rgba(15,23,42,.08)', 6, () => { rr(ctx, 270, 398, 658, 256, 22); ctx.fillStyle = '#fff'; ctx.fill(); });
  ctx.save(); rr(ctx, 286, 414, 626, 174, 16); ctx.clip(); drawLondonScene(ctx, 286, 414, 626, 174, t); ctx.restore();
  rr(ctx, 286, 414, 626, 174, 16); ctx.strokeStyle = 'rgba(255,255,255,.1)'; ctx.lineWidth = 1.5; ctx.stroke();
  // top-left chip
  const chipText = done ? 'BẢN LỒNG TIẾNG' : 'ĐANG XỬ LÝ';
  const cw = measure(ctx, chipText, 16, 'BVP-B') + 42;
  rr(ctx, 298, 426, cw, 30, 15); ctx.fillStyle = 'rgba(8,14,30,.72)'; ctx.fill();
  circle(ctx, 314, 441, 5, done ? '#34D399' : '#FBBF24');
  txtC(ctx, chipText, 298 + 28 + (cw - 42) / 2, 441, { size: 16, fam: 'BVP-B', color: '#fff', ls: 0.4 });
  txt(ctx, '12:48', 898, 445, { size: 17, fam: 'BVP-SB', color: '#fff', align: 'right', stroke: 'rgba(8,14,30,.85)', strokeW: 5 });
  // subtitle
  const subVi = t >= s2;
  const subTxt = subVi ? 'Không thể tin nổi là chúng ta đã đến London!' : "I can't believe we're in London!";
  txt(ctx, subTxt, 599, 562, { size: 25, fam: 'BVP-B', color: subVi ? '#FFF6C9' : '#fff', align: 'center', stroke: 'rgba(8,12,26,.92)', strokeW: 7 });
  // controls row
  circle(ctx, 309, 626, 18, COL.blue); tri(ctx, 311, 626, 7.5, '#fff');
  txt(ctx, '0:42 / 12:48', 336, 632, { size: 15.5, fam: 'BVP-M', color: COL.muted });
  rr(ctx, 458, 623, 380, 6, 3); ctx.fillStyle = '#e4e7ec'; ctx.fill();
  rr(ctx, 458, 623, 380 * 0.38, 6, 3); ctx.fillStyle = COL.blue; ctx.fill();
  circle(ctx, 458 + 380 * 0.38, 626, 7, COL.blue);
  drawWave(ctx, 860, 626, 44, 24, 6, t, t >= s3 ? COL.blue : '#b8c0cc', { speed: 6, amp: 0.9, minH: 4 });

  // process card
  shadowFn(ctx, 18, 'rgba(15,23,42,.08)', 6, () => { rr(ctx, 270, 668, 314, 302, 22); ctx.fillStyle = '#fff'; ctx.fill(); });
  txt(ctx, 'Tiến trình AI', 288, 700, { size: 21, fam: 'BVP-X', color: COL.text });
  txt(ctx, 'Tự động từng bước', 288, 722, { size: 14.5, fam: 'BVP-M', color: COL.muted });
  const steps = [
    { title: 'Nhận dạng lời nói', sub: 'Phụ đề gốc · 12:48', done: s1, start: 10.56, col: COL.blue },
    { title: 'Dịch sang tiếng Việt', sub: 'Google Translate / Gemini', done: s2, start: s1, col: '#5865f2' },
    { title: 'Lồng giọng đọc', sub: 'Nữ — HoaiMy · 1.0x', done: s3, start: s2, col: '#0ea5a4' },
  ];
  steps.forEach((st, i) => {
    const top = 732 + i * 58;
    const ccx = 305, ccy = top + 22;
    const isDone = t >= st.done;
    const isActive = !isDone && t >= st.start;
    if (isDone) drawCheck(ctx, ccx, ccy, 12, '#1f7a3d', '#fff', 1, 2.8);
    else if (isActive) { circle(ctx, ccx, ccy, 12, '#e7f3ff'); drawSpinner(ctx, ccx, ccy, 8.5, t, st.col, 3.2); }
    else { circle(ctx, ccx, ccy, 12, '#eef0f3'); circle(ctx, ccx, ccy, 3.5, '#b6bec9'); }
    txt(ctx, st.title, 326, top + 20, { size: 18.5, fam: 'BVP-B', color: isDone || isActive ? COL.text : '#8b929c' });
    txt(ctx, st.sub, 326, top + 41, { size: 13.5, fam: 'BVP-M', color: COL.muted });
    if (isActive) { rr(ctx, 500, top + 12, 62, 22, 11); ctx.fillStyle = '#e7f3ff'; ctx.fill(); txtC(ctx, 'Đang chạy', 531, top + 23, { size: 12, fam: 'BVP-B', color: COL.blueDark }); }
  });
  // progress
  let prog = 0;
  if (t >= s3) prog = 1; else if (t >= s2) prog = 2 / 3 + (1 / 3) * easeInOutCubic(inv(t, s2, s3));
  else if (t >= s1) prog = 1 / 3 + (1 / 3) * easeInOutCubic(inv(t, s1, s2));
  else prog = (1 / 3) * easeInOutCubic(inv(t, 10.56, s1));
  txt(ctx, `${Math.round(prog * 100)}%`, 566, 913, { size: 13.5, fam: 'BVP-B', color: done ? '#1f7a3d' : COL.blue, align: 'right' });
  rr(ctx, 288, 922, 278, 12, 6); ctx.fillStyle = '#eef0f3'; ctx.fill();
  if (prog > 0.01) { const g = ctx.createLinearGradient(288, 0, 566, 0); g.addColorStop(0, done ? '#1f7a3d' : '#0866ff'); g.addColorStop(1, done ? '#34d399' : '#5865f2'); rr(ctx, 288, 922, Math.max(12, 278 * prog), 12, 6); ctx.fillStyle = g; ctx.fill(); }

  // download card
  shadowFn(ctx, 18, 'rgba(15,23,42,.08)', 6, () => { rr(ctx, 598, 668, 330, 302, 22); ctx.fillStyle = '#fff'; ctx.fill(); });
  txt(ctx, 'Tải về', 616, 700, { size: 21, fam: 'BVP-X', color: COL.text });
  txt(ctx, done ? 'Sẵn sàng tải về' : 'Khi tất cả khối xong', 616, 722, { size: 14.5, fam: 'BVP-M', color: done ? '#1f7a3d' : COL.muted });
  rr(ctx, 616, 734, 294, 72, 16); ctx.fillStyle = '#f5f6f8'; ctx.fill();
  drawWave(ctx, 632, 770, 262, 46, 34, t, done ? COL.blue : '#c1c8d2', { speed: done ? 5.5 : 1.6, amp: done ? 1 : 0.55, seed: 0.7, minH: 3 });
  // MP3 button
  const bx = 616, bw = 294;
  if (done) {
    ctx.save(); ctx.shadowColor = 'rgba(8,102,255,.32)'; ctx.shadowBlur = 14; ctx.shadowOffsetY = 4;
    rr(ctx, bx, 820, bw, 46, 14); const g = ctx.createLinearGradient(bx, 0, bx + bw, 0); g.addColorStop(0, '#0866ff'); g.addColorStop(1, '#5865f2'); ctx.fillStyle = g; ctx.fill(); ctx.restore();
    ctx.save(); rr(ctx, bx, 820, bw, 46, 14); ctx.clip(); const shx = lerp(bx - 80, bx + bw + 40, ((t - doneAt) * 0.8) % 1); ctx.globalAlpha = 0.25; ctx.fillStyle = '#fff'; ctx.beginPath(); ctx.moveTo(shx, 820); ctx.lineTo(shx + 34, 820); ctx.lineTo(shx + 10, 866); ctx.lineTo(shx - 24, 866); ctx.closePath(); ctx.fill(); ctx.restore();
    txtC(ctx, 'Tải MP3 lồng tiếng', bx + bw / 2, 844, { size: 19.5, fam: 'BVP-B', color: '#fff' });
  } else {
    rr(ctx, bx, 820, bw, 46, 14); ctx.fillStyle = '#dfe3e8'; ctx.fill();
    txtC(ctx, 'Tải MP3 lồng tiếng', bx + bw / 2, 844, { size: 19.5, fam: 'BVP-B', color: '#8a8d91' });
  }
  // SRT button
  rr(ctx, bx, 878, bw, 46, 14); ctx.fillStyle = done ? '#fff' : '#f8f9fa'; ctx.fill(); ctx.strokeStyle = done ? '#c9ced6' : '#e4e7ec'; ctx.lineWidth = 1.8; ctx.stroke();
  txtC(ctx, 'Tải phụ đề SRT', bx + bw / 2, 902, { size: 19.5, fam: 'BVP-SB', color: done ? COL.text : '#9aa0a6' });
  ctx.restore();
}

function drawAppViewport(ctx, t) {
  ctx.fillStyle = COL.light; ctx.fillRect(0, 0, 952, 988);
  drawAppSidebar(ctx);
  drawTopbar(ctx, t);
  const us = getUrlState(t);
  drawSearchCard(ctx, t, us);
  drawIdleCard(ctx, t, us.focus);
  drawJobView(ctx, t);
}

function drawBrowser(ctx, t) {
  const bx = 64, by = 512, bw = 952, bh = 1048, chrome = 60;
  const enter = easeOutQuint(inv(t, B1 + 0.08, B1 + 0.62));
  ctx.save();
  ctx.globalAlpha = clamp(enter * 1.4);
  ctx.translate(bx + bw / 2, by + bh / 2 + (1 - enter) * 48);
  ctx.scale(0.955 + 0.045 * enter, 0.955 + 0.045 * enter);
  ctx.translate(-bw / 2, -bh / 2);
  // shadow + base
  ctx.save(); ctx.shadowColor = 'rgba(0,0,0,.55)'; ctx.shadowBlur = 54; ctx.shadowOffsetY = 26; rr(ctx, 0, 0, bw, bh, 34); ctx.fillStyle = '#0e1118'; ctx.fill(); ctx.restore();
  ctx.save(); rr(ctx, 0, 0, bw, bh, 34); ctx.clip();
  // chrome
  ctx.fillStyle = '#1b1e28'; ctx.fillRect(0, 0, bw, chrome);
  const g = ctx.createLinearGradient(0, 0, 0, chrome); g.addColorStop(0, 'rgba(255,255,255,.05)'); g.addColorStop(1, 'rgba(255,255,255,0)'); ctx.fillStyle = g; ctx.fillRect(0, 0, bw, chrome);
  [['#ff5f57', 28], ['#febc2e', 52], ['#28c840', 76]].forEach(([c, x]) => circle(ctx, x, 30, 7, c));
  rr(ctx, 282, 12, 400, 36, 18); ctx.fillStyle = '#2a2f3b'; ctx.fill();
  // lock
  ctx.save(); ctx.strokeStyle = '#aeb6c4'; ctx.fillStyle = '#aeb6c4'; ctx.lineWidth = 2.2;
  rr(ctx, 304, 29, 12, 10, 2.5); ctx.fill();
  ctx.beginPath(); ctx.arc(310, 29, 4.5, Math.PI, 0); ctx.stroke(); ctx.restore();
  txt(ctx, 'localhost:3000', 326, 32, { size: 19, fam: 'BVP-M', color: '#d3d9e4' });
  // reload & menu dots
  ctx.save(); ctx.strokeStyle = '#9aa3b5'; ctx.lineWidth = 2.4; ctx.lineCap = 'round'; ctx.beginPath(); ctx.arc(910, 30, 8, 0.4, Math.PI * 1.7); ctx.stroke(); ctx.fillStyle = '#9aa3b5'; ctx.beginPath(); ctx.moveTo(908, 18); ctx.lineTo(917, 21); ctx.lineTo(909, 26); ctx.closePath(); ctx.fill(); ctx.restore();
  for (let i = 0; i < 3; i++) circle(ctx, 936, 24 + i * 6, 2, '#9aa3b5');
  // viewport
  ctx.fillStyle = COL.light; ctx.fillRect(0, chrome, bw, bh - chrome);
  ctx.save(); ctx.translate(0, chrome); drawAppViewport(ctx, t); ctx.restore();
  // subtle chrome/viewport divider
  ctx.fillStyle = 'rgba(0,0,0,.35)'; ctx.fillRect(0, chrome, bw, 1.5);
  ctx.restore();
  // border
  rr(ctx, 0.75, 0.75, bw - 1.5, bh - 1.5, 34); ctx.strokeStyle = 'rgba(255,255,255,.16)'; ctx.lineWidth = 1.5; ctx.stroke();
  ctx.restore();
}

function drawHeadlineBlock(ctx, t, o) {
  // o: {alpha, yOff, kicker, l1, l2, l2Colors, l1Size, l2Size, kickerY, b1, b2}
  const { alpha, yOff = 0, kicker, l1, l2, l2Colors, l1Size = 72, l2Size = 92, b1 = 352, b2 = 450, kIn = 0 } = o;
  if (alpha <= 0.001) return;
  ctx.save(); ctx.globalAlpha = alpha; ctx.translate(0, yOff);
  if (kIn > 0) {
    const p = pop(t, kIn, 0.4, 1.4);
    ctx.save(); ctx.translate(540, 246); ctx.scale(0.75 + 0.25 * clamp(p, 0, 1.1), 0.75 + 0.25 * clamp(p, 0, 1.1)); ctx.translate(-540, -246);
    drawPill(ctx, kicker, 540, 246, { size: 27, fam: 'BVP-B', textColor: '#DCE9FF', bg: 'rgba(8,102,255,.25)', border: 'rgba(130,175,255,.55)', h: 52, padX: 28 });
    ctx.restore();
  }
  txt(ctx, l1, 540, b1, { size: l1Size, fam: 'BVP-X', color: '#fff', align: 'center', alpha: clamp(o.a1 ?? 1), shadow: { color: 'rgba(0,0,0,.35)', blur: 14, y: 6 } });
  gradText(ctx, l2, 540, b2, l2Size, 'BVP-X', l2Colors, null, { align: 'center', alpha: clamp(o.a2 ?? 1), shadow: { color: 'rgba(0,0,0,.35)', blur: 16, y: 7 } });
  ctx.restore();
}

function drawScene2(ctx, t) {
  drawBackdrop(ctx, t, 's2');
  drawHeader(ctx, t, B1);
  const sw = 10.46; // headline switch
  const aA = 1 - easeOutCubic(inv(t, sw - 0.08, sw + 0.06));
  const aB = easeOutCubic(inv(t, sw + 0.04, sw + 0.22));
  // Phase A headline
  if (aA > 0) drawHeadlineBlock(ctx, t, {
    alpha: aA, yOff: -20 * (1 - aA),
    kicker: 'DÁN LINK LÀ XONG', l1: 'Video ngoại ngữ', l2: 'hóa tiếng Việt', l2Colors: ['#7DEBFF', '#60A5FA', '#B79CFF'],
    l1Size: 72, l2Size: 96, b1: 354, b2: 458, kIn: B1 + 0.16,
    a1: fadeIn(t, B1 + 0.2, 0.35), a2: fadeIn(t, B1 + 0.28, 0.35),
  });
  // Phase B headline
  if (aB > 0) drawHeadlineBlock(ctx, t, {
    alpha: aB, yOff: 20 * (1 - aB),
    kicker: 'AI LO HẾT 3 BƯỚC', l1: 'Tự nhận dạng → dịch', l2: 'lồng giọng khớp câu', l2Colors: ['#7DEBFF', '#60A5FA', '#C4B5FD'],
    l1Size: 60, l2Size: 80, b1: 352, b2: 450, kIn: sw + 0.06,
  });
  // Browser
  drawBrowser(ctx, t);
  // internal switch flash line around browser top
  const sf = pulse(t, sw - 0.02, sw + 0.3);
  if (sf > 0) { ctx.save(); ctx.globalAlpha = sf * 0.65; const g = ctx.createLinearGradient(64, 0, 1016, 0); g.addColorStop(0, 'rgba(125,235,255,0)'); g.addColorStop(0.5, '#fff'); g.addColorStop(1, 'rgba(125,235,255,0)'); ctx.fillStyle = g; ctx.fillRect(64, 500, 952, 4); ctx.restore(); }

  // Bottom caption strip
  const capA = (1 - easeOutCubic(inv(t, sw - 0.06, sw + 0.08))) * fadeIn(t, B1 + 0.35, 0.35);
  const capB = easeOutCubic(inv(t, sw + 0.08, sw + 0.26));
  const capX = 540, capY = 1618;
  if (capA > 0.01) drawPill(ctx, 'YouTube  •  TikTok  •  Facebook  •  file tải lên', capX, capY + (1 - capA) * 8, { size: 28, fam: 'BVP-SB', textColor: '#EAF2FF', bg: 'rgba(255,255,255,.08)', border: 'rgba(255,255,255,.16)', h: 56, padX: 32, alpha: capA });
  if (capB > 0.01) drawPill(ctx, 'Khớp từng câu  •  7 giọng đọc  •  tải MP3 + SRT', capX, capY - (1 - capB) * 8, { size: 28, fam: 'BVP-SB', textColor: '#EAF2FF', bg: 'rgba(255,255,255,.08)', border: 'rgba(255,255,255,.16)', h: 56, padX: 32, alpha: capB });
}

module.exports = { drawScene2, drawBrowser, drawAppViewport };
