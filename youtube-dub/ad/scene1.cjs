'use strict';
const L = require('./lib.cjs');
const { W, H, COL, txt, txtC, gradText, drawPill, drawBackdrop, drawWave, drawHeart, rr, fillRR, circle, tri, measure, fadeIn, inv, clamp, lerp, easeOutBack, easeOutQuint, easeOutCubic, rgba, pop } = L;
const { drawMountainScene } = require('./art.cjs');

function star4(ctx, cx, cy, r, color, rot = 0, alpha = 1) {
  ctx.save(); ctx.globalAlpha *= alpha; ctx.translate(cx, cy); ctx.rotate(rot); ctx.fillStyle = color; ctx.beginPath();
  for (let i = 0; i < 8; i++) { const a = (i / 8) * Math.PI * 2, rr2 = i % 2 === 0 ? r : r * 0.34; ctx.lineTo(Math.cos(a) * rr2, Math.sin(a) * rr2); }
  ctx.closePath(); ctx.fill(); ctx.restore();
}

function speechBubble(ctx, x, y, w, h, rot, popP, label, labelColor, text, t, side = 'left') {
  if (popP <= 0) return;
  ctx.save();
  const cx = x + w / 2, cy = y + h / 2;
  ctx.translate(cx, cy + Math.sin(t * 1.8 + x) * 4); ctx.rotate(rot * Math.PI / 180);
  const sc = 0.55 + 0.45 * popP; ctx.scale(sc, sc); ctx.globalAlpha *= clamp(popP * 1.4);
  ctx.shadowColor = 'rgba(0,0,0,.45)'; ctx.shadowBlur = 22; ctx.shadowOffsetY = 10;
  rr(ctx, -w / 2, -h / 2, w, h, 28); ctx.fillStyle = '#fff'; ctx.fill();
  ctx.shadowColor = 'transparent';
  // tail
  ctx.beginPath();
  if (side === 'left') { ctx.moveTo(-w / 2 + 28, h / 2 - 4); ctx.lineTo(-w / 2 + 10, h / 2 + 24); ctx.lineTo(-w / 2 + 58, h / 2 - 2); }
  else { ctx.moveTo(w / 2 - 28, h / 2 - 4); ctx.lineTo(w / 2 - 10, h / 2 + 24); ctx.lineTo(w / 2 - 58, h / 2 - 2); }
  ctx.closePath(); ctx.fillStyle = '#fff'; ctx.fill();
  // label dot
  rr(ctx, -w / 2 + 20, -h / 2 + 18, 52, 28, 14); ctx.fillStyle = labelColor; ctx.fill();
  txtC(ctx, label, -w / 2 + 46, -h / 2 + 33, { size: 17, fam: 'BVP-X', color: '#fff' });
  txt(ctx, text, 0, 18, { size: Math.min(38, L.fitSize(ctx, text, 38, 'BVP-X', w - 44)), fam: 'BVP-X', color: '#15171c', align: 'center' });
  ctx.restore();
}

function drawScene1(ctx, t) {
  drawBackdrop(ctx, t, 's1');

  // Big dim question marks in background
  const qs = [[118, 742, 155, '#FFD23F', -16, 0.92], [956, 688, 130, '#7dd3fc', 14, 0.85], [112, 1210, 110, '#ff8fa3', 18, 0.75], [968, 1470, 120, '#a5b4fc', -12, 0.7]];
  for (let i = 0; i < qs.length; i++) {
    const [x, y, s, c, rot, a] = qs[i];
    const p = clamp(easeOutBack(inv(t, 0.65 + i * 0.12, 1.05 + i * 0.12)));
    if (p <= 0) continue;
    ctx.save(); ctx.translate(x, y + Math.sin(t * 1.5 + i) * 10); ctx.rotate((rot + Math.sin(t * 0.8 + i) * 5) * Math.PI / 180); ctx.scale(p, p);
    txt(ctx, '?', 0, 0, { size: s, fam: 'Anton', color: c, align: 'center', baseline: 'middle', alpha: a, shadow: { color: 'rgba(0,0,0,.4)', blur: 18, y: 8 } });
    ctx.restore();
  }

  // Kicker
  const kA = fadeIn(t, 0.12, 0.38);
  if (kA > 0) {
    ctx.save(); ctx.globalAlpha = kA;
    const p = (1 - easeOutQuint(inv(t, 0.12, 0.55))) * -22;
    ctx.translate(0, p);
    drawPill(ctx, 'VIDEO NƯỚC NGOÀI  •  KHÓ HIỂU?', 540, 146, { size: 28, fam: 'BVP-B', textColor: '#EAF1FF', bg: 'rgba(255,255,255,.08)', border: 'rgba(255,255,255,.18)', h: 56, padX: 30 });
    ctx.restore();
  }

  // Headline
  const hp = inv(t, 0.48, 0.95);
  if (hp > 0) {
    const e = easeOutQuint(hp);
    let jx = 0, jy = 0;
    if (t > 0.98 && t < 1.1) jx = Math.sin(t * 190) * 10;
    if (t > 1.52 && t < 1.6) jx = Math.sin(t * 220) * 7;
    ctx.save();
    ctx.translate(540 + jx, 404 + jy + (1 - e) * -24); ctx.scale(1.28 - 0.28 * e, 1.28 - 0.28 * e);
    ctx.globalAlpha = clamp(hp * 2.2);
    ctx.shadowColor = 'rgba(0,0,0,.55)'; ctx.shadowBlur = 26; ctx.shadowOffsetY = 12;
    gradText(ctx, 'KHÔNG HIỂU?', 0, 0, 198, 'Anton', ['#FFFFFF', '#D9E6FF'], [0, 1], { align: 'center' });
    ctx.restore();
    ctx.save(); ctx.translate(540, 318); ctx.globalAlpha = clamp((t - 0.88) / 0.2) * fadeIn(t, 0.9, 0.2);
    ctx.translate(0, 0); ctx.restore();
  }
  // "???" sticker
  const sp = pop(t, 1.05, 0.42, 2.2);
  if (sp > 0) {
    ctx.save(); ctx.translate(968, 164 + Math.sin(t * 2.1) * 5); ctx.rotate((12 + Math.sin(t * 1.6) * 4) * Math.PI / 180); ctx.scale(sp, sp);
    txt(ctx, '???', 0, 0, { size: 68, fam: 'Anton', color: '#FFD23F', align: 'center', baseline: 'middle', shadow: { color: 'rgba(0,0,0,.5)', blur: 12, y: 5 } });
    ctx.restore();
  }

  // Subline
  const sA = fadeIn(t, 0.72, 0.4);
  txt(ctx, 'Xem video nước ngoài mà không hiểu họ nói gì?', 540, 504 + (1 - sA) * 14, { size: 33, fam: 'BVP-SB', color: '#C9D6F2', align: 'center', alpha: sA });

  // Phone mockup
  const ph = easeOutBack(inv(t, 0.04, 0.72), 1.05);
  const phA = fadeIn(t, 0.02, 0.22);
  if (phA > 0) {
    const pw = 430, phh = 820;
    const cx = 540, cy = 1136 + (1 - ph) * 60;
    const rot = lerp(-5, -3.2, clamp(ph)) * Math.PI / 180 + Math.sin(t * 1.3) * 0.008;
    // glow
    const gl = ctx.createRadialGradient(cx, cy + 20, 80, cx, cy + 20, 560);
    gl.addColorStop(0, 'rgba(88,101,242,.42)'); gl.addColorStop(0.5, 'rgba(255,77,109,.2)'); gl.addColorStop(1, 'rgba(0,0,0,0)');
    ctx.fillStyle = gl; ctx.fillRect(0, cy - 660, W, 1320);

    ctx.save(); ctx.globalAlpha = phA; ctx.translate(cx, cy); ctx.rotate(rot); const sc = 0.86 + 0.14 * clamp(ph, 0, 1.08); ctx.scale(sc, sc);
    // shadow/frame
    ctx.save(); ctx.shadowColor = 'rgba(0,0,0,.65)'; ctx.shadowBlur = 55; ctx.shadowOffsetY = 28;
    rr(ctx, -pw / 2, -phh / 2, pw, phh, 66); ctx.fillStyle = '#0A0D14'; ctx.fill(); ctx.restore();
    const fg = ctx.createLinearGradient(-pw / 2, -phh / 2, pw / 2, phh / 2);
    fg.addColorStop(0, '#6B7280'); fg.addColorStop(0.35, '#1F2937'); fg.addColorStop(0.7, '#111827'); fg.addColorStop(1, '#4B5563');
    rr(ctx, -pw / 2, -phh / 2, pw, phh, 66); ctx.strokeStyle = fg; ctx.lineWidth = 4; ctx.stroke();
    // side button
    rr(ctx, pw / 2 - 2, -150, 5, 92, 3); ctx.fillStyle = '#4B5563'; ctx.fill();
    // screen
    const sx = -pw / 2 + 15, sy = -phh / 2 + 15, sw = pw - 30, sh = phh - 30;
    ctx.save(); rr(ctx, sx, sy, sw, sh, 52); ctx.clip();
    drawMountainScene(ctx, sx, sy, sw, sh, t);
    // screen overlays
    ctx.save(); ctx.translate(sx, sy);
    // top chips
    rr(ctx, 22, 24, 88, 36, 18); ctx.fillStyle = 'rgba(10,12,28,.58)'; ctx.fill();
    circle(ctx, 42, 42, 5, '#FF5C6C'); txt(ctx, 'EN', 56, 49, { size: 20, fam: 'BVP-B', color: '#fff' });
    rr(ctx, sw - 152, 24, 130, 36, 18); ctx.fillStyle = 'rgba(10,12,28,.58)'; ctx.fill();
    txtC(ctx, 'VLOG • 3:18', sw - 87, 42, { size: 18, fam: 'BVP-SB', color: '#EDF2FF' });
    // center play
    const pp = 1 + 0.05 * Math.sin(t * 4); circle(ctx, sw / 2, sh * 0.47, 52 * pp, 'rgba(15,20,45,.35)', 'rgba(255,255,255,.85)', 3); tri(ctx, sw / 2 + 4, sh * 0.47, 24, '#fff');
    // caption
    const cap = 'What is going on here?!';
    txt(ctx, cap, sw / 2, sh - 172, { size: 28, fam: 'BVP-B', color: '#fff', align: 'center', stroke: 'rgba(10,12,28,.9)', strokeW: 8 });
    txt(ctx, cap, sw / 2, sh - 172, { size: 28, fam: 'BVP-B', color: '#fff', align: 'center' });
    // progress bar
    const pbY = sh - 104, pbX = 34, pbW = sw - 68;
    rr(ctx, pbX, pbY, pbW, 6, 3); ctx.fillStyle = 'rgba(255,255,255,.3)'; ctx.fill();
    rr(ctx, pbX, pbY, pbW * 0.38, 6, 3); ctx.fillStyle = '#fff'; ctx.fill();
    circle(ctx, pbX + pbW * 0.38, pbY + 3, 8, '#fff');
    txt(ctx, '0:42', pbX, pbY + 34, { size: 20, fam: 'BVP-SB', color: 'rgba(255,255,255,.92)' });
    txt(ctx, '3:18', pbX + pbW, pbY + 34, { size: 20, fam: 'BVP-SB', color: 'rgba(255,255,255,.92)', align: 'right' });
    // fake interaction rail right inside? small
    drawHeart(ctx, sw - 36, sh * 0.62, 26, 'rgba(255,255,255,.9)');
    ctx.restore();
    // screen bezel inner border
    rr(ctx, sx, sy, sw, sh, 52); ctx.strokeStyle = 'rgba(255,255,255,.12)'; ctx.lineWidth = 2; ctx.stroke();
    ctx.restore();
    ctx.restore();
  }

  // Speech bubbles
  speechBubble(ctx, 776, 730, 248, 112, 5, pop(t, 0.88, 0.42, 1.8), 'EN', '#0866ff', 'What?!', t, 'right');
  speechBubble(ctx, 42, 838, 252, 112, -6, pop(t, 1.08, 0.42, 1.8), 'ES', '#f59e0b', '¿Qué dice?', t, 'left');
  speechBubble(ctx, 792, 1186, 236, 118, 4, pop(t, 1.32, 0.42, 1.8), 'DE', '#ec4899', 'Was ist das?', t, 'right');

  // Audio card left lower
  const acP = pop(t, 1.2, 0.45, 1.5);
  if (acP > 0) {
    ctx.save(); ctx.translate(46, 1236 + (1 - clamp(acP, 0, 1.1)) * 30 + Math.sin(t * 1.7) * 4); ctx.rotate(-2.5 * Math.PI / 180); ctx.globalAlpha = clamp(acP * 1.3);
    const aw = 264, ah = 130;
    ctx.shadowColor = 'rgba(0,0,0,.45)'; ctx.shadowBlur = 24; ctx.shadowOffsetY = 10;
    rr(ctx, 0, 0, aw, ah, 26); ctx.fillStyle = 'rgba(18,21,34,.86)'; ctx.fill(); ctx.shadowColor = 'transparent';
    rr(ctx, 0, 0, aw, ah, 26); ctx.strokeStyle = 'rgba(255,255,255,.18)'; ctx.lineWidth = 1.8; ctx.stroke();
    txt(ctx, 'Âm thanh gốc', 22, 42, { size: 23, fam: 'BVP-SB', color: '#DCE6FF' });
    rr(ctx, aw - 62, 18, 44, 28, 14); ctx.fillStyle = '#FFD23F'; ctx.fill(); txtC(ctx, 'EN', aw - 40, 32, { size: 17, fam: 'BVP-X', color: '#15171c' });
    drawWave(ctx, 22, 86, aw - 44, 46, 22, t, '#FF8FA3', { speed: 5.5, amp: 0.95, seed: 1.3 });
    ctx.restore();
  }

  // CTA banner "ĐỪNG LO! CÓ CÁCH."
  const bp = pop(t, 3.76, 0.46, 1.5);
  const bA = clamp((t - 3.76) / 0.18);
  if (bA > 0) {
    const sc = 0.55 + 0.45 * bp;
    ctx.save(); ctx.translate(540, 1614 + Math.sin(t * 2.2) * 3); ctx.rotate((-1.6 + Math.sin(t * 1.3) * 0.4) * Math.PI / 180); ctx.scale(sc, sc); ctx.globalAlpha = bA;
    ctx.save(); ctx.shadowColor = 'rgba(8,102,255,.65)'; ctx.shadowBlur = 42; ctx.shadowOffsetY = 16;
    const bw = 900, bh = 114; rr(ctx, -bw / 2, -bh / 2, bw, bh, 34);
    const bg = ctx.createLinearGradient(-bw / 2, 0, bw / 2, 0); bg.addColorStop(0, '#0866ff'); bg.addColorStop(1, '#5865f2'); ctx.fillStyle = bg; ctx.fill(); ctx.restore();
    rr(ctx, -bw / 2, -bh / 2, bw, bh, 34); ctx.strokeStyle = 'rgba(255,255,255,.28)'; ctx.lineWidth = 2.4; ctx.stroke();
    // shine sweep
    const shx = lerp(-bw / 2 - 220, bw / 2 + 120, (t * 0.55) % 1);
    ctx.save(); rr(ctx, -bw / 2, -bh / 2, bw, bh, 34); ctx.clip(); ctx.globalAlpha = 0.22; ctx.translate(shx, 0); ctx.rotate(0.35); ctx.fillStyle = '#fff'; ctx.fillRect(-40, -200, 80, 400); ctx.restore();
    star4(ctx, -bw / 2 + 54, 0, 20, '#FFD23F', t * 1.4); star4(ctx, bw / 2 - 52, -8, 15, '#FFD23F', -t * 1.2);
    txtC(ctx, 'ĐỪNG LO! CÓ CÁCH.', 0, 2, { size: 76, fam: 'Anton', color: '#fff', ls: 1, shadow: { color: 'rgba(0,0,0,.28)', blur: 6, y: 3 } });
    ctx.restore();
  }
}

module.exports = { drawScene1, star4 };
