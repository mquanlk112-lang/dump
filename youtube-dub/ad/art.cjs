'use strict';
const { rgba, circle, rr, clamp, lerp } = require('./lib.cjs');

function drawMountainScene(ctx, x, y, w, h, t) {
  ctx.save(); rr(ctx, x, y, w, h, 0); ctx.clip(); ctx.translate(x, y);
  // sky
  let g = ctx.createLinearGradient(0, 0, 0, h);
  g.addColorStop(0, '#241B6B'); g.addColorStop(0.38, '#8338B8'); g.addColorStop(0.62, '#FF6B6B'); g.addColorStop(0.82, '#FFB25E'); g.addColorStop(1, '#3B2366');
  ctx.fillStyle = g; ctx.fillRect(0, 0, w, h);
  // stars
  for (let i = 0; i < 26; i++) {
    const sx = ((i * 97 + 31) % 100) / 100 * w, sy = ((i * 53 + 11) % 100) / 100 * h * 0.36;
    ctx.globalAlpha = 0.35 + 0.45 * Math.abs(Math.sin(t * 1.3 + i));
    ctx.fillStyle = '#fff'; ctx.beginPath(); ctx.arc(sx, sy, 1 + (i % 3) * 0.5, 0, Math.PI * 2); ctx.fill();
  }
  ctx.globalAlpha = 1;
  // sun
  const sunX = w * 0.72, sunY = h * 0.47, sunR = Math.min(w, h) * 0.13;
  let sg = ctx.createRadialGradient(sunX, sunY, sunR * 0.2, sunX, sunY, sunR * 3.4);
  sg.addColorStop(0, 'rgba(255,231,170,.78)'); sg.addColorStop(0.35, 'rgba(255,168,92,.35)'); sg.addColorStop(1, 'rgba(255,120,90,0)');
  ctx.fillStyle = sg; ctx.fillRect(0, 0, w, h);
  circle(ctx, sunX, sunY, sunR, '#FFE4A8');
  circle(ctx, sunX - sunR * 0.15, sunY - sunR * 0.15, sunR * 0.55, 'rgba(255,255,255,.25)');
  // far mountains
  const layers = [
    { base: 0.66, amp: 0.16, c: '#8D4BB5', f: 1.3, ph: 0.4 },
    { base: 0.74, amp: 0.17, c: '#5A2D8F', f: 1.9, ph: 2.1 },
    { base: 0.83, amp: 0.14, c: '#2E1B5E', f: 2.6, ph: 4.2 },
  ];
  for (const l of layers) {
    ctx.beginPath(); ctx.moveTo(0, h);
    for (let px = 0; px <= w; px += 6) {
      const u = px / w;
      const py = h * (l.base - l.amp * (0.55 * Math.sin(u * 6.2 * l.f + l.ph) + 0.3 * Math.sin(u * 13.5 + l.ph * 2) + 0.15 * Math.sin(u * 25 + l.ph)));
      ctx.lineTo(px, py);
    }
    ctx.lineTo(w, h); ctx.closePath(); ctx.fillStyle = l.c; ctx.fill();
  }
  // birds
  ctx.strokeStyle = 'rgba(30,16,60,.7)'; ctx.lineWidth = Math.max(1.5, w * 0.005); ctx.lineCap = 'round';
  [[0.24, 0.36, 1], [0.31, 0.31, 0.8], [0.4, 0.39, 0.65], [0.57, 0.3, 0.7]].forEach(([u, v, sc], i) => {
    const bx = w * u + Math.sin(t * 0.8 + i) * 6, by = h * v + Math.cos(t * 0.6 + i) * 3, bw = w * 0.018 * sc;
    ctx.beginPath(); ctx.moveTo(bx - bw, by - bw * 0.4); ctx.quadraticCurveTo(bx - bw * 0.3, by - bw * 0.6, bx, by); ctx.quadraticCurveTo(bx + bw * 0.3, by - bw * 0.6, bx + bw, by - bw * 0.4); ctx.stroke();
  });
  // cliff foreground
  ctx.beginPath(); ctx.moveTo(0, h); ctx.lineTo(0, h * 0.78); ctx.quadraticCurveTo(w * 0.16, h * 0.74, w * 0.3, h * 0.8); ctx.quadraticCurveTo(w * 0.42, h * 0.85, w * 0.47, h); ctx.closePath();
  ctx.fillStyle = '#170F33'; ctx.fill();
  // hiker silhouette
  const px = w * 0.19, py = h * 0.775;
  ctx.fillStyle = '#130C2B';
  // legs
  rr(ctx, px - w * 0.02, py - h * 0.035, w * 0.018, h * 0.085, w * 0.008); ctx.fill();
  rr(ctx, px + w * 0.006, py - h * 0.04, w * 0.018, h * 0.09, w * 0.008); ctx.fill();
  // body
  rr(ctx, px - w * 0.028, py - h * 0.135, w * 0.058, h * 0.115, w * 0.022); ctx.fill();
  // backpack
  rr(ctx, px - w * 0.062, py - h * 0.125, w * 0.042, h * 0.085, w * 0.016); ctx.fill();
  // head
  circle(ctx, px + w * 0.004, py - h * 0.16, w * 0.032, '#130C2B');
  // arm pointing to sun
  ctx.strokeStyle = '#130C2B'; ctx.lineWidth = w * 0.02; ctx.lineCap = 'round';
  ctx.beginPath(); ctx.moveTo(px + w * 0.02, py - h * 0.11); ctx.lineTo(px + w * 0.08, py - h * 0.135); ctx.stroke();
  // foreground grass
  ctx.strokeStyle = '#0F0A24'; ctx.lineWidth = w * 0.008;
  for (let i = 0; i < 12; i++) { const gx = w * (0.02 + i * 0.035); ctx.beginPath(); ctx.moveTo(gx, h * 0.82); ctx.lineTo(gx + w * 0.015, h * 0.76 - (i % 3) * h * 0.012); ctx.stroke(); }
  // warm vignette
  g = ctx.createLinearGradient(0, 0, 0, h); g.addColorStop(0, 'rgba(8,5,30,.28)'); g.addColorStop(0.45, 'rgba(0,0,0,0)'); g.addColorStop(1, 'rgba(8,5,25,.55)');
  ctx.fillStyle = g; ctx.fillRect(0, 0, w, h);
  ctx.restore();
}

function drawCoastScene(ctx, x, y, w, h, t) {
  ctx.save(); rr(ctx, x, y, w, h, 0); ctx.clip(); ctx.translate(x, y);
  // sky
  let g = ctx.createLinearGradient(0, 0, 0, h * 0.56);
  g.addColorStop(0, '#0B3B8C'); g.addColorStop(0.38, '#1273C9'); g.addColorStop(0.7, '#5CC6F2'); g.addColorStop(1, '#FFD58A');
  ctx.fillStyle = g; ctx.fillRect(0, h * 0.56, w, 0); ctx.fillStyle = g; ctx.fillRect(0, 0, w, h * 0.56);
  // sun
  const sx = w * 0.62, sy = h * 0.42, sr = Math.min(w, h) * 0.105;
  const sg = ctx.createRadialGradient(sx, sy, sr * 0.3, sx, sy, sr * 4);
  sg.addColorStop(0, 'rgba(255,228,150,.8)'); sg.addColorStop(0.4, 'rgba(255,180,90,.32)'); sg.addColorStop(1, 'rgba(255,170,90,0)');
  ctx.fillStyle = sg; ctx.fillRect(0, 0, w, h * 0.62);
  circle(ctx, sx, sy, sr, '#FFF1B8');
  // clouds
  const clouds = [[0.2, 0.22, 1.1], [0.52, 0.16, 0.8], [0.82, 0.28, 1.0], [0.36, 0.33, 0.55]];
  for (const [u, v, sc] of clouds) {
    const cx = w * u + Math.sin(t * 0.06 + u * 9) * w * 0.025, cy = h * v, cw = w * 0.2 * sc;
    ctx.fillStyle = 'rgba(255,255,255,.3)';
    ctx.beginPath(); ctx.ellipse(cx, cy, cw, cw * 0.2, 0, 0, Math.PI * 2); ctx.fill();
    ctx.beginPath(); ctx.ellipse(cx - cw * 0.3, cy - cw * 0.1, cw * 0.42, cw * 0.17, 0, 0, Math.PI * 2); ctx.fill();
    ctx.beginPath(); ctx.ellipse(cx + cw * 0.25, cy - cw * 0.12, cw * 0.35, cw * 0.16, 0, 0, Math.PI * 2); ctx.fill();
  }
  // sea
  g = ctx.createLinearGradient(0, h * 0.54, 0, h);
  g.addColorStop(0, '#FFD58A'); g.addColorStop(0.06, '#4CB6D9'); g.addColorStop(0.5, '#0E7EA8'); g.addColorStop(1, '#07476E');
  ctx.fillStyle = g; ctx.fillRect(0, h * 0.54, w, h * 0.46);
  // sun reflection
  for (let i = 0; i < 10; i++) {
    const ry = h * (0.56 + i * 0.04), rw = w * (0.16 - i * 0.011) * (0.8 + 0.2 * Math.sin(t * 1.6 + i));
    ctx.fillStyle = `rgba(255,226,150,${0.42 - i * 0.035})`;
    rr(ctx, sx - rw + Math.sin(t * 1.1 + i * 1.7) * w * 0.02, ry, rw * 2, Math.max(2, h * 0.008), 8); ctx.fill();
  }
  // island hills left
  ctx.fillStyle = '#1A6C7A';
  ctx.beginPath(); ctx.moveTo(0, h * 0.58); ctx.quadraticCurveTo(w * 0.14, h * 0.45, w * 0.32, h * 0.56); ctx.quadraticCurveTo(w * 0.42, h * 0.61, w * 0.52, h * 0.58); ctx.lineTo(w * 0.52, h * 0.62); ctx.lineTo(0, h * 0.62); ctx.closePath(); ctx.fill();
  ctx.fillStyle = '#155668';
  ctx.beginPath(); ctx.moveTo(0, h * 0.6); ctx.quadraticCurveTo(w * 0.2, h * 0.5, w * 0.4, h * 0.62); ctx.lineTo(0, h * 0.62); ctx.closePath(); ctx.fill();
  // sailboat
  const bx = w * 0.36 + Math.sin(t * 0.5) * w * 0.012, by = h * 0.64 + Math.sin(t * 1.4) * 1.5;
  ctx.fillStyle = '#1B2340'; ctx.beginPath(); ctx.moveTo(bx - w * 0.075, by); ctx.lineTo(bx + w * 0.085, by); ctx.lineTo(bx + w * 0.055, by + h * 0.02); ctx.lineTo(bx - w * 0.05, by + h * 0.02); ctx.closePath(); ctx.fill();
  ctx.fillStyle = '#FFF7E8'; ctx.beginPath(); ctx.moveTo(bx - w * 0.005, by - h * 0.09); ctx.lineTo(bx - w * 0.005, by - h * 0.004); ctx.lineTo(bx - w * 0.07, by - h * 0.004); ctx.closePath(); ctx.fill();
  ctx.fillStyle = '#FFD9A8'; ctx.beginPath(); ctx.moveTo(bx + w * 0.012, by - h * 0.075); ctx.lineTo(bx + w * 0.012, by - h * 0.004); ctx.lineTo(bx + w * 0.065, by - h * 0.004); ctx.closePath(); ctx.fill();
  ctx.strokeStyle = '#1B2340'; ctx.lineWidth = Math.max(2, w * 0.006); ctx.beginPath(); ctx.moveTo(bx, by); ctx.lineTo(bx, by - h * 0.095); ctx.stroke();
  // birds
  ctx.strokeStyle = 'rgba(20,35,70,.7)'; ctx.lineWidth = Math.max(1.8, w * 0.005); ctx.lineCap = 'round';
  [[0.2, 0.3, 1], [0.27, 0.25, 0.75], [0.45, 0.28, 0.65], [0.8, 0.2, 0.8]].forEach(([u, v, sc], i) => {
    const x0 = w * u + Math.sin(t * 0.7 + i * 2) * w * 0.02, y0 = h * v + Math.cos(t * 0.8 + i) * 4, bw = w * 0.026 * sc;
    ctx.beginPath(); ctx.moveTo(x0 - bw, y0 - bw * 0.35); ctx.quadraticCurveTo(x0 - bw * 0.3, y0 - bw * 0.65, x0, y0); ctx.quadraticCurveTo(x0 + bw * 0.3, y0 - bw * 0.65, x0 + bw, y0 - bw * 0.35); ctx.stroke();
  });
  // beach
  ctx.fillStyle = '#F1D29B';
  ctx.beginPath(); ctx.moveTo(0, h); ctx.lineTo(0, h * 0.86); ctx.quadraticCurveTo(w * 0.25, h * 0.82, w * 0.5, h * 0.87); ctx.quadraticCurveTo(w * 0.78, h * 0.92, w, h * 0.86); ctx.lineTo(w, h); ctx.closePath(); ctx.fill();
  ctx.fillStyle = 'rgba(255,255,255,.28)';
  ctx.beginPath(); ctx.moveTo(0, h * 0.855); ctx.quadraticCurveTo(w * 0.25, h * 0.815 + Math.sin(t * 1.4) * 4, w * 0.5, h * 0.865); ctx.quadraticCurveTo(w * 0.78, h * 0.915 + Math.sin(t * 1.2 + 1) * 4, w, h * 0.855); ctx.lineTo(w, h * 0.875); ctx.quadraticCurveTo(w * 0.78, h * 0.935, w * 0.5, h * 0.885); ctx.quadraticCurveTo(w * 0.25, h * 0.835, 0, h * 0.875); ctx.closePath(); ctx.fill();
  // palm tree right
  ctx.save(); ctx.translate(w * 0.87, h * 0.92); ctx.rotate(-0.1);
  ctx.strokeStyle = '#2A1D2E'; ctx.lineWidth = w * 0.03; ctx.lineCap = 'round';
  ctx.beginPath(); ctx.moveTo(0, 0); ctx.quadraticCurveTo(w * 0.07, -h * 0.22, w * 0.01, -h * 0.42); ctx.stroke();
  const sw = Math.sin(t * 1.1) * 0.04;
  for (let i = 0; i < 6; i++) {
    const a = -Math.PI * 0.95 + i * 0.55 + sw;
    ctx.save(); ctx.translate(w * 0.01, -h * 0.42); ctx.rotate(a);
    ctx.fillStyle = i % 2 ? '#123B45' : '#0E2E3A';
    ctx.beginPath(); ctx.moveTo(0, 0); ctx.quadraticCurveTo(w * 0.11, -h * 0.055, w * 0.2, 0); ctx.quadraticCurveTo(w * 0.1, h * 0.035, 0, 0); ctx.fill();
    ctx.restore();
  }
  ctx.restore();
  // warm glow bottom
  g = ctx.createLinearGradient(0, h * 0.6, 0, h); g.addColorStop(0, 'rgba(0,0,0,0)'); g.addColorStop(1, 'rgba(5,15,35,.5)');
  ctx.fillStyle = g; ctx.fillRect(0, 0, w, h);
  ctx.restore();
}

function drawLondonScene(ctx, x, y, w, h, t) {
  ctx.save(); rr(ctx, x, y, w, h, 0); ctx.clip(); ctx.translate(x, y);
  // sky
  let g = ctx.createLinearGradient(0, 0, 0, h);
  g.addColorStop(0, '#14245C'); g.addColorStop(0.45, '#4E3B9A'); g.addColorStop(0.78, '#E26D8A'); g.addColorStop(1, '#FFB36B');
  ctx.fillStyle = g; ctx.fillRect(0, 0, w, h);
  // stars
  for (let i = 0; i < 20; i++) {
    const sx = ((i * 71 + 13) % 100) / 100 * w, sy = ((i * 37 + 7) % 100) / 100 * h * 0.42;
    ctx.globalAlpha = 0.3 + 0.5 * Math.abs(Math.sin(t * 1.2 + i * 1.4)); ctx.fillStyle = '#fff';
    ctx.beginPath(); ctx.arc(sx, sy, 1 + (i % 3) * 0.5, 0, Math.PI * 2); ctx.fill();
  }
  ctx.globalAlpha = 1;
  // moon
  const mx = w * 0.16, my = h * 0.2, mr = h * 0.07;
  const mg = ctx.createRadialGradient(mx, my, mr * 0.4, mx, my, mr * 4.5);
  mg.addColorStop(0, 'rgba(255,244,214,.45)'); mg.addColorStop(1, 'rgba(255,244,214,0)');
  ctx.fillStyle = mg; ctx.fillRect(0, 0, w, h * 0.6);
  circle(ctx, mx, my, mr, '#FFF3D6');
  // London Eye (right)
  const ex = w * 0.79, ey = h * 0.56, er = Math.min(w, h) * 0.27;
  ctx.save(); ctx.strokeStyle = 'rgba(20,25,60,.85)'; ctx.lineWidth = Math.max(2, h * 0.008);
  ctx.beginPath(); ctx.arc(ex, ey, er, 0, Math.PI * 2); ctx.stroke();
  ctx.lineWidth = Math.max(1.2, h * 0.0045);
  for (let i = 0; i < 16; i++) { const a = (i / 16) * Math.PI * 2 + t * 0.04; ctx.beginPath(); ctx.moveTo(ex, ey); ctx.lineTo(ex + Math.cos(a) * er, ey + Math.sin(a) * er); ctx.stroke(); }
  // pods
  for (let i = 0; i < 16; i++) { const a = (i / 16) * Math.PI * 2 + t * 0.04; circle(ctx, ex + Math.cos(a) * er, ey + Math.sin(a) * er, Math.max(2.2, h * 0.012), '#FFD98A', 'rgba(20,25,60,.8)', 1.5); }
  // support legs
  ctx.lineWidth = Math.max(3, h * 0.012); ctx.strokeStyle = 'rgba(20,25,60,.9)';
  ctx.beginPath(); ctx.moveTo(ex - er * 0.42, h); ctx.lineTo(ex, ey); ctx.lineTo(ex + er * 0.3, h); ctx.stroke();
  ctx.restore();
  // Big Ben / Elizabeth Tower (left-center)
  const tx = w * 0.33, tw = w * 0.085, ty = h * 0.26, th = h * 0.52;
  ctx.fillStyle = '#1A1E45';
  // tower body
  ctx.fillRect(tx, ty + th * 0.26, tw, th * 0.74);
  // clock section wider
  ctx.fillRect(tx - tw * 0.12, ty + th * 0.18, tw * 1.24, th * 0.15);
  // spire
  ctx.beginPath(); ctx.moveTo(tx - tw * 0.1, ty + th * 0.19); ctx.lineTo(tx + tw * 0.5, ty); ctx.lineTo(tx + tw * 1.1, ty + th * 0.19); ctx.closePath(); ctx.fill();
  // clock face
  const ccx = tx + tw * 0.5, ccy = ty + th * 0.255, cr = tw * 0.36;
  circle(ctx, ccx, ccy, cr, '#FFE7A8', '#1A1E45', Math.max(2, w * 0.006));
  ctx.save(); ctx.strokeStyle = '#1A1E45'; ctx.lineWidth = Math.max(2, w * 0.006); ctx.lineCap = 'round';
  ctx.beginPath(); ctx.moveTo(ccx, ccy); ctx.lineTo(ccx + cr * 0.45, ccy - cr * 0.25); ctx.moveTo(ccx, ccy); ctx.lineTo(ccx - cr * 0.1, ccy - cr * 0.62); ctx.stroke(); ctx.restore();
  // tower details & lit windows
  ctx.fillStyle = 'rgba(255,220,150,.75)';
  for (let r = 0; r < 4; r++) for (let c = 0; c < 2; c++) { if (r === 2 && c === 1) continue; rr(ctx, tx + tw * (0.25 + c * 0.32), ty + th * (0.44 + r * 0.11), tw * 0.14, th * 0.055, 2); ctx.fill(); }
  // Parliament block to right of tower
  ctx.fillStyle = '#191D42';
  ctx.beginPath(); ctx.moveTo(w * 0.39, h * 0.78); ctx.lineTo(w * 0.39, h * 0.62); ctx.lineTo(w * 0.42, h * 0.62); ctx.lineTo(w * 0.42, h * 0.59); ctx.lineTo(w * 0.45, h * 0.59); ctx.lineTo(w * 0.45, h * 0.62); ctx.lineTo(w * 0.58, h * 0.62); ctx.lineTo(w * 0.58, h * 0.66); ctx.lineTo(w * 0.66, h * 0.66); ctx.lineTo(w * 0.66, h * 0.78); ctx.closePath(); ctx.fill();
  // small spires
  for (let i = 0; i < 7; i++) { const sx = w * (0.415 + i * 0.035); ctx.beginPath(); ctx.moveTo(sx - w * 0.008, h * 0.62); ctx.lineTo(sx, h * 0.56 - (i % 2) * h * 0.02); ctx.lineTo(sx + w * 0.008, h * 0.62); ctx.fill(); }
  ctx.fillStyle = 'rgba(255,215,140,.7)';
  for (let i = 0; i < 10; i++) { rr(ctx, w * (0.43 + (i % 5) * 0.038), h * (0.66 + Math.floor(i / 5) * 0.045), w * 0.018, h * 0.02, 1.5); ctx.fill(); }
  // river / foreground
  g = ctx.createLinearGradient(0, h * 0.78, 0, h);
  g.addColorStop(0, '#20275A'); g.addColorStop(1, '#0D1230');
  ctx.fillStyle = g; ctx.fillRect(0, h * 0.78, w, h * 0.22);
  // shimmer reflections
  for (let i = 0; i < 8; i++) {
    ctx.fillStyle = `rgba(255,190,130,${0.18 - i * 0.016})`;
    rr(ctx, w * (0.2 + i * 0.045) + Math.sin(t * 1.2 + i) * w * 0.015, h * (0.8 + (i % 3) * 0.045), w * 0.12, Math.max(2, h * 0.01), 5); ctx.fill();
  }
  // bridge line
  ctx.fillStyle = '#12163A'; ctx.fillRect(0, h * 0.845, w, h * 0.028);
  // red double-decker bus
  const bx = lerp(w * 0.03, w * 0.5, clamp((t * 0.022 + 0.15 + 0.02 * Math.sin(t * 0.3))));
  const by = h * 0.885, bw = w * 0.17, bh = h * 0.105;
  const bxx = bx * 1.35 + w * 0.05;
  ctx.save(); ctx.translate(bxx, by);
  circle(ctx, bw * 0.22, bh + bh * 0.04, bh * 0.2, '#0B0D1B'); circle(ctx, bw * 0.78, bh + bh * 0.04, bh * 0.2, '#0B0D1B');
  rr(ctx, 0, 0, bw, bh, bh * 0.22); ctx.fillStyle = '#E0353F'; ctx.fill();
  rr(ctx, 0, 0, bw, bh * 0.38, bh * 0.2); ctx.fillStyle = '#B9232D'; ctx.fill();
  ctx.fillStyle = '#FFE39A';
  for (let r = 0; r < 2; r++) for (let c = 0; c < 4; c++) { rr(ctx, bw * (0.08 + c * 0.215), bh * (0.12 + r * 0.42), bw * 0.16, bh * 0.24, 2.5); ctx.fill(); }
  ctx.restore();
  // vignette
  g = ctx.createLinearGradient(0, 0, 0, h); g.addColorStop(0, 'rgba(5,8,25,.22)'); g.addColorStop(0.55, 'rgba(0,0,0,0)'); g.addColorStop(1, 'rgba(5,8,25,.55)');
  ctx.fillStyle = g; ctx.fillRect(0, 0, w, h);
  ctx.restore();
}

module.exports = { drawMountainScene, drawCoastScene, drawLondonScene };
