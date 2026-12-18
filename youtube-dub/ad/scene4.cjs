'use strict';
const L = require('./lib.cjs');
const { W, H, B3, B4, COL, txt, txtC, gradText, drawPill, drawBackdrop, drawHeader, drawWave, rr, circle, tri, measure, fadeIn, inv, clamp, lerp, easeOutBack, easeOutQuint, easeOutCubic, easeInOutCubic, rgba, pop, pulse, drawCheck, drawHeart, drawComment, drawShare, drawDownloadIcon, drawBrand, icon, shadowFn } = L;
const { drawCoastScene } = require('./art.cjs');

const ACT = 25.78;   // bubble activates -> Vietnamese
const TAP = 25.44;

function drawPhone(ctx, t) {
  const enter = easeOutQuint(inv(t, B3 + 0.06, B3 + 0.58));
  const a = clamp(enter * 1.5);
  if (a <= 0.001) return;
  const pw = 500, ph = 916, cx = 540, top = 470;
  ctx.save();
  ctx.globalAlpha = a;
  ctx.translate(cx, top + ph / 2 + (1 - enter) * 44);
  const sc = 0.94 + 0.06 * clamp(enter, 0, 1.03);
  ctx.scale(sc, sc);
  ctx.translate(-pw / 2, -ph / 2);
  // glow
  const gl = ctx.createRadialGradient(pw / 2, ph * 0.45, 120, pw / 2, ph * 0.45, 520);
  gl.addColorStop(0, 'rgba(8,102,255,.36)'); gl.addColorStop(0.6, 'rgba(20,184,166,.16)'); gl.addColorStop(1, 'rgba(0,0,0,0)');
  ctx.fillStyle = gl; ctx.fillRect(-220, -140, pw + 440, ph + 280);

  // body
  ctx.save(); ctx.shadowColor = 'rgba(0,0,0,.62)'; ctx.shadowBlur = 56; ctx.shadowOffsetY = 28;
  rr(ctx, 0, 0, pw, ph, 68); ctx.fillStyle = '#0A0D15'; ctx.fill(); ctx.restore();
  const fg = ctx.createLinearGradient(0, 0, pw, ph);
  fg.addColorStop(0, '#7A8499'); fg.addColorStop(0.25, '#232A38'); fg.addColorStop(0.6, '#11151E'); fg.addColorStop(1, '#5A6478');
  rr(ctx, 0, 0, pw, ph, 68); ctx.strokeStyle = fg; ctx.lineWidth = 5; ctx.stroke();
  // side buttons
  rr(ctx, pw - 2, 170, 6, 100, 3); ctx.fillStyle = '#4B5567'; ctx.fill();
  rr(ctx, -4, 140, 6, 56, 3); ctx.fillStyle = '#4B5567'; ctx.fill();
  rr(ctx, -4, 212, 6, 84, 3); ctx.fillStyle = '#4B5567'; ctx.fill();

  // screen
  const sx = 16, sy = 16, sw = pw - 32, sh = ph - 32, sr = 54;
  ctx.save(); rr(ctx, sx, sy, sw, sh, sr); ctx.clip();
  // video scene
  drawCoastScene(ctx, sx, sy, sw, sh, t);
  // overlays for readability
  let og = ctx.createLinearGradient(0, sy, 0, sy + 190);
  og.addColorStop(0, 'rgba(4,10,24,.68)'); og.addColorStop(1, 'rgba(4,10,24,0)');
  ctx.fillStyle = og; ctx.fillRect(sx, sy, sw, 190);
  og = ctx.createLinearGradient(0, sy + sh - 380, 0, sy + sh);
  og.addColorStop(0, 'rgba(4,10,24,0)'); og.addColorStop(1, 'rgba(4,10,24,.85)');
  ctx.fillStyle = og; ctx.fillRect(sx, sy + sh - 380, sw, 380);

  // status bar
  txt(ctx, '22:15', sx + 30, sy + 40, { size: 19, fam: 'BVP-B', color: '#fff' });
  // battery + signal
  ctx.save();
  rr(ctx, sx + sw - 70, sy + 27, 34, 17, 5); ctx.strokeStyle = 'rgba(255,255,255,.9)'; ctx.lineWidth = 2; ctx.stroke();
  rr(ctx, sx + sw - 67, sy + 30, 24, 11, 2.5); ctx.fillStyle = '#fff'; ctx.fill();
  rr(ctx, sx + sw - 35, sy + 32, 3, 7, 1.5); ctx.fillStyle = 'rgba(255,255,255,.9)'; ctx.fill();
  for (let i = 0; i < 4; i++) { rr(ctx, sx + sw - 124 + i * 9, sy + 40 - (i + 1) * 4, 5, (i + 1) * 4, 1.5); ctx.fillStyle = 'rgba(255,255,255,.92)'; ctx.fill(); }
  ctx.restore();
  // dynamic island
  rr(ctx, sx + sw / 2 - 64, sy + 14, 128, 34, 17); ctx.fillStyle = '#05070C'; ctx.fill();

  // platform tabs
  const platforms = [0, 1, 0, 1, 0];
  const seg = Math.floor(clamp((t - (B3 + 0.35)) / 1.32, 0, 4.999));
  const activeTab = t < B3 + 0.35 ? 0 : platforms[seg];
  const tabY = sy + 95, tabW = 140, tabGap = 8, tabX0 = sx + sw / 2 - tabW - tabGap / 2;
  rr(ctx, tabX0 - 8, tabY - 25, tabW * 2 + tabGap + 16, 50, 25); ctx.fillStyle = 'rgba(6,10,22,.55)'; ctx.fill();
  ctx.strokeStyle = 'rgba(255,255,255,.14)'; ctx.lineWidth = 1.4; ctx.stroke();
  [['YouTube', 'youtube-white', 'youtube-red'], ['TikTok', 'tiktok-white', 'tiktok-black']].forEach((p, i) => {
    const x = tabX0 + i * (tabW + tabGap), y = tabY - 21;
    const act = i === activeTab;
    if (act) { rr(ctx, x, y, tabW, 42, 21); ctx.fillStyle = i === 0 ? '#FF3B3B' : '#ffffff'; ctx.fill(); }
    const ic = act ? p[2] : p[1];
    icon(ctx, ic, x + 34, tabY, 22);
    txtC(ctx, p[0], x + 90, tabY, { size: 21, fam: 'BVP-B', color: act ? (i === 0 ? '#fff' : '#101218') : '#fff' });
  });

  // right action rail
  const railX = sx + sw - 42;
  // avatar
  const ag = ctx.createLinearGradient(railX - 28, 372, railX + 28, 428); ag.addColorStop(0, '#22d3ee'); ag.addColorStop(1, '#5865f2');
  circle(ctx, railX, 400, 27, ag, '#fff', 2.5);
  txtC(ctx, 'V', railX, 400, { size: 26, fam: 'BVP-X', color: '#fff' });
  circle(ctx, railX, 430, 10, '#ff3b5c', '#fff', 2);
  tri(ctx, railX, 430, 4.5, '#fff', 0);
  // heart
  const liked = t > 27.0;
  drawHeart(ctx, railX, 496, 38, liked ? '#ff4d6d' : '#fff');
  txtC(ctx, '12,8K', railX, 530, { size: 17, fam: 'BVP-B', color: '#fff', shadow: { color: 'rgba(0,0,0,.5)', blur: 6, y: 2 } });
  drawComment(ctx, railX, 580, 35, '#fff');
  txtC(ctx, '340', railX, 614, { size: 17, fam: 'BVP-B', color: '#fff', shadow: { color: 'rgba(0,0,0,.5)', blur: 6, y: 2 } });
  drawShare(ctx, railX, 658, 36, '#fff');
  txtC(ctx, '88', railX, 692, { size: 17, fam: 'BVP-B', color: '#fff', shadow: { color: 'rgba(0,0,0,.5)', blur: 6, y: 2 } });

  // bottom-left caption + translated subtitle
  const act = t >= ACT;
  txt(ctx, '@vutru.travel', sx + 24, 646, { size: 23, fam: 'BVP-X', color: '#fff', shadow: { color: 'rgba(0,0,0,.6)', blur: 8, y: 3 } });
  txt(ctx, act ? 'Bình minh trên vịnh Nha Trang' : 'Sunrise at Nha Trang bay', sx + 24, 676, { size: 19, fam: 'BVP-M', color: 'rgba(255,255,255,.92)', shadow: { color: 'rgba(0,0,0,.6)', blur: 8, y: 3 } });
  // subtitle pill band
  const subA = act ? fadeIn(t, ACT, 0.22) : 1;
  const subT = act ? 'Bình minh trên vịnh đẹp quá!' : 'This sunrise is unreal!';
  const SCX = sx + sw / 2;
  const subY = 738;
  if (act) {
    const wSub = measure(ctx, subT, 27, 'BVP-B') + 36;
    rr(ctx, SCX - wSub / 2, subY - 28, wSub, 50, 15); ctx.fillStyle = 'rgba(6,10,22,.55)'; ctx.fill();
  }
  txt(ctx, subT, SCX, subY + 1, { size: 27, fam: 'BVP-B', color: act ? '#FFE873' : '#fff', align: 'center', stroke: 'rgba(6,10,22,.92)', strokeW: 7, alpha: subA });
  if (act) {
    // speaking waveform under subtitle
    drawWave(ctx, SCX - 110, 770, 220, 20, 22, t, '#6EE7FF', { speed: 6.5, amp: 0.9, seed: 0.7, minH: 3, alpha: fadeIn(t, ACT + 0.05, 0.25) });
  } else {
    // muted indicator
    circle(ctx, SCX, 770, 15, 'rgba(6,10,22,.55)');
    txtC(ctx, 'EN', SCX, 770, { size: 14, fam: 'BVP-B', color: '#fff' });
  }

  // screen inner border
  rr(ctx, sx, sy, sw, sh, sr); ctx.strokeStyle = 'rgba(255,255,255,.13)'; ctx.lineWidth = 2; ctx.stroke();
  // notch/island accent
  ctx.restore();
  ctx.restore();
}

function drawBubble(ctx, t) {
  const p = pop(t, B3 + 0.22, 0.46, 2.0);
  if (p <= 0) return;
  const bx = 828, by = 846 + Math.sin(t * 2.0) * 6;
  const act = t >= ACT;
  const busy = t >= TAP && t < ACT;
  ctx.save();
  ctx.translate(bx, by);
  const press = pulse(t, TAP, TAP + 0.2);
  const sc = (0.5 + 0.5 * clamp(p, 0, 1.1)) * (1 - 0.13 * press) * (act ? 1 + 0.05 * Math.sin(clamp((t - ACT) / 0.4) * Math.PI) : 1);
  ctx.scale(sc, sc);
  ctx.globalAlpha = clamp(p * 1.5);
  // pulse rings when active
  if (act) {
    for (let k = 0; k < 2; k++) {
      const ph = ((t - ACT) * 0.9 + k * 0.5) % 1;
      circle(ctx, 0, 0, 62 + ph * 56, null, `rgba(52,211,153,${(1 - ph) * 0.55})`, 4);
    }
  }
  // shadow
  ctx.save(); ctx.shadowColor = act ? 'rgba(34,197,94,.65)' : busy ? 'rgba(255,210,63,.6)' : 'rgba(8,102,255,.65)'; ctx.shadowBlur = 34; ctx.shadowOffsetY = 12;
  const g = ctx.createLinearGradient(-62, -62, 62, 62);
  if (busy) { g.addColorStop(0, '#FFE066'); g.addColorStop(1, '#FFB020'); }
  else if (act) { g.addColorStop(0, '#3EE08A'); g.addColorStop(1, '#12A36B'); }
  else { g.addColorStop(0, '#2B8BFF'); g.addColorStop(1, '#0757D9'); }
  circle(ctx, 0, 0, 64, g); ctx.restore();
  circle(ctx, 0, 0, 64, null, 'rgba(255,255,255,.55)', 4);
  circle(ctx, 0, 0, 54, null, 'rgba(255,255,255,.18)', 2);
  if (busy) {
    // rotating spinner ring
    ctx.save(); ctx.strokeStyle = 'rgba(21,23,28,.82)'; ctx.lineWidth = 6; ctx.lineCap = 'round';
    const a = (t - TAP) * 9;
    ctx.beginPath(); ctx.arc(0, 0, 50, a, a + Math.PI * 1.1); ctx.stroke(); ctx.restore();
    txtC(ctx, 'VI', 0, 2, { size: 50, fam: 'BVP-X', color: '#1A1C22' });
  } else {
    txtC(ctx, 'VI', 0, 2, { size: 50, fam: 'BVP-X', color: '#fff' });
  }
  // small badge top-right
  if (act) { drawCheck(ctx, 46, -44, 18, '#fff', '#12A36B', 1, 4.2); }
  ctx.restore();

  // floating label "Bong bóng nổi" with pointer line before panel shows
  const la = fadeIn(t, B3 + 0.42, 0.3) * (1 - inv(t, ACT + 0.45, ACT + 0.75));
  if (la > 0.01) {
    const ly = 944 + Math.sin(t * 1.8) * 3;
    drawPill(ctx, 'Bong bóng nổi', 858, ly, { size: 21, fam: 'BVP-B', textColor: '#EAF6FF', bg: 'rgba(10,16,30,.78)', border: 'rgba(125,211,252,.5)', h: 42, padX: 20, alpha: la });
  }
}

function drawPanel(ctx, t) {
  const p = inv(t, ACT - 0.02, ACT + 0.44);
  if (p <= 0) return;
  const e = easeOutQuint(p);
  const a = clamp(p * 1.6);
  const x = 46, y = 1252, w = 706, h = 252;
  ctx.save();
  ctx.globalAlpha = a;
  ctx.translate(0, (1 - e) * 36);
  // outer shadow
  ctx.save(); ctx.shadowColor = 'rgba(0,0,0,.55)'; ctx.shadowBlur = 40; ctx.shadowOffsetY = 18;
  rr(ctx, x, y, w, h, 32); ctx.fillStyle = 'rgba(15,18,29,.95)'; ctx.fill(); ctx.restore();
  // glass gradient
  const g = ctx.createLinearGradient(x, y, x + w, y + h);
  g.addColorStop(0, 'rgba(36,44,68,.92)'); g.addColorStop(0.55, 'rgba(20,24,38,.94)'); g.addColorStop(1, 'rgba(15,20,34,.96)');
  rr(ctx, x, y, w, h, 32); ctx.fillStyle = g; ctx.fill();
  rr(ctx, x, y, w, h, 32); ctx.strokeStyle = 'rgba(140,180,255,.28)'; ctx.lineWidth = 1.8; ctx.stroke();

  // header row
  drawBrand(ctx, x + 34, y + 38, 36, 1);
  txt(ctx, 'Đang lồng tiếng', x + 62, y + 47, { size: 27, fam: 'BVP-X', color: '#fff' });
  // live pulse dot
  const dotPulse = 1 + 0.25 * Math.sin(t * 6);
  const liveDotX = x + 62 + measure(ctx, 'Đang lồng tiếng', 27, 'BVP-X') + 20;
  circle(ctx, liveDotX, y + 38, 6.5 * dotPulse, '#34D399');
  txt(ctx, 'YouTube', x + w - 106, y + 45, { size: 19, fam: 'BVP-B', color: '#7DD3FC' });
  icon(ctx, 'youtube-red', x + w - 130, y + 37, 24);
  // platform chip right maybe not needed
  // divider
  ctx.fillStyle = 'rgba(255,255,255,.09)'; ctx.fillRect(x + 26, y + 68, w - 52, 1.5);

  // voice button / chips
  const chipY = y + 84;
  rr(ctx, x + 26, chipY, 392, 52, 16); ctx.fillStyle = 'rgba(255,255,255,.09)'; ctx.fill();
  ctx.strokeStyle = 'rgba(255,255,255,.16)'; ctx.lineWidth = 1.4; ctx.stroke();
  // tiny voice avatar
  const vg = ctx.createLinearGradient(x + 40, chipY + 8, x + 74, chipY + 44); vg.addColorStop(0, '#1874ff'); vg.addColorStop(1, '#5865f2');
  circle(ctx, x + 52, chipY + 26, 16, vg);
  txtC(ctx, 'H', x + 52, chipY + 26, { size: 17, fam: 'BVP-X', color: '#fff' });
  txt(ctx, 'Giọng: Nữ — HoaiMy', x + 78, chipY + 33, { size: 22, fam: 'BVP-B', color: '#fff' });
  // "đổi" mini badge
  rr(ctx, x + 342, chipY + 12, 62, 28, 14); ctx.fillStyle = 'rgba(88,101,242,.36)'; ctx.fill();
  txtC(ctx, 'đổi', x + 373, chipY + 26, { size: 16.5, fam: 'BVP-B', color: '#C7D2FE' });
  // stop button
  rr(ctx, x + 434, chipY, 104, 52, 16); ctx.fillStyle = 'rgba(255,255,255,.07)'; ctx.fill();
  ctx.strokeStyle = 'rgba(255,255,255,.16)'; ctx.lineWidth = 1.4; ctx.stroke();
  rr(ctx, x + 454, chipY + 19, 14, 14, 3); ctx.fillStyle = '#FF8FA3'; ctx.fill();
  txtC(ctx, 'Dừng', x + 496, chipY + 26, { size: 21, fam: 'BVP-B', color: '#EAF0FF' });

  // levels row
  const ly = y + 172;
  const cols = [
    { label: 'Giọng gốc', val: '15%', frac: 0.15, col: '#93A3BC', bg: 'rgba(255,255,255,.12)', x: x + 28, w: 204 },
    { label: 'Tiếng Việt', val: '100%', frac: 1.0, col: '#6EE7FF', bg: 'rgba(110,231,255,.16)', x: x + 266, w: 252 },
  ];
  cols.forEach((c, i) => {
    txt(ctx, c.label, c.x, ly, { size: 17.5, fam: 'BVP-M', color: '#AEB9CF' });
    txt(ctx, c.val, c.x + c.w, ly, { size: 19, fam: 'BVP-X', color: i === 1 ? '#6EE7FF' : '#AEB9CF', align: 'right' });
    rr(ctx, c.x, ly + 14, c.w, 12, 6); ctx.fillStyle = c.bg; ctx.fill();
    const grow = easeOutCubic(inv(t, ACT + 0.28 + i * 0.12, ACT + 0.86 + i * 0.12));
    const fw = Math.max(8, c.w * c.frac * grow);
    rr(ctx, c.x, ly + 14, fw, 12, 6); ctx.fillStyle = c.col; ctx.fill();
    // knob
    if (grow > 0.05) circle(ctx, c.x + fw, ly + 20, 8, '#fff', 'rgba(10,14,24,.45)', 2.5);
  });
  // speaking wave across right lower
  drawWave(ctx, x + 536, ly + 12, 142, 26, 16, t, '#6EE7FF', { speed: 6.2, amp: 0.85, seed: 1.1, minH: 3, alpha: clamp(inv(t, ACT + 0.35, ACT + 0.65)) });
  ctx.restore();
}

function drawChips(ctx, t) {
  const a = fadeIn(t, ACT + 0.22, 0.38);
  if (a <= 0.01) return;
  const labels = ['Không cần root', 'Không cần Shizuku', 'Tải APK Android'];
  const gap = 14, padX = 20, h = 56, size = 24;
  const ws = labels.map((s, i) => measure(ctx, s, size, 'BVP-B') + padX * 2 + (i < 2 ? 32 : 30));
  const total = ws.reduce((p, c) => p + c, 0) + gap * 2;
  let x = 540 - total / 2;
  ctx.save(); ctx.globalAlpha = a; ctx.translate(0, (1 - a) * 14);
  labels.forEach((s, i) => {
    const isCta = i === 2;
    rr(ctx, x, 1562, ws[i], h, h / 2);
    if (isCta) { const g = ctx.createLinearGradient(x, 0, x + ws[i], 0); g.addColorStop(0, '#0866ff'); g.addColorStop(1, '#5865f2'); ctx.fillStyle = g; ctx.fill(); }
    else { ctx.fillStyle = 'rgba(255,255,255,.08)'; ctx.fill(); ctx.strokeStyle = 'rgba(255,255,255,.18)'; ctx.lineWidth = 1.6; ctx.stroke(); }
    if (i < 2) drawCheck(ctx, x + 28, 1590, 11, 'rgba(52,211,153,.25)', '#6EE7A8', 1, 3.2);
    else icon(ctx, 'android-green', x + 27, 1589, 24);
    txtC(ctx, s, x + ws[i] / 2 + (i < 2 ? 14 : 12), 1590, { size, fam: 'BVP-B', color: isCta ? '#fff' : '#EAF2FF' });
    x += ws[i] + gap;
  });
  ctx.restore();
}

function drawScene4(ctx, t) {
  drawBackdrop(ctx, t, 's4');
  drawHeader(ctx, t, B3, 'APP ANDROID');
  // kicker
  const kA = fadeIn(t, B3 + 0.1, 0.35);
  if (kA > 0) drawPill(ctx, 'APP ANDROID  •  BONG BÓNG NỔI', 540, 208, { size: 25, fam: 'BVP-B', textColor: '#EAF6FF', bg: 'rgba(8,102,255,.26)', border: 'rgba(120,200,255,.55)', h: 46, padX: 28, alpha: kA });
  // headline
  const hp1 = inv(t, B3 + 0.14, B3 + 0.48);
  if (hp1 > 0) { const e = easeOutQuint(hp1); ctx.save(); ctx.translate(540, 326); ctx.scale(1.12 - 0.12 * e, 1.12 - 0.12 * e); ctx.globalAlpha *= clamp(hp1 * 2); ctx.shadowColor = 'rgba(0,0,0,.45)'; ctx.shadowBlur = 18; ctx.shadowOffsetY = 7; gradText(ctx, 'HÌNH GIỮ NGUYÊN', 0, 0, 76, 'Anton', ['#FFFFFF', '#D6E4FF'], [0, 1], { align: 'center' }); ctx.restore(); }
  const hp2 = inv(t, B3 + 0.22, B3 + 0.58);
  if (hp2 > 0) { const e = easeOutQuint(hp2); ctx.save(); ctx.translate(540, 432); ctx.scale(1.12 - 0.12 * e, 1.12 - 0.12 * e); ctx.globalAlpha *= clamp(hp2 * 2); ctx.shadowColor = 'rgba(0,0,0,.45)'; ctx.shadowBlur = 20; ctx.shadowOffsetY = 8; gradText(ctx, 'TIẾNG VIỆT TỰ CHẠY', 0, 0, 84, 'Anton', ['#FFE873', '#6EE7FF', '#8CF5C8'], [0, 0.5, 1], { align: 'center' }); ctx.restore(); }

  drawPhone(ctx, t);
  drawBubble(ctx, t);
  drawPanel(ctx, t);
  // early bottom hint before chips/panel arrive
  const ea = fadeIn(t, B3 + 0.34, 0.32) * (1 - inv(t, ACT + 0.02, ACT + 0.24));
  if (ea > 0.01) drawPill(ctx, 'Bong bóng nổi  •  nghe tiếng Việt khi xem video', 540, 1588 + (1 - ea) * 10, { size: 25, fam: 'BVP-SB', textColor: '#EAF2FF', bg: 'rgba(255,255,255,.08)', border: 'rgba(255,255,255,.17)', h: 56, padX: 30, alpha: ea });
  drawChips(ctx, t);

  // small tap ring near bubble
  const tapP = inv(t, TAP, TAP + 0.4);
  if (tapP > 0 && tapP < 1) {
    ctx.save(); ctx.globalAlpha = (1 - tapP) * 0.9; ctx.strokeStyle = '#FFE873'; ctx.lineWidth = 5;
    ctx.beginPath(); ctx.arc(828, 846, 72 + tapP * 46, 0, Math.PI * 2); ctx.stroke(); ctx.restore();
  }
}

module.exports = { drawScene4 };
