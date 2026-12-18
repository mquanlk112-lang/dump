'use strict';
const L = require('./lib.cjs');
const { W, H, B4, COL, txt, txtC, gradText, drawPill, drawBackdrop, drawWave, rr, circle, tri, measure, fadeIn, inv, clamp, lerp, easeOutBack, easeOutQuint, easeOutCubic, easeInOutCubic, rgba, pop, pulse, drawCheck, drawDownloadIcon, drawKeyOff, drawBrand, icon, shadowFn } = L;

const URL = 'https://github.com/mquanlk112-lang/dump';
const qr = L.QRCode.create(URL, { errorCorrectionLevel: 'M' });
const N = qr.modules.size; // 29
const USE = N + 8; // 4-module quiet zone each side

function star4(ctx, cx, cy, r, color, rot = 0, alpha = 1) {
  ctx.save(); ctx.globalAlpha *= alpha; ctx.translate(cx, cy); ctx.rotate(rot); ctx.fillStyle = color; ctx.beginPath();
  for (let i = 0; i < 8; i++) { const a = (i / 8) * Math.PI * 2, rr2 = i % 2 === 0 ? r : r * 0.34; ctx.lineTo(Math.cos(a) * rr2, Math.sin(a) * rr2); }
  ctx.closePath(); ctx.fill(); ctx.restore();
}

function drawQR(ctx, cx, cy, cell, alpha = 1, reveal = 1) {
  if (alpha <= 0.001 || reveal <= 0.001) return;
  const size = USE * cell;
  const x0 = cx - size / 2, y0 = cy - size / 2;
  ctx.save();
  ctx.globalAlpha *= alpha;
  // reveal via vertical clip from top
  if (reveal < 1) { ctx.beginPath(); ctx.rect(x0 - 20, y0 - 20, size + 40, (size + 40) * easeOutCubic(reveal)); ctx.clip(); }
  // white plate rounded
  ctx.save(); ctx.shadowColor = 'rgba(15,35,90,.18)'; ctx.shadowBlur = 26; ctx.shadowOffsetY = 10;
  rr(ctx, x0, y0, size, size, 26); ctx.fillStyle = '#ffffff'; ctx.fill(); ctx.restore();
  rr(ctx, x0, y0, size, size, 26); ctx.strokeStyle = '#dbe4f0'; ctx.lineWidth = 2.5; ctx.stroke();
  const ox = x0 + 4 * cell, oy = y0 + 4 * cell;
  ctx.fillStyle = '#0B1220';
  for (let r = 0; r < N; r++) for (let c = 0; c < N; c++) {
    if (qr.modules.data[r * N + c]) {
      const px = Math.floor(ox + c * cell), py = Math.floor(oy + r * cell);
      ctx.fillRect(px, py, cell + 0.6, cell + 0.6);
    }
  }
  ctx.restore();
}

function drawHeroBrand(ctx, t, oy = 0, markSize = 122, y = 274) {
  // glow rings
  const cy = y + oy;
  for (let k = 0; k < 3; k++) {
    const ph = ((t * 0.28 + k / 3) % 1);
    circle(ctx, 540, cy, markSize * 0.62 + ph * 170, null, `rgba(90,160,255,${(1 - ph) * 0.28})`, 2.2);
  }
  const gl = ctx.createRadialGradient(540, cy, 20, 540, cy, markSize * 2.3);
  gl.addColorStop(0, 'rgba(8,102,255,.55)'); gl.addColorStop(0.55, 'rgba(88,101,242,.2)'); gl.addColorStop(1, 'rgba(0,0,0,0)');
  ctx.fillStyle = gl; ctx.fillRect(540 - markSize * 2.4, cy - markSize * 2.4, markSize * 4.8, markSize * 4.8);
  drawBrand(ctx, 540, cy, markSize, 1, true);
}

function drawBrandLine(ctx, t, y) {
  // compact brand mark + wordmark centered
  const mark = 60, name = 'Lồng tiếng video', size = 39;
  const tw = measure(ctx, name, size, 'BVP-X');
  const total = mark + 16 + tw;
  const x0 = 540 - total / 2;
  drawBrand(ctx, x0 + mark / 2, y, mark, 1, true);
  txt(ctx, name, x0 + mark + 16, y + 14, { size, fam: 'BVP-X', color: '#fff', shadow: { color: 'rgba(0,0,0,.35)', blur: 10, y: 3 } });
}

function drawPlatformChips(ctx, t) {
  const chips = [
    { x: 214, y: 272, icon: 'youtube-red', bg: '#ffffff', size: 34, col: 0 },
    { x: 866, y: 272, icon: 'tiktok-white', bg: '#14161d', size: 32, col: 1 },
    { x: 176, y: 398, icon: 'facebook-white', bg: '#1877F2', size: 32, col: 2 },
    { x: 904, y: 398, icon: 'android-green', bg: '#10221c', size: 33, col: 3 },
  ];
  chips.forEach((c, i) => {
    const p = pop(t, B4 + 0.28 + i * 0.09, 0.44, 1.8);
    if (p <= 0) return;
    ctx.save();
    ctx.translate(c.x, c.y + Math.sin(t * 1.7 + i * 1.3) * 7 + (1 - clamp(p, 0, 1)) * 24);
    ctx.scale(0.6 + 0.4 * clamp(p, 0, 1.1), 0.6 + 0.4 * clamp(p, 0, 1.1));
    ctx.globalAlpha = clamp(p * 1.4);
    ctx.save(); ctx.shadowColor = 'rgba(0,0,0,.45)'; ctx.shadowBlur = 22; ctx.shadowOffsetY = 10;
    circle(ctx, 0, 0, 44, 'rgba(255,255,255,.1)'); ctx.fill();
    ctx.restore();
    circle(ctx, 0, 0, 44, 'rgba(255,255,255,.1)', 'rgba(255,255,255,.22)', 2);
    circle(ctx, 0, 0, 34, c.bg, 'rgba(255,255,255,.16)', 1.5);
    icon(ctx, c.icon, 0, 0, c.size);
    ctx.restore();
  });
}

function drawPhase1(ctx, t) {
  const out = 1 - easeOutCubic(inv(t, 34.78, 35.08));
  if (out <= 0.001) return;
  ctx.save();
  ctx.globalAlpha = out;
  const zo = 1 + 0.05 * (1 - out);
  ctx.translate(0, 130);
  ctx.translate(540, 720); ctx.scale(zo, zo); ctx.translate(-540, -720 - (1 - out) * 36);

  drawPlatformChips(ctx, t);
  // brand mark
  const bp = pop(t, B4 + 0.08, 0.55, 1.35);
  if (bp > 0) drawHeroBrand(ctx, t, (1 - clamp(bp, 0, 1)) * 26, 122, 276);
  // wordmark
  const wA = fadeIn(t, B4 + 0.24, 0.4);
  const wY = 412 + (1 - wA) * 16;
  gradText(ctx, 'Lồng tiếng video', 540, wY, 62, 'BVP-X', ['#FFFFFF', '#CFE0FF'], [0, 1], { align: 'center', alpha: wA, shadow: { color: 'rgba(0,0,0,.4)', blur: 14, y: 5 } });
  const tA = fadeIn(t, B4 + 0.34, 0.4);
  txt(ctx, 'Nghe tiếng Việt. Giữ nguyên hình ảnh.', 540, 462 + (1 - tA) * 12, { size: 31, fam: 'BVP-M', color: '#B9CDF5', align: 'center', alpha: tA });

  // huge MIỄN PHÍ 100%
  const hp = inv(t, B4 + 0.42, B4 + 0.86);
  if (hp > 0) {
    const e = easeOutQuint(hp);
    ctx.save();
    ctx.translate(540, 676 + (1 - e) * -30);
    const sc = 1.22 - 0.22 * e;
    ctx.scale(sc, sc);
    ctx.globalAlpha *= clamp(hp * 2.2);
    // glow behind text
    const glowA = 0.55 + 0.2 * Math.sin(t * 2.6);
    ctx.save(); ctx.shadowColor = `rgba(255,178,40,${glowA})`; ctx.shadowBlur = 48; ctx.shadowOffsetY = 0;
    gradText(ctx, 'MIỄN PHÍ 100%', 0, 0, 150, 'Anton', ['#FFF6B8', '#FFD84D', '#FFA51F'], [0, 0.5, 1], { align: 'center' });
    ctx.restore();
    // shine sweep
    ctx.save();
    ctx.globalCompositeOperation = 'source-atop';
    ctx.restore();
    ctx.restore();
    // sparkles
    const sp1 = pop(t, B4 + 0.72, 0.4, 2.2), sp2 = pop(t, B4 + 0.82, 0.4, 2.2);
    if (sp1 > 0) star4(ctx, 104 + Math.sin(t * 1.6) * 4, 606, 24 * clamp(sp1, 0, 1.2), '#FFE873', t * 0.8, 0.95);
    if (sp2 > 0) star4(ctx, 976 + Math.cos(t * 1.4) * 4, 700, 18 * clamp(sp2, 0, 1.2), '#8FE9FF', -t * 0.9, 0.95);
  }

  // \"Không cần API key\" pill
  const kp = pop(t, B4 + 0.88, 0.45, 1.6);
  if (kp > 0) {
    ctx.save();
    ctx.translate(540, 806 + (1 - clamp(kp, 0, 1)) * 18);
    const sc = 0.8 + 0.2 * clamp(kp, 0, 1.08); ctx.scale(sc, sc); ctx.globalAlpha *= clamp(kp * 1.5);
    const label = 'Không cần API key';
    const tw = measure(ctx, label, 38, 'BVP-X');
    const w = tw + 118, h = 74;
    ctx.save(); ctx.shadowColor = 'rgba(34,211,238,.35)'; ctx.shadowBlur = 22; ctx.shadowOffsetY = 8;
    rr(ctx, -w / 2, -h / 2, w, h, h / 2); ctx.fillStyle = 'rgba(10,32,52,.86)'; ctx.fill(); ctx.restore();
    rr(ctx, -w / 2, -h / 2, w, h, h / 2); ctx.strokeStyle = 'rgba(110,231,255,.62)'; ctx.lineWidth = 2.4; ctx.stroke();
    drawKeyOff(ctx, -w / 2 + 52, 0, 34, '#8FF3FF');
    txtC(ctx, label, 34, 1, { size: 38, fam: 'BVP-X', color: '#BDF5FF' });
    ctx.restore();
  }

  // 3 stat tiles
  const tiles = [
    { val: '0đ', valSize: 82, label: 'Miễn phí 100%', sub: 'Không phí ẩn', col: ['#FFE873', '#FFB020'] },
    { val: 'Không cần', valSize: 43, label: 'API key', sub: 'Chạy là xong', col: ['#8FF3FF', '#60A5FA'] },
    { val: 'Web + APK', valSize: 43, label: 'Đa nền tảng', sub: 'Máy tính & điện thoại', col: ['#C4B5FD', '#93C5FD'] },
  ];
  const tw = 300, gap = 26, x0 = 540 - (tw * 3 + gap * 2) / 2, ty = 886, th = 208;
  tiles.forEach((tl, i) => {
    const p = pop(t, B4 + 0.98 + i * 0.14, 0.46, 1.45);
    if (p <= 0) return;
    const x = x0 + i * (tw + gap);
    const sc = 0.78 + 0.22 * clamp(p, 0, 1.08);
    ctx.save();
    ctx.translate(x + tw / 2, ty + th / 2 + (1 - clamp(p, 0, 1)) * 26);
    ctx.scale(sc, sc); ctx.globalAlpha *= clamp(p * 1.5);
    ctx.save(); ctx.shadowColor = 'rgba(0,0,0,.4)'; ctx.shadowBlur = 26; ctx.shadowOffsetY = 12;
    rr(ctx, -tw / 2, -th / 2, tw, th, 28); ctx.fillStyle = 'rgba(18,26,52,.82)'; ctx.fill(); ctx.restore();
    const g = ctx.createLinearGradient(0, -th / 2, 0, th / 2);
    g.addColorStop(0, 'rgba(255,255,255,.10)'); g.addColorStop(1, 'rgba(255,255,255,.03)');
    rr(ctx, -tw / 2, -th / 2, tw, th, 28); ctx.fillStyle = g; ctx.fill();
    rr(ctx, -tw / 2, -th / 2, tw, th, 28); ctx.strokeStyle = 'rgba(150,185,255,.3)'; ctx.lineWidth = 2; ctx.stroke();
    // top accent line
    rr(ctx, -46, -th / 2 + 20, 92, 5, 2.5); ctx.fillStyle = tl.col[1]; ctx.fill();
    ctx.save(); ctx.shadowColor = 'rgba(0,0,0,.3)'; ctx.shadowBlur = 10; ctx.shadowOffsetY = 4;
    const isBig = tl.valSize > 60;
    gradText(ctx, tl.val, 0, isBig ? 14 : 16, tl.valSize, isBig ? 'Anton' : 'BVP-X', tl.col, [0, 1], { align: 'center' });
    ctx.restore();
    txtC(ctx, tl.label, 0, 62, { size: 25, fam: 'BVP-B', color: '#FFFFFF' });
    txtC(ctx, tl.sub, 0, 94, { size: 18.5, fam: 'BVP-M', color: '#A9BBDF' });
    ctx.restore();
  });

  // bottom hint
  const ha = fadeIn(t, B4 + 1.5, 0.4);
  if (ha > 0.01) {
    drawPill(ctx, 'Dùng web hoặc tải APK Android', 540, 1216 + (1 - ha) * 12, { size: 31, fam: 'BVP-B', textColor: '#EAF3FF', bg: 'rgba(255,255,255,.08)', border: 'rgba(255,255,255,.2)', h: 62, padX: 34, alpha: ha });
  }
  ctx.restore();
}

function drawPhase2(ctx, t) {
  const p = inv(t, 35.02, 35.44);
  if (p <= 0) return;
  const e = easeOutQuint(p);
  const a = clamp(p * 1.8);
  ctx.save();
  ctx.globalAlpha = a;
  ctx.translate(0, 12 + (1 - e) * 54);

  // top compact brand + tagline
  const topA = fadeIn(t, 35.06, 0.35);
  drawBrandLine(ctx, t, 152);
  txt(ctx, 'Nghe tiếng Việt. Giữ nguyên hình ảnh.', 540, 222, { size: 26, fam: 'BVP-M', color: '#BFD2FA', align: 'center', alpha: topA });

  // white card
  const cx0 = 72, cy0 = 258, cw = 936, ch = 970;
  const ca = inv(t, 35.02, 35.16);
  const sc = 0.95 + 0.05 * clamp(e, 0, 1.02);
  ctx.save();
  ctx.globalAlpha *= clamp(ca * 1.6);
  ctx.translate(540, cy0 + ch / 2); ctx.scale(sc, sc); ctx.translate(-540, -(cy0 + ch / 2));
  // shadow + base
  ctx.save(); ctx.shadowColor = 'rgba(0,10,40,.55)'; ctx.shadowBlur = 58; ctx.shadowOffsetY = 28;
  rr(ctx, cx0, cy0, cw, ch, 46); ctx.fillStyle = '#ffffff'; ctx.fill(); ctx.restore();
  // subtle top gradient wash
  ctx.save(); rr(ctx, cx0, cy0, cw, ch, 46); ctx.clip();
  const wash = ctx.createLinearGradient(0, cy0, 0, cy0 + 260);
  wash.addColorStop(0, '#F2F7FF'); wash.addColorStop(1, 'rgba(255,255,255,0)');
  ctx.fillStyle = wash; ctx.fillRect(cx0, cy0, cw, 280);
  ctx.restore();
  rr(ctx, cx0, cy0, cw, ch, 46); ctx.strokeStyle = 'rgba(255,255,255,.55)'; ctx.lineWidth = 2; ctx.stroke();

  // mini chip
  const chipP = pop(t, 35.08, 0.4, 1.4);
  if (chipP > 0) {
    const csc = 0.82 + 0.18 * clamp(chipP, 0, 1.08);
    ctx.save(); ctx.translate(540, 312); ctx.scale(csc, csc); ctx.globalAlpha *= clamp(chipP * 1.5);
    drawPill(ctx, 'MIỄN PHÍ 100%  •  KHÔNG CẦN API KEY', 0, 0, { size: 21, fam: 'BVP-B', textColor: '#0757D9', bg: '#E8F2FF', border: '#C4DCFF', h: 44, padX: 26, ls: 0.5 });
    ctx.restore();
  }

  // title
  const t1 = inv(t, 35.08, 35.3), t2 = inv(t, 35.14, 35.38);
  txt(ctx, 'Dùng web hoặc', 540, 396 + (1 - easeOutCubic(t1)) * 16, { size: 56, fam: 'BVP-X', color: COL.text, align: 'center', alpha: t1 });
  if (t2 > 0) {
    ctx.save(); ctx.globalAlpha *= t2; ctx.translate(0, (1 - easeOutCubic(t2)) * 16);
    gradText(ctx, 'tải APK Android', 540, 472, 70, 'BVP-X', ['#0866ff', '#5865f2'], [0, 1], { align: 'center' });
    ctx.restore();
  }

  // QR plate
  const qrP = inv(t, 35.15, 35.58);
  if (qrP > 0) {
    const qs = 0.9 + 0.1 * easeOutBack(clamp(qrP), 1.2);
    ctx.save(); ctx.translate(540, 720); ctx.scale(qs, qs); ctx.translate(-540, -720);
    drawQR(ctx, 540, 720, 11, clamp(qrP * 2), clamp((qrP - 0.08) / 0.8));
    // corner brackets (scanner feel)
    const bx0 = 540 - 216, by0 = 720 - 216, bs = 432, bl = 38;
    ctx.strokeStyle = 'rgba(8,102,255,.75)'; ctx.lineWidth = 7; ctx.lineCap = 'round'; ctx.lineJoin = 'round';
    [[bx0 - 10, by0 - 10, 1, 1], [bx0 + bs + 10, by0 - 10, -1, 1], [bx0 + bs + 10, by0 + bs + 10, -1, -1], [bx0 - 10, by0 + bs + 10, 1, -1]].forEach(([x, y, dx, dy], i) => {
      const pulseQ = 1 + 0.04 * Math.sin(t * 3 + i);
      ctx.beginPath(); ctx.moveTo(x + dx * bl * pulseQ, y); ctx.lineTo(x, y); ctx.lineTo(x, y + dy * bl * pulseQ); ctx.stroke();
    });
    ctx.restore();
  }
  // hint under QR
  const hA = fadeIn(t, 35.38, 0.35);
  txt(ctx, 'Quét mã QR để mở GitHub', 540, 974 + (1 - hA) * 8, { size: 23, fam: 'BVP-M', color: COL.muted, align: 'center', alpha: hA });

  // repo pill
  const rp = pop(t, 35.38, 0.42, 1.4);
  if (rp > 0) {
    const rsc = 0.86 + 0.14 * clamp(rp, 0, 1.06);
    ctx.save(); ctx.translate(540, 1018 + (1 - clamp(rp, 0, 1)) * 12); ctx.scale(rsc, rsc); ctx.globalAlpha *= clamp(rp * 1.5);
    const repo = 'github.com/mquanlk112-lang/dump';
    const tw = measure(ctx, repo, 25, 'BVP-SB');
    const w = tw + 84, h = 54;
    rr(ctx, -w / 2, -h / 2, w, h, h / 2); ctx.fillStyle = '#F1F5FB'; ctx.fill();
    rr(ctx, -w / 2, -h / 2, w, h, h / 2); ctx.strokeStyle = '#D8E2F0'; ctx.lineWidth = 2; ctx.stroke();
    icon(ctx, 'github-dark', -w / 2 + 38, 0, 28);
    txtC(ctx, repo, 20, 1, { size: 25, fam: 'BVP-SB', color: '#1F2937' });
    ctx.restore();
  }

  // CTA button
  const btP = pop(t, 35.46, 0.46, 1.3);
  if (btP > 0) {
    const bsc = 0.88 + 0.12 * clamp(btP, 0, 1.05);
    const bx = 118, by = 1062, bw = 844, bh = 92;
    ctx.save(); ctx.translate(540, by + bh / 2); ctx.scale(bsc, bsc); ctx.translate(-540, -(by + bh / 2));
    ctx.globalAlpha *= clamp(btP * 1.5);
    // glow
    const glp = 0.55 + 0.25 * Math.sin(t * 4.2);
    ctx.save(); ctx.shadowColor = `rgba(8,102,255,${glp})`; ctx.shadowBlur = 34; ctx.shadowOffsetY = 12;
    rr(ctx, bx, by, bw, bh, 28); const g = ctx.createLinearGradient(bx, 0, bx + bw, 0); g.addColorStop(0, '#0866ff'); g.addColorStop(0.55, '#3b6bff'); g.addColorStop(1, '#5865f2'); ctx.fillStyle = g; ctx.fill(); ctx.restore();
    // shine sweep
    ctx.save(); rr(ctx, bx, by, bw, bh, 28); ctx.clip();
    const shx = lerp(bx - 120, bx + bw + 80, ((t - 35.9) * 0.42) % 1);
    const sg = ctx.createLinearGradient(shx, 0, shx + 90, 0); sg.addColorStop(0, 'rgba(255,255,255,0)'); sg.addColorStop(0.5, 'rgba(255,255,255,.34)'); sg.addColorStop(1, 'rgba(255,255,255,0)');
    ctx.fillStyle = sg; ctx.save(); ctx.transform(1, 0, -0.35, 1, 60, 0); ctx.fillRect(shx, by, 90, bh); ctx.restore(); ctx.restore();
    ctx.save(); rr(ctx, bx, by, bw, bh, 28); ctx.strokeStyle = 'rgba(255,255,255,.32)'; ctx.lineWidth = 2; ctx.stroke(); ctx.restore();
    drawDownloadIcon(ctx, bx + bw / 2 - 196, by + bh / 2, 34, '#fff', 4);
    txtC(ctx, 'Tải về & dùng ngay', bx + bw / 2 + 28, by + bh / 2 + 2, { size: 39, fam: 'BVP-X', color: '#fff', shadow: { color: 'rgba(0,20,80,.35)', blur: 8, y: 3 } });
    ctx.restore();
  }

  // APK metadata
  const mA = fadeIn(t, 35.58, 0.38);
  if (mA > 0) {
    const meta = 'APK 2.4.2  •  Android 7.0+  •  Miễn phí 100%';
    const tw = measure(ctx, meta, 21.5, 'BVP-M');
    const startX = 540 - (tw + 30) / 2;
    icon(ctx, 'android-green', startX + 11, 1196, 23, mA);
    txt(ctx, meta, startX + 30, 1196, { size: 21.5, fam: 'BVP-M', color: COL.muted, alpha: mA });
  }
  ctx.restore();

  // benefit tiles under card
  const benefits = [
    { t: '7 giọng đọc', s: 'Nam · Nữ · Cao · Trầm', c: '#FFD23F' },
    { t: 'Không giới hạn', s: 'Video dài cả tiếng', c: '#6EE7FF' },
    { t: 'Không cần root', s: 'Bong bóng nổi Android', c: '#7DF5B8' },
  ];
  const bw = 300, bgap = 26, bx0 = 540 - (bw * 3 + bgap * 2) / 2, by0 = 1266, bh = 104;
  benefits.forEach((b, i) => {
    const p2 = pop(t, 35.72 + i * 0.1, 0.42, 1.4);
    if (p2 <= 0) return;
    const x = bx0 + i * (bw + bgap);
    const sc2 = 0.8 + 0.2 * clamp(p2, 0, 1.06);
    ctx.save(); ctx.translate(x + bw / 2, by0 + bh / 2 + (1 - clamp(p2, 0, 1)) * 14); ctx.scale(sc2, sc2); ctx.globalAlpha *= clamp(p2 * 1.5) * a;
    rr(ctx, -bw / 2, -bh / 2, bw, bh, 26); ctx.fillStyle = 'rgba(255,255,255,.085)'; ctx.fill();
    rr(ctx, -bw / 2, -bh / 2, bw, bh, 26); ctx.strokeStyle = 'rgba(255,255,255,.17)'; ctx.lineWidth = 1.8; ctx.stroke();
    circle(ctx, -bw / 2 + 38, 0, 12, b.c);
    drawCheck(ctx, -bw / 2 + 38, 0, 12, 'rgba(0,0,0,0)', '#0B1220', 1, 3.2);
    txt(ctx, b.t, -bw / 2 + 64, -6, { size: 25, fam: 'BVP-X', color: '#fff' });
    txt(ctx, b.s, -bw / 2 + 64, 25, { size: 17, fam: 'BVP-M', color: '#AEC0E4' });
    ctx.restore();
  });
  const fA = fadeIn(t, 35.96, 0.42);
  if (fA > 0) {
    txt(ctx, 'Lồng tiếng video  •  Nghe tiếng Việt, giữ nguyên hình ảnh', 540, 1436, { size: 22, fam: 'BVP-M', color: '#9DB3DD', align: 'center', alpha: fA * a });
  }
  ctx.restore();
}

function drawDecor(ctx, t) {
  // faint rays + rings for CTA
  const cx = 540, cy = 520;
  ctx.save(); ctx.globalCompositeOperation = 'screen';
  for (let i = 0; i < 12; i++) {
    const a = (i / 12) * Math.PI * 2 + t * 0.06;
    const w = 0.07 + 0.02 * (i % 3);
    const g = ctx.createRadialGradient(cx, cy, 80, cx, cy, 1300);
    g.addColorStop(0, 'rgba(120,180,255,.10)'); g.addColorStop(1, 'rgba(120,180,255,0)');
    ctx.fillStyle = g; ctx.beginPath(); ctx.moveTo(cx, cy); ctx.arc(cx, cy, 1350, a - w, a + w); ctx.closePath(); ctx.fill();
  }
  ctx.restore();
  // soft rings behind
  for (let k = 0; k < 2; k++) circle(ctx, cx, cy, 360 + k * 150 + Math.sin(t * 0.6 + k) * 10, null, 'rgba(140,190,255,.07)', 2);
}

function drawScene5(ctx, t) {
  drawBackdrop(ctx, t, 's5', { rays: { x: 540, y: 560, count: 14, color: '#7cc4ff', alpha: 0.05 } });
  drawDecor(ctx, t);
  drawPhase1(ctx, t);
  drawPhase2(ctx, t);
  // light sweep at end
  const sweep = inv(t, 38.9, 39.5);
  if (sweep > 0 && sweep < 1) {
    ctx.save(); ctx.globalCompositeOperation = 'screen';
    const sx = lerp(-300, 1400, sweep);
    const g = ctx.createLinearGradient(sx, 0, sx + 220, 0); g.addColorStop(0, 'rgba(255,255,255,0)'); g.addColorStop(0.5, 'rgba(190,225,255,.18)'); g.addColorStop(1, 'rgba(255,255,255,0)');
    ctx.fillStyle = g; ctx.save(); ctx.transform(1, 0, -0.35, 1, 0, 0); ctx.fillRect(sx, 0, 220, H * 1.5); ctx.restore(); ctx.restore();
  }
}

module.exports = { drawScene5, drawQR, qr, N };
