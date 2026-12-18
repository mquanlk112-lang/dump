'use strict';
const L = require('./lib.cjs');
const { W, H, B2, B3, PHASE_B, COL, txt, txtC, gradText, drawPill, drawBackdrop, drawHeader, drawWave, rr, circle, tri, measure, fadeIn, inv, clamp, lerp, easeOutBack, easeOutQuint, easeOutCubic, easeInOutCubic, rgba, pop, pulse, drawSpinner, drawCheck, drawDownloadIcon, shadowFn } = L;
const { drawLondonScene } = require('./art.cjs');

const VOICES = [
  { name: 'Nam — NamMinh', sub: 'Giọng nam rõ, chắc', color: '#5865f2', initial: 'N', pitch: null },
  { name: 'Nữ — Google', sub: 'Giọng dự phòng miễn phí', color: '#0ea5a4', initial: 'G', pitch: null },
  { name: 'Nữ cao — HoaiMy', sub: 'Cao hơn, tươi sáng', color: '#ec4899', initial: 'H', pitch: 'up' },
  { name: 'Nữ trầm — HoaiMy', sub: 'Trầm ấm, sâu lắng', color: '#4f46e5', initial: 'H', pitch: 'down' },
  { name: 'Nam trẻ — NamMinh', sub: 'Trẻ trung, năng động', color: '#f59e0b', initial: 'N', pitch: 'up' },
  { name: 'Nam trầm — NamMinh', sub: 'Trầm, chắc, truyền cảm', color: '#0ea5e9', initial: 'N', pitch: 'down' },
];

function drawRotateIcon(ctx, cx, cy, r, color) {
  ctx.save(); ctx.strokeStyle = color; ctx.lineWidth = 4; ctx.lineCap = 'round';
  ctx.beginPath(); ctx.arc(cx, cy, r, 0.5, Math.PI * 0.95); ctx.stroke();
  ctx.beginPath(); ctx.arc(cx, cy, r, Math.PI * 1.5, Math.PI * 1.95); ctx.stroke();
  ctx.fillStyle = color;
  ctx.beginPath(); ctx.moveTo(cx + r * 0.15, cy - r * 1.25); ctx.lineTo(cx + r * 0.95, cy - r * 0.6); ctx.lineTo(cx + r * 0.05, cy - r * 0.45); ctx.closePath(); ctx.fill();
  ctx.beginPath(); ctx.moveTo(cx - r * 0.15, cy + r * 1.25); ctx.lineTo(cx - r * 0.95, cy + r * 0.6); ctx.lineTo(cx - r * 0.05, cy + r * 0.45); ctx.closePath(); ctx.fill();
  ctx.restore();
}

function drawPhaseA(ctx, t) {
  const start = B2;
  const out = 1 - easeOutCubic(inv(t, PHASE_B - 0.12, PHASE_B + 0.03));
  if (out <= 0.001) return;
  ctx.save(); ctx.globalAlpha = out; ctx.translate(0, -(1 - out) * 26);
  drawHeader(ctx, t, start, '7 GIỌNG ĐỌC');

  // kicker + headline
  const kp = pop(t, start + 0.12, 0.42, 1.4);
  if (kp > 0) {
    ctx.save(); ctx.translate(540, 220); ctx.scale(0.72 + 0.28 * clamp(kp, 0, 1.1), 0.72 + 0.28 * clamp(kp, 0, 1.1)); ctx.translate(-540, -220);
    drawPill(ctx, '7 GIỌNG ĐỌC TIẾNG VIỆT', 540, 220, { size: 27, fam: 'BVP-B', textColor: '#EAF0FF', bg: 'rgba(88,101,242,.28)', border: 'rgba(160,170,255,.55)', h: 52, padX: 28 });
    ctx.restore();
  }
  const hp = inv(t, start + 0.18, start + 0.62);
  if (hp > 0) {
    const e = easeOutQuint(hp);
    ctx.save(); ctx.translate(540, 390 + (1 - e) * -22); ctx.scale(1.14 - 0.14 * e, 1.14 - 0.14 * e); ctx.globalAlpha *= clamp(hp * 2);
    ctx.shadowColor = 'rgba(0,0,0,.45)'; ctx.shadowBlur = 24; ctx.shadowOffsetY = 10;
    gradText(ctx, '7 GIỌNG ĐỌC', 0, 0, 148, 'Anton', ['#FFE873', '#FFB020'], [0, 1], { align: 'center' });
    ctx.restore();
  }
  const subA = fadeIn(t, start + 0.3, 0.35);
  txt(ctx, 'NAM  •  NỮ  •  CAO  •  TRẦM', 540, 482 + (1 - subA) * 12, { size: 42, fam: 'BVP-X', color: '#FFFFFF', align: 'center', ls: 2.5, alpha: subA, shadow: { color: 'rgba(0,0,0,.35)', blur: 12, y: 5 } });

  // active cycling
  const seq = [0, 1, 2, 3, 4, 5, 6];
  const activeIdx = t < start + 0.75 ? 0 : seq[Math.floor((t - (start + 0.75)) / 0.56) % 7];

  // featured card
  const fp = pop(t, start + 0.24, 0.46, 1.35);
  if (fp > 0) {
    const fx = 64, fy = 516, fw = 952, fh = 184;
    const active = activeIdx === 0;
    const sc = (0.92 + 0.08 * clamp(fp, 0, 1.08)) * (active ? 1.008 : 1);
    ctx.save(); ctx.globalAlpha *= clamp(fp * 1.5); ctx.translate(fx + fw / 2, fy + fh / 2); ctx.scale(sc, sc); ctx.translate(-(fx + fw / 2), -(fy + fh / 2));
    ctx.save(); ctx.shadowColor = active ? 'rgba(8,102,255,.45)' : 'rgba(0,0,0,.4)'; ctx.shadowBlur = active ? 30 : 22; ctx.shadowOffsetY = 12;
    rr(ctx, fx, fy, fw, fh, 32); ctx.fillStyle = '#ffffff'; ctx.fill(); ctx.restore();
    rr(ctx, fx, fy, fw, fh, 32); ctx.strokeStyle = active ? COL.blue : 'rgba(255,255,255,.25)'; ctx.lineWidth = active ? 4 : 2; ctx.stroke();
    // avatar
    const ag = ctx.createLinearGradient(fx + 78, fy + 78, fx + 182, fy + 182); ag.addColorStop(0, '#1874ff'); ag.addColorStop(1, '#5865f2');
    circle(ctx, fx + 130, fy + 116, 52, ag);
    txtC(ctx, 'H', fx + 130, fy + 116, { size: 48, fam: 'BVP-X', color: '#fff' });
    drawCheck(ctx, fx + 168, fy + 154, 16, '#1f7a3d', '#fff', 1, 3.2);
    txt(ctx, 'Nữ — HoaiMy', fx + 206, fy + 105, { size: 43, fam: 'BVP-X', color: COL.text });
    txt(ctx, 'Giọng nữ truyền cảm', fx + 206, fy + 143, { size: 22, fam: 'BVP-M', color: COL.muted });
    // badge
    rr(ctx, fx + 778, fy + 22, 152, 36, 18); ctx.fillStyle = active ? COL.blue : '#e7f0ff'; ctx.fill();
    txtC(ctx, 'ĐANG CHỌN', fx + 854, fy + 40, { size: 17, fam: 'BVP-B', color: active ? '#fff' : COL.blueDark, ls: 0.6 });
    // waveform box
    rr(ctx, fx + 604, fy + 86, 316, 76, 22); ctx.fillStyle = '#EAF2FF'; ctx.fill();
    drawWave(ctx, fx + 620, fy + 124, 284, 46, 26, t, active ? COL.blue : '#8fb4ff', { speed: active ? 6.2 : 2.2, amp: active ? 1 : 0.55, seed: 0.4, minH: 4 });
    ctx.restore();
  }

  // six voice cards
  const cardW = 452, cardH = 162, rowsY = [720, 904, 1088], colsX = [64, 564];
  VOICES.forEach((v, i) => {
    const col = i % 2, row = Math.floor(i / 2);
    const x = colsX[col], y = rowsY[row];
    const enter = pop(t, start + 0.32 + i * 0.055, 0.44, 1.5);
    if (enter <= 0) return;
    const active = activeIdx === i + 1;
    const sc = (0.86 + 0.14 * clamp(enter, 0, 1.08)) * (active ? 1.028 : 1);
    ctx.save(); ctx.globalAlpha *= clamp(enter * 1.5);
    const cx = x + cardW / 2, cy = y + cardH / 2;
    ctx.translate(cx, cy + (active ? -3 : 0)); ctx.scale(sc, sc); ctx.translate(-cx, -cy);
    ctx.save(); ctx.shadowColor = active ? 'rgba(8,102,255,.5)' : 'rgba(0,0,0,.38)'; ctx.shadowBlur = active ? 26 : 16; ctx.shadowOffsetY = active ? 10 : 7;
    rr(ctx, x, y, cardW, cardH, 28); ctx.fillStyle = active ? '#ffffff' : 'rgba(255,255,255,.96)'; ctx.fill(); ctx.restore();
    rr(ctx, x, y, cardW, cardH, 28); ctx.strokeStyle = active ? COL.blue : 'rgba(255,255,255,.2)'; ctx.lineWidth = active ? 3.5 : 1.6; ctx.stroke();
    // avatar
    circle(ctx, x + 52, y + 82, 37, v.color);
    txtC(ctx, v.initial, x + 52, y + 82, { size: 32, fam: 'BVP-X', color: '#fff' });
    if (v.pitch) {
      circle(ctx, x + 82, y + 55, 14.5, '#15171c', '#ffffff', 2.4);
      tri(ctx, x + 82, y + 55, 6.5, '#fff', v.pitch === 'up' ? -Math.PI / 2 : Math.PI / 2);
    }
    txt(ctx, v.name, x + 104, y + 74, { size: 29, fam: 'BVP-X', color: COL.text });
    txt(ctx, v.sub, x + 104, y + 107, { size: 19.5, fam: 'BVP-M', color: COL.muted, maxWidth: 268 });
    drawWave(ctx, x + 386, y + 82, 38, 48, 5, t, active ? v.color : '#c7ced9', { speed: active ? 7 : 1.3, amp: active ? 1 : 0.32, minH: 5, gap: 0.45, seed: i * 0.9 });
    ctx.restore();
  });

  // feature strip
  const sp = fadeIn(t, start + 0.52, 0.4);
  if (sp > 0) {
    ctx.save(); ctx.globalAlpha *= sp; ctx.translate(0, (1 - sp) * 16);
    rr(ctx, 64, 1290, 952, 112, 30); ctx.fillStyle = 'rgba(255,255,255,.08)'; ctx.fill(); ctx.strokeStyle = 'rgba(255,255,255,.16)'; ctx.lineWidth = 1.8; ctx.stroke();
    circle(ctx, 124, 1346, 31, 'rgba(8,102,255,.28)', 'rgba(130,175,255,.55)', 2);
    drawRotateIcon(ctx, 124, 1346, 15, '#8FDFFF');
    txt(ctx, 'Đổi giọng hoặc tốc độ bất cứ lúc nào', 176, 1340, { size: 31, fam: 'BVP-B', color: '#fff' });
    txt(ctx, 'Dùng lại bản nhận dạng & bản dịch — không phải dịch lại.', 176, 1378, { size: 22, fam: 'BVP-M', color: '#B7C4E3' });
    ctx.restore();
  }

  // bottom chips
  const chipA = fadeIn(t, start + 0.58, 0.4);
  if (chipA > 0) {
    const labels = ['0.7x – 1.5x tốc độ', 'Nam & Nữ', 'Tự chuyển giọng dự phòng'];
    const gap = 16, padX = 26; const ws = labels.map((s) => measure(ctx, s, 25, 'BVP-SB') + padX * 2);
    const total = ws.reduce((a, b) => a + b, 0) + gap * (labels.length - 1);
    let cx = 540 - total / 2;
    ctx.save(); ctx.globalAlpha *= chipA;
    labels.forEach((s, i) => {
      rr(ctx, cx, 1456 + (1 - chipA) * 12, ws[i], 58, 29); ctx.fillStyle = 'rgba(255,255,255,.08)'; ctx.fill(); ctx.strokeStyle = 'rgba(255,255,255,.17)'; ctx.lineWidth = 1.6; ctx.stroke();
      txtC(ctx, s, cx + ws[i] / 2, 1486 + (1 - chipA) * 12, { size: 25, fam: 'BVP-SB', color: '#EAF2FF' });
      cx += ws[i] + gap;
    });
    ctx.restore();
  }
  ctx.restore();
}

function drawLayersIcon(ctx, cx, cy, color) {
  ctx.save(); ctx.strokeStyle = color; ctx.fillStyle = color; ctx.lineWidth = 3; ctx.lineJoin = 'round';
  for (let i = 0; i < 3; i++) { rr(ctx, cx - 11, cy - 10 + i * 7, 22, 8, 3); ctx.fillStyle = i === 0 ? color : 'rgba(255,255,255,.35)'; ctx.fill(); }
  ctx.restore();
}

function drawPhaseB(ctx, t) {
  const inP = easeOutQuint(inv(t, PHASE_B, PHASE_B + 0.42));
  if (inP <= 0.001) return;
  const aIn = fadeIn(t, PHASE_B + 0.02, 0.3);
  ctx.save(); ctx.globalAlpha = aIn; ctx.translate(0, (1 - inP) * 24);
  drawHeader(ctx, t, PHASE_B, 'VIDEO DÀI');

  // kicker & headline
  const kA = fadeIn(t, PHASE_B + 0.22, 0.35);
  if (kA > 0) drawPill(ctx, 'XỬ LÝ THEO TỪNG KHỐI ~5 PHÚT', 540, 212, { size: 25, fam: 'BVP-B', textColor: '#EAF6FF', bg: 'rgba(8,102,255,.26)', border: 'rgba(120,200,255,.55)', h: 46, padX: 28, alpha: kA });
  const h1 = inv(t, PHASE_B + 0.24, PHASE_B + 0.6);
  if (h1 > 0) { const e = easeOutQuint(h1); ctx.save(); ctx.translate(540, 364 + (1 - e) * -18); ctx.scale(1.12 - 0.12 * e, 1.12 - 0.12 * e); ctx.globalAlpha *= clamp(h1 * 2); ctx.shadowColor = 'rgba(0,0,0,.45)'; ctx.shadowBlur = 20; ctx.shadowOffsetY = 8; gradText(ctx, 'VIDEO DÀI', 0, 0, 118, 'Anton', ['#FFFFFF', '#D6E4FF'], [0, 1], { align: 'center' }); ctx.restore(); }
  const h2 = inv(t, PHASE_B + 0.32, PHASE_B + 0.68);
  if (h2 > 0) { const e = easeOutQuint(h2); ctx.save(); ctx.translate(540, 530 + (1 - e) * 18); ctx.scale(1.12 - 0.12 * e, 1.12 - 0.12 * e); ctx.globalAlpha *= clamp(h2 * 2); ctx.shadowColor = 'rgba(0,0,0,.45)'; ctx.shadowBlur = 22; ctx.shadowOffsetY = 9; gradText(ctx, 'VẪN MƯỢT.', 0, 0, 132, 'Anton', ['#6EE7FF', '#60A5FA', '#A78BFA'], [0, 0.55, 1], { align: 'center' }); ctx.restore(); }

  // main card
  const cardP = easeOutQuint(inv(t, PHASE_B + 0.08, PHASE_B + 0.56));
  const cardA = clamp(cardP * 1.6);
  if (cardA > 0) {
    const cx0 = 64, cy0 = 574, cw = 952, ch = 932;
    ctx.save(); ctx.globalAlpha *= cardA;
    const sc = 0.95 + 0.05 * clamp(cardP, 0, 1.03);
    ctx.translate(cx0 + cw / 2, cy0 + ch / 2 + (1 - cardP) * 46); ctx.scale(sc, sc); ctx.translate(-(cx0 + cw / 2), -(cy0 + ch / 2));
    ctx.save(); ctx.shadowColor = 'rgba(0,0,0,.5)'; ctx.shadowBlur = 46; ctx.shadowOffsetY = 22; rr(ctx, cx0, cy0, cw, ch, 38); ctx.fillStyle = '#ffffff'; ctx.fill(); ctx.restore();

    // header
    txt(ctx, 'A Day in London — Travel Vlog', 98, 632, { size: 34, fam: 'BVP-X', color: COL.text });
    rr(ctx, 760, 598, 224, 44, 22); ctx.fillStyle = '#fff4e0'; ctx.fill();
    circle(ctx, 784, 620, 6, '#d97706'); txtC(ctx, 'Đang lồng tiếng', 894, 620, { size: 22, fam: 'BVP-B', color: '#a15c00' });
    txt(ctx, 'Tiếng Anh  ·  Phụ đề gốc  ·  01:12:45  ·  Nữ — HoaiMy  ·  ~5 phút/khối', 98, 672, { size: 21, fam: 'BVP-M', color: COL.muted });

    // video stage
    ctx.save(); rr(ctx, 96, 694, 888, 330, 24); ctx.clip(); drawLondonScene(ctx, 96, 694, 888, 330, t); ctx.restore();
    rr(ctx, 96, 694, 888, 330, 24); ctx.strokeStyle = 'rgba(255,255,255,.12)'; ctx.lineWidth = 1.6; ctx.stroke();
    // overlay chip
    const ct = 'BẢN LỒNG TIẾNG'; const ctw = measure(ctx, ct, 20, 'BVP-B') + 50;
    rr(ctx, 114, 711, ctw, 40, 20); ctx.fillStyle = 'rgba(8,14,30,.72)'; ctx.fill();
    circle(ctx, 134, 731, 6, '#34D399'); txtC(ctx, ct, 114 + 34 + (ctw - 50) / 2, 731, { size: 20, fam: 'BVP-B', color: '#fff', ls: 0.4 });
    txt(ctx, '01:12:45', 966, 740, { size: 22, fam: 'BVP-SB', color: '#fff', align: 'right', stroke: 'rgba(8,14,30,.85)', strokeW: 5 });
    // subtitle
    txt(ctx, 'London mùa đông đẹp đến nao lòng!', 540, 982, { size: 34, fam: 'BVP-B', color: '#FFF6C9', align: 'center', stroke: 'rgba(8,12,26,.92)', strokeW: 8 });
    // in-stage progress + wave
    drawWave(ctx, 796, 734, 52, 28, 6, t, '#ffffff', { speed: 6, amp: 0.8, minH: 3, alpha: 0.85 });
    ctx.fillStyle = 'rgba(255,255,255,.25)'; ctx.fillRect(96, 1017, 888, 7);
    ctx.fillStyle = '#6EE7FF'; ctx.fillRect(96, 1017, 888 * (0.3 + 0.05 * Math.sin(t * 0.6) + 0.04 * clamp((t - PHASE_B) / 5)), 7);

    // timeline header
    txt(ctx, 'Các khối lồng tiếng', 98, 1078, { size: 28, fam: 'BVP-B', color: COL.text });
    txt(ctx, 'Đã xong 1/15 khối  •  Khối 2 đang xử lý', 982, 1078, { size: 22, fam: 'BVP-M', color: COL.muted, align: 'right' });

    // segmented bar
    const segX = 98, segY = 1096, segH = 42, gapS = 5, segW = (884 - gapS * 14) / 15;
    const pf = 0.08 + 0.74 * easeInOutCubic(inv(t, PHASE_B + 0.45, PHASE_B + 3.9));
    for (let i = 0; i < 15; i++) {
      const sx = segX + i * (segW + gapS);
      if (i === 0) {
        circle(ctx, sx + segW / 2, segY + segH / 2, segW / 2, '#1f7a3d');
        drawCheck(ctx, sx + segW / 2, segY + segH / 2, 10, 'rgba(0,0,0,0)', '#fff', 1, 3);
      } else if (i === 1) {
        rr(ctx, sx, segY, segW, segH, 12); ctx.fillStyle = '#e4e9f0'; ctx.fill();
        ctx.save(); rr(ctx, sx, segY, segW, segH, 12); ctx.clip();
        const fw = segW * clamp(pf);
        const fg = ctx.createLinearGradient(sx, 0, sx + segW, 0); fg.addColorStop(0, '#0866ff'); fg.addColorStop(1, '#5865f2');
        rr(ctx, sx - 12, segY, fw + 12, segH, 12); ctx.fillStyle = fg; ctx.fill();
        ctx.fillStyle = 'rgba(255,255,255,.18)';
        const off = (t * 30) % 22;
        for (let k = -2; k < 5; k++) { const px = sx + k * 22 + off; ctx.beginPath(); ctx.moveTo(px, segY + segH); ctx.lineTo(px + 10, segY + segH); ctx.lineTo(px + 24, segY); ctx.lineTo(px + 14, segY); ctx.closePath(); ctx.fill(); }
        ctx.restore();
        if (fw > segW * 0.52) drawCheck(ctx, sx + segW / 2, segY + segH / 2, 10, 'rgba(0,0,0,0)', '#fff', 1, 3);
        else txtC(ctx, '2', sx + segW / 2, segY + segH / 2, { size: 18, fam: 'BVP-SB', color: '#6b7280' });
      } else {
        rr(ctx, sx, segY, segW, segH, 12); ctx.fillStyle = '#e7eaf0'; ctx.fill();
        txtC(ctx, String(i + 1), sx + segW / 2, segY + segH / 2, { size: 18, fam: 'BVP-SB', color: '#9aa3af' });
      }
    }
    // status tiles
    const tp1 = pop(t, PHASE_B + 0.34, 0.4, 1.4);
    if (tp1 > 0) {
      const sc1 = 0.8 + 0.2 * clamp(tp1, 0, 1.08);
      ctx.save(); ctx.translate(98 + 201, 1182); ctx.scale(sc1, sc1); ctx.translate(-(98 + 201), -1182); ctx.globalAlpha *= clamp(tp1 * 1.5);
      rr(ctx, 98, 1152, 402, 60, 18); ctx.fillStyle = '#E9F8EF'; ctx.fill(); ctx.strokeStyle = '#BFE6CE'; ctx.lineWidth = 1.8; ctx.stroke();
      drawCheck(ctx, 128, 1182, 14, '#1f7a3d', '#fff', 1, 3);
      txtC(ctx, 'Khối 1 phát ngay', 322, 1182, { size: 25, fam: 'BVP-B', color: '#1f7a3d' });
      ctx.restore();
    }
    const tp2 = pop(t, PHASE_B + 0.5, 0.4, 1.4);
    if (tp2 > 0) {
      const sc2 = 0.8 + 0.2 * clamp(tp2, 0, 1.08);
      ctx.save(); ctx.translate(516 + 233, 1182); ctx.scale(sc2, sc2); ctx.translate(-(516 + 233), -1182); ctx.globalAlpha *= clamp(tp2 * 1.5);
      rr(ctx, 516, 1152, 466, 60, 18); ctx.fillStyle = '#EAF3FF'; ctx.fill(); ctx.strokeStyle = '#C9DFFF'; ctx.lineWidth = 1.8; ctx.stroke();
      drawSpinner(ctx, 546, 1182, 11, t, COL.blue, 3.4);
      txtC(ctx, 'Khối 2 đang xử lý • tự chạy nền', 768, 1182, { size: 22, fam: 'BVP-B', color: COL.blueDark });
      ctx.restore();
    }

    // audio rows
    const auA = fadeIn(t, PHASE_B + 0.5, 0.35);
    if (auA > 0) {
      ctx.save(); ctx.globalAlpha *= auA;
      const growV = easeOutCubic(inv(t, PHASE_B + 0.5, PHASE_B + 1.05));
      const duck = easeOutCubic(inv(t, PHASE_B + 0.55, PHASE_B + 1.15));
      txt(ctx, 'Giọng Việt', 98, 1252, { size: 21, fam: 'BVP-B', color: COL.blue });
      drawWave(ctx, 236, 1246, 660, 28, 46, t, COL.blue, { speed: 5.5, amp: 0.98 * growV, seed: 0.3, minH: 3, gap: 0.5 });
      txt(ctx, '100%', 982, 1252, { size: 21, fam: 'BVP-B', color: COL.blue, align: 'right' });
      txt(ctx, 'Âm gốc', 98, 1294, { size: 21, fam: 'BVP-M', color: '#8a8d91' });
      drawWave(ctx, 236, 1288, 660, 24, 46, t, '#b9c1cc', { speed: 3.8, amp: lerp(0.95, 0.16, duck), seed: 2.1, minH: 3, gap: 0.5 });
      txt(ctx, '15%', 982, 1294, { size: 21, fam: 'BVP-B', color: '#8a8d91', align: 'right' });
      ctx.restore();
    }

    // feature tiles
    const feats = [
      { x: 98, bg: '#F3F8FF', bd: '#D7E7FF', col: COL.blue, title: 'Xem ngay', l1: 'Khối đầu xong', l2: 'là phát liền', icon: 'play' },
      { x: 398, bg: '#F5F3FF', bd: '#E1DBFF', col: '#5865f2', title: 'Tự chạy nền', l1: 'Khối sau tự', l2: 'hoàn tất', icon: 'layers' },
      { x: 698, bg: '#F0FBF4', bd: '#CFF0DB', col: '#1f7a3d', title: 'Tải MP3 + SRT', l1: 'Khi tất cả', l2: 'khối đã xong', icon: 'download' },
    ];
    feats.forEach((f, i) => {
      const p = pop(t, PHASE_B + 0.62 + i * 0.13, 0.42, 1.4);
      if (p <= 0) return;
      const sc = 0.82 + 0.18 * clamp(p, 0, 1.08);
      const tx = f.x, ty = 1328, tw = 284, th = 142;
      ctx.save(); ctx.globalAlpha *= clamp(p * 1.5); ctx.translate(tx + tw / 2, ty + th / 2); ctx.scale(sc, sc); ctx.translate(-(tx + tw / 2), -(ty + th / 2));
      rr(ctx, tx, ty, tw, th, 22); ctx.fillStyle = f.bg; ctx.fill(); ctx.strokeStyle = f.bd; ctx.lineWidth = 1.8; ctx.stroke();
      circle(ctx, tx + 38, ty + 62, 22, f.col);
      if (f.icon === 'play') tri(ctx, tx + 40, ty + 62, 9, '#fff');
      else if (f.icon === 'download') drawDownloadIcon(ctx, tx + 38, ty + 62, 19, '#fff', 2.8);
      else drawLayersIcon(ctx, tx + 38, ty + 60, '#fff');
      txt(ctx, f.title, tx + 70, ty + 48, { size: 24, fam: 'BVP-X', color: COL.text, maxWidth: 196 });
      txt(ctx, f.l1, tx + 70, ty + 78, { size: 17.5, fam: 'BVP-M', color: COL.muted });
      txt(ctx, f.l2, tx + 70, ty + 101, { size: 17.5, fam: 'BVP-M', color: COL.muted });
      ctx.restore();
    });
    ctx.restore();
  }

  // bottom caption
  const capA = fadeIn(t, PHASE_B + 0.62, 0.4);
  if (capA > 0) drawPill(ctx, 'Xem ngay khi khối đầu tiên hoàn tất', 540, 1570 + (1 - capA) * 12, { size: 30, fam: 'BVP-B', textColor: '#F2F7FF', bg: 'rgba(255,255,255,.08)', border: 'rgba(255,255,255,.16)', h: 58, padX: 34, alpha: capA });
  ctx.restore();
}

function drawScene3(ctx, t) {
  drawBackdrop(ctx, t, 's3');
  drawPhaseA(ctx, t);
  drawPhaseB(ctx, t);
  // internal diagonal wipe at PHASE_B
  const p = (t - (PHASE_B - 0.26)) / 0.52;
  if (p > 0 && p < 1) {
    const e = easeInOutCubic(p); const x = lerp(-W * 0.75, W * 1.75, e);
    ctx.save(); ctx.translate(x, H / 2); ctx.rotate(-0.34);
    const g = ctx.createLinearGradient(-620, 0, 620, 0);
    g.addColorStop(0, 'rgba(8,102,255,0)'); g.addColorStop(0.22, 'rgba(8,102,255,.85)'); g.addColorStop(0.47, 'rgba(165,220,255,.98)'); g.addColorStop(0.54, 'rgba(255,255,255,.98)'); g.addColorStop(0.69, 'rgba(88,101,242,.88)'); g.addColorStop(1, 'rgba(88,101,242,0)');
    ctx.fillStyle = g; ctx.fillRect(-640, -1500, 1280, 3000); ctx.restore();
  }
}

module.exports = { drawScene3 };
