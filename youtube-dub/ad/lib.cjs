'use strict';
const { createCanvas, GlobalFonts, loadImage, Path2D } = require('@napi-rs/canvas');
const QRCode = require('qrcode');
const fs = require('fs');
const path = require('path');

const W = 1080, H = 1920, FPS = 30;
const T = 40.0;
const B1 = 5.85, B2 = 15.75, B3 = 24.65, B4 = 31.20;
const PHASE_B = 19.30;
const VO_STARTS = [0.30, 3.72, 6.08, 10.60, 15.95, 19.382, 24.88, 31.42, 35.17];
const VO_DURS = [3.24, 1.872, 4.368, 4.728, 3.312, 4.728, 5.736, 3.6, 4.344];

const ROOT = __dirname;
const FONT_DIR = path.join(ROOT, 'fonts');
const FONTS = {
  'BVP-X': 'BeVietnamPro-ExtraBold.ttf',
  'BVP-B': 'BeVietnamPro-Bold.ttf',
  'BVP-SB': 'BeVietnamPro-SemiBold.ttf',
  'BVP-M': 'BeVietnamPro-Medium.ttf',
  'BVP-R': 'BeVietnamPro-Regular.ttf',
  'Anton': 'Anton-Regular.ttf',
};
for (const [alias, file] of Object.entries(FONTS)) {
  GlobalFonts.registerFromPath(path.join(FONT_DIR, file), alias);
}

const COL = {
  ink: '#080C16', panel: '#15171c', panel2: '#1e2128',
  blue: '#0866ff', blueDark: '#0757d9', blurple: '#5865f2',
  cyan: '#22d3ee', mint: '#34d399', green: '#1f7a3d', greenBright: '#22c55e',
  yellow: '#FFD23F', orange: '#FFA63D', pink: '#ec4899', red: '#ff4d6d',
  light: '#f0f2f5', white: '#ffffff', text: '#1c1e21', muted: '#65676b', subtle: '#8a8d91',
  border: '#dfe3e8', borderStrong: '#c9ced6', sidebarText: '#f2f3f5', sidebarMuted: '#9aa0aa',
};

const clamp = (v, a = 0, b = 1) => Math.max(a, Math.min(b, v));
const lerp = (a, b, t) => a + (b - a) * t;
const inv = (t, a, b) => (a === b ? (t >= b ? 1 : 0) : clamp((t - a) / (b - a)));
const easeOutCubic = (t) => { t = clamp(t); return 1 - Math.pow(1 - t, 3); };
const easeOutQuint = (t) => { t = clamp(t); return 1 - Math.pow(1 - t, 5); };
const easeInOutCubic = (t) => { t = clamp(t); return t < 0.5 ? 4 * t * t * t : 1 - Math.pow(-2 * t + 2, 3) / 2; };
const easeOutBack = (t, s = 1.70158) => { t = clamp(t); const c3 = s + 1; return 1 + c3 * Math.pow(t - 1, 3) + s * Math.pow(t - 1, 2); };
const easeOutExpo = (t) => { t = clamp(t); return t >= 1 ? 1 : 1 - Math.pow(2, -10 * t); };
const pop = (t, start, dur = 0.45, back = 1.70158) => (t < start ? 0 : easeOutBack(clamp((t - start) / dur), back));
const fadeIn = (t, start, dur = 0.35) => easeOutCubic(inv(t, start, start + dur));
const pulse = (t, a, b) => (t <= a || t >= b ? 0 : Math.sin(clamp((t - a) / (b - a)) * Math.PI));

function rgba(hex, a = 1) {
  let h = hex.replace('#', '');
  if (h.length === 3) h = h.split('').map((c) => c + c).join('');
  const n = parseInt(h, 16);
  return `rgba(${(n >> 16) & 255},${(n >> 8) & 255},${n & 255},${a})`;
}

function rr(ctx, x, y, w, h, r) {
  ctx.beginPath();
  ctx.roundRect(x, y, w, h, typeof r === 'number' ? r : r);
}
function fillRR(ctx, x, y, w, h, r, fill, stroke, lw = 1) {
  ctx.save();
  rr(ctx, x, y, w, h, r);
  if (fill) { ctx.fillStyle = fill; ctx.fill(); }
  if (stroke) { ctx.strokeStyle = stroke; ctx.lineWidth = lw; ctx.stroke(); }
  ctx.restore();
}
function rrPart(ctx, x, y, w, h, r) {
  // r = {tl,tr,br,bl}
  ctx.beginPath();
  ctx.moveTo(x + r.tl, y);
  ctx.lineTo(x + w - r.tr, y); ctx.quadraticCurveTo(x + w, y, x + w, y + r.tr);
  ctx.lineTo(x + w, y + h - r.br); ctx.quadraticCurveTo(x + w, y + h, x + w - r.br, y + h);
  ctx.lineTo(x + r.bl, y + h); ctx.quadraticCurveTo(x, y + h, x, y + h - r.bl);
  ctx.lineTo(x, y + r.tl); ctx.quadraticCurveTo(x, y, x + r.tl, y);
  ctx.closePath();
}
function shadowFn(ctx, blur, color, oy, fn) {
  ctx.save();
  ctx.shadowColor = color; ctx.shadowBlur = blur; ctx.shadowOffsetX = 0; ctx.shadowOffsetY = oy;
  fn();
  ctx.restore();
}
function circle(ctx, cx, cy, r, fill, stroke, lw = 1) {
  ctx.save(); ctx.beginPath(); ctx.arc(cx, cy, r, 0, Math.PI * 2);
  if (fill) { ctx.fillStyle = fill; ctx.fill(); }
  if (stroke) { ctx.strokeStyle = stroke; ctx.lineWidth = lw; ctx.stroke(); }
  ctx.restore();
}
function tri(ctx, cx, cy, r, fill, rot = 0) {
  ctx.save(); ctx.translate(cx, cy); ctx.rotate(rot); ctx.beginPath();
  ctx.moveTo(-r * 0.55, -r * 0.8); ctx.lineTo(r * 0.9, 0); ctx.lineTo(-r * 0.55, r * 0.8); ctx.closePath();
  ctx.fillStyle = fill; ctx.fill(); ctx.restore();
}
function measure(ctx, s, size, fam, ls = 0) {
  ctx.save(); ctx.font = `${size}px "${fam}"`; ctx.letterSpacing = `${ls}px`;
  const w = ctx.measureText(s).width; ctx.restore(); return w;
}
function fitSize(ctx, s, size, fam, maxW, ls = 0) {
  let sz = size;
  while (sz > 8 && measure(ctx, s, sz, fam, ls) > maxW) sz -= 1;
  return sz;
}
function txt(ctx, s, x, y, o = {}) {
  const { size = 40, fam = 'BVP-B', color = '#fff', align = 'left', baseline = 'alphabetic', alpha = 1, ls = 0, shadow = null, stroke = null, strokeW = 0, maxWidth = null } = o;
  if (alpha <= 0.001) return;
  ctx.save();
  ctx.globalAlpha *= alpha;
  ctx.font = `${size}px "${fam}"`;
  ctx.textAlign = align; ctx.textBaseline = baseline; ctx.letterSpacing = `${ls}px`;
  if (shadow) { ctx.shadowColor = shadow.color || 'rgba(0,0,0,.45)'; ctx.shadowBlur = shadow.blur ?? 10; ctx.shadowOffsetX = shadow.x ?? 0; ctx.shadowOffsetY = shadow.y ?? 4; }
  if (stroke) { ctx.lineJoin = 'round'; ctx.lineCap = 'round'; ctx.strokeStyle = stroke; ctx.lineWidth = strokeW; if (maxWidth) ctx.strokeText(s, x, y, maxWidth); else ctx.strokeText(s, x, y); }
  ctx.fillStyle = color;
  if (maxWidth) ctx.fillText(s, x, y, maxWidth); else ctx.fillText(s, x, y);
  ctx.restore();
}
// baseline middle convenience
function txtC(ctx, s, cx, cy, o = {}) { txt(ctx, s, cx, cy + 1, { ...o, align: 'center', baseline: 'middle' }); }

function gradText(ctx, s, cx, baseline, size, fam, colors, stops, opts = {}) {
  const { align = 'center', alpha = 1, shadow = null, top = null, bottom = null } = opts;
  if (alpha <= 0.001) return;
  ctx.save();
  ctx.globalAlpha *= alpha; ctx.font = `${size}px "${fam}"`; ctx.textAlign = align; ctx.textBaseline = 'alphabetic';
  const g = ctx.createLinearGradient(0, top ?? baseline - size * 0.86, 0, bottom ?? baseline + size * 0.14);
  colors.forEach((c, i) => g.addColorStop(stops ? stops[i] : i / (colors.length - 1), c));
  if (shadow) { ctx.shadowColor = shadow.color || 'rgba(0,0,0,.45)'; ctx.shadowBlur = shadow.blur ?? 14; ctx.shadowOffsetY = shadow.y ?? 6; }
  ctx.fillStyle = g; ctx.fillText(s, cx, baseline);
  ctx.restore();
}

// ---------- icons & images ----------
const ICON_DIR = path.join(ROOT, 'icons');
const icons = {};
async function loadIcons() {
  for (const file of fs.readdirSync(ICON_DIR)) {
    if (!file.endsWith('.svg')) continue;
    const raw = fs.readFileSync(path.join(ICON_DIR, file), 'utf8')
      .replace('<svg ', '<svg width="512" height="512" ');
    icons[file.replace('.svg', '')] = await loadImage(Buffer.from(raw));
  }
}
function icon(ctx, name, cx, cy, size, alpha = 1, rot = 0) {
  const img = icons[name]; if (!img) return;
  ctx.save(); ctx.globalAlpha *= alpha; ctx.translate(cx, cy); if (rot) ctx.rotate(rot);
  ctx.drawImage(img, -size / 2, -size / 2, size, size); ctx.restore();
}

// Brand mark copied from client/src/App.tsx
const BUBBLE_PATH = new Path2D('M5 7.6A2.6 2.6 0 0 1 7.6 5h11.8A2.6 2.6 0 0 1 22 7.6v8.8a2.6 2.6 0 0 1-2.6 2.6h-6.1l-4.8 3.6c-.7.5-1.7 0-1.7-.9V19a2.6 2.6 0 0 1-1.8-2.5V7.6Z');
const PLAY_PATH = new Path2D('M11.2 9.2v5.6c0 .8.9 1.3 1.6.9l4.8-2.9c.7-.4.7-1.4 0-1.8l-4.8-2.9c-.7-.4-1.6.1-1.6.9Z');
const PLAY_SMALL_PATH = new Path2D('M23.1 19.1v3l2.6-1.5-2.6-1.5Z');
function drawBrand(ctx, cx, cy, size, alpha = 1, shadow = false) {
  if (alpha <= 0.001) return;
  const x = cx - size / 2, y = cy - size / 2;
  ctx.save(); ctx.globalAlpha *= alpha;
  if (shadow) {
    ctx.save(); ctx.shadowColor = 'rgba(8,102,255,.55)'; ctx.shadowBlur = size * 0.42; ctx.shadowOffsetY = size * 0.12;
    rr(ctx, x, y, size, size, size * 0.3); ctx.fillStyle = COL.blue; ctx.fill(); ctx.restore();
  }
  const g = ctx.createLinearGradient(x, y, x + size, y + size);
  g.addColorStop(0, '#1874ff'); g.addColorStop(1, '#0757d9');
  rr(ctx, x, y, size, size, size * 0.3); ctx.fillStyle = g; ctx.fill();
  ctx.strokeStyle = 'rgba(255,255,255,.24)'; ctx.lineWidth = Math.max(1.4, size * 0.022); ctx.stroke();
  ctx.save(); ctx.translate(x, y); ctx.scale(size / 32, size / 32);
  ctx.fillStyle = '#fff'; ctx.fill(BUBBLE_PATH);
  ctx.fillStyle = '#0866ff'; ctx.fill(PLAY_PATH);
  ctx.fillStyle = '#5865f2'; ctx.beginPath(); ctx.arc(24.6, 20.7, 3.9, 0, Math.PI * 2); ctx.fill();
  ctx.strokeStyle = '#1874ff'; ctx.lineWidth = 1.35; ctx.stroke();
  ctx.fillStyle = '#fff'; ctx.fill(PLAY_SMALL_PATH);
  ctx.restore();
  ctx.restore();
}

// ---------- badges/pills ----------
function drawPill(ctx, text, cx, cy, o = {}) {
  const { size = 28, fam = 'BVP-B', textColor = '#DCE9FF', bg = 'rgba(8,102,255,.22)', border = 'rgba(130,175,255,.5)', h = 54, padX = 26, ls = 0, alpha = 1, shadow = null, iconW = 0, drawIcon = null, borderW = 2, radius = null } = o;
  const tw = measure(ctx, text, size, fam, ls);
  const w = tw + padX * 2 + iconW;
  const x = cx - w / 2, y = cy - h / 2;
  if (alpha <= 0.001) return { x, y, w, h };
  ctx.save(); ctx.globalAlpha *= alpha;
  if (shadow) { ctx.shadowColor = shadow.color || 'rgba(0,0,0,.35)'; ctx.shadowBlur = shadow.blur ?? 16; ctx.shadowOffsetY = shadow.y ?? 6; }
  rr(ctx, x, y, w, h, radius ?? h / 2); ctx.fillStyle = bg; ctx.fill();
  ctx.shadowColor = 'transparent'; ctx.shadowBlur = 0;
  if (border) { ctx.strokeStyle = border; ctx.lineWidth = borderW; ctx.stroke(); }
  ctx.restore();
  if (drawIcon) drawIcon(ctx, x + padX, cy, alpha);
  txt(ctx, text, cx + iconW / 2 + (drawIcon && iconW ? 0 : 0), cy + 1, { size, fam, color: textColor, align: 'center', baseline: 'middle', ls, alpha });
  return { x, y, w, h };
}

function drawCheck(ctx, cx, cy, r, bg = '#1f7a3d', color = '#fff', alpha = 1, lw = null) {
  if (alpha <= 0.001) return;
  ctx.save(); ctx.globalAlpha *= alpha;
  circle(ctx, cx, cy, r, bg);
  ctx.strokeStyle = color; ctx.lineWidth = lw ?? Math.max(2.2, r * 0.27); ctx.lineCap = 'round'; ctx.lineJoin = 'round';
  ctx.beginPath(); ctx.moveTo(cx - r * 0.42, cy + r * 0.02); ctx.lineTo(cx - r * 0.1, cy + r * 0.34); ctx.lineTo(cx + r * 0.46, cy - r * 0.3); ctx.stroke();
  ctx.restore();
}
function drawSpinner(ctx, cx, cy, r, t, color = '#0866ff', lw = 4) {
  ctx.save(); ctx.strokeStyle = color; ctx.lineWidth = lw; ctx.lineCap = 'round';
  const a = t * 5.2; ctx.beginPath(); ctx.arc(cx, cy, r, a, a + Math.PI * 1.25); ctx.stroke(); ctx.restore();
}
function drawChevron(ctx, cx, cy, size, color = '#65676b', lw = 2.4, dir = 'down') {
  ctx.save(); ctx.strokeStyle = color; ctx.lineWidth = lw; ctx.lineCap = 'round'; ctx.lineJoin = 'round';
  const s = size / 2;
  ctx.beginPath();
  if (dir === 'down') { ctx.moveTo(cx - s, cy - s * 0.45); ctx.lineTo(cx, cy + s * 0.5); ctx.lineTo(cx + s, cy - s * 0.45); }
  if (dir === 'right') { ctx.moveTo(cx - s * 0.45, cy - s); ctx.lineTo(cx + s * 0.5, cy); ctx.lineTo(cx - s * 0.45, cy + s); }
  if (dir === 'up') { ctx.moveTo(cx - s, cy + s * 0.45); ctx.lineTo(cx, cy - s * 0.5); ctx.lineTo(cx + s, cy + s * 0.45); }
  ctx.stroke(); ctx.restore();
}
function drawUploadIcon(ctx, cx, cy, size, color = '#1c1e21', lw = 2.6) {
  ctx.save(); ctx.strokeStyle = color; ctx.lineWidth = lw; ctx.lineCap = 'round'; ctx.lineJoin = 'round';
  const s = size / 2;
  ctx.beginPath(); ctx.moveTo(cx, cy + s * 0.55); ctx.lineTo(cx, cy - s * 0.75); ctx.moveTo(cx - s * 0.5, cy - s * 0.25); ctx.lineTo(cx, cy - s * 0.78); ctx.lineTo(cx + s * 0.5, cy - s * 0.25); ctx.stroke();
  ctx.beginPath(); ctx.moveTo(cx - s * 0.85, cy + s * 0.4); ctx.lineTo(cx - s * 0.85, cy + s * 0.82); ctx.lineTo(cx + s * 0.85, cy + s * 0.82); ctx.lineTo(cx + s * 0.85, cy + s * 0.4); ctx.stroke();
  ctx.restore();
}
function drawDownloadIcon(ctx, cx, cy, size, color = '#fff', lw = 2.8) {
  ctx.save(); ctx.strokeStyle = color; ctx.lineWidth = lw; ctx.lineCap = 'round'; ctx.lineJoin = 'round';
  const s = size / 2;
  ctx.beginPath(); ctx.moveTo(cx, cy - s * 0.78); ctx.lineTo(cx, cy + s * 0.45); ctx.moveTo(cx - s * 0.5, cy - s * 0.05); ctx.lineTo(cx, cy + s * 0.5); ctx.lineTo(cx + s * 0.5, cy - s * 0.05); ctx.stroke();
  ctx.beginPath(); ctx.moveTo(cx - s * 0.85, cy + s * 0.42); ctx.lineTo(cx - s * 0.85, cy + s * 0.82); ctx.lineTo(cx + s * 0.85, cy + s * 0.82); ctx.lineTo(cx + s * 0.85, cy + s * 0.42); ctx.stroke();
  ctx.restore();
}
function drawKeyOff(ctx, cx, cy, size, color = '#6EE7FF') {
  ctx.save(); ctx.strokeStyle = color; ctx.fillStyle = color; ctx.lineWidth = size * 0.1; ctx.lineCap = 'round'; ctx.lineJoin = 'round';
  const r = size * 0.22;
  ctx.beginPath(); ctx.arc(cx - size * 0.2, cy, r, 0, Math.PI * 2); ctx.stroke();
  ctx.beginPath(); ctx.moveTo(cx - size * 0.2 + r, cy); ctx.lineTo(cx + size * 0.42, cy); ctx.moveTo(cx + size * 0.22, cy); ctx.lineTo(cx + size * 0.22, cy + size * 0.17); ctx.moveTo(cx + size * 0.4, cy); ctx.lineTo(cx + size * 0.4, cy + size * 0.15); ctx.stroke();
  ctx.beginPath(); ctx.moveTo(cx - size * 0.42, cy + size * 0.4); ctx.lineTo(cx + size * 0.42, cy - size * 0.4); ctx.lineWidth = size * 0.11; ctx.stroke();
  ctx.restore();
}
function drawHeart(ctx, cx, cy, size, color = '#fff') {
  ctx.save(); ctx.translate(cx, cy); ctx.scale(size / 24, size / 24); ctx.fillStyle = color;
  ctx.beginPath(); ctx.moveTo(0, 9); ctx.bezierCurveTo(-13, 0, -12, -11, -4, -11); ctx.bezierCurveTo(-1, -11, 0, -8, 0, -7); ctx.bezierCurveTo(0, -8, 1, -11, 4, -11); ctx.bezierCurveTo(12, -11, 13, 0, 0, 9); ctx.fill();
  ctx.restore();
}
function drawComment(ctx, cx, cy, size, color = '#fff') {
  ctx.save(); ctx.fillStyle = color; rr(ctx, cx - size * 0.5, cy - size * 0.42, size, size * 0.72, size * 0.24); ctx.fill();
  ctx.beginPath(); ctx.moveTo(cx - size * 0.25, cy + size * 0.25); ctx.lineTo(cx - size * 0.34, cy + size * 0.55); ctx.lineTo(cx - size * 0.02, cy + size * 0.28); ctx.fill();
  ctx.restore();
}
function drawShare(ctx, cx, cy, size, color = '#fff') {
  ctx.save(); ctx.strokeStyle = color; ctx.fillStyle = color; ctx.lineWidth = size * 0.12; ctx.lineCap = 'round'; ctx.lineJoin = 'round';
  ctx.beginPath(); ctx.moveTo(cx - size * 0.42, cy + size * 0.42); ctx.quadraticCurveTo(cx - size * 0.3, cy - size * 0.05, cx + size * 0.15, cy - size * 0.12); ctx.stroke();
  ctx.beginPath(); ctx.moveTo(cx + size * 0.02, cy - size * 0.46); ctx.lineTo(cx + size * 0.5, cy - size * 0.12); ctx.lineTo(cx + size * 0.02, cy + size * 0.2); ctx.closePath(); ctx.fill();
  ctx.restore();
}
function drawWave(ctx, x, y, w, h, bars, t, color, opts = {}) {
  const { speed = 4.2, amp = 1, gap = 0.55, alpha = 1, minH = 3, seed = 0, decay = 0 } = opts;
  const step = w / bars; const bw = Math.max(2, step * (1 - gap));
  ctx.save(); ctx.fillStyle = color; ctx.globalAlpha *= alpha;
  for (let i = 0; i < bars; i++) {
    const n = (i + 1) / bars;
    const k = decay ? Math.pow(1 - n, decay) : 1;
    const v = 0.22 + 0.78 * Math.abs(Math.sin(t * speed + i * 0.73 + seed) * Math.cos(t * speed * 0.53 + i * 1.31 + seed * 1.7));
    const bh = Math.max(minH, h * amp * k * v);
    const bx = x + i * step + (step - bw) / 2;
    rr(ctx, bx, y - bh / 2, bw, bh, bw / 2); ctx.fill();
  }
  ctx.restore();
}

// ---------- backdrop ----------
const rnd = (() => { let s = 1234567; return () => { s = (s * 1664525 + 1013904223) >>> 0; return s / 4294967296; }; })();
const PARTICLES = Array.from({ length: 42 }, () => ({ x: rnd(), y: rnd(), r: 1.4 + rnd() * 3.4, sp: 0.3 + rnd() * 0.8, ph: rnd() * 6.28, a: 0.12 + rnd() * 0.3, c: rnd() > 0.72 ? '#7dd3fc' : rnd() > 0.6 ? '#fde68a' : '#ffffff' }));
const GRAIN = [];
(function makeGrain() {
  for (let k = 0; k < 3; k++) {
    const c = createCanvas(270, 480); const g = c.getContext('2d'); const im = g.createImageData(270, 480); let s = 99 + k * 771;
    for (let i = 0; i < im.data.length; i += 4) { s = (s * 1664525 + 1013904223) >>> 0; const v = s & 255; im.data[i] = v; im.data[i + 1] = v; im.data[i + 2] = v; im.data[i + 3] = 16; }
    g.putImageData(im, 0, 0); GRAIN.push(c);
  }
})();

const THEMES = {
  s1: { base: ['#070A13', '#150D1B', '#0A1022'], blobs: [
    { x: 0.9, y: 0.2, r: 760, c: '#FF4D6D', a: 0.42, ax: 80, ay: 60, sx: 0.32, sy: 0.26, p: 0.4 },
    { x: 0.02, y: 0.56, r: 820, c: '#0866FF', a: 0.5, ax: 90, ay: 80, sx: 0.24, sy: 0.3, p: 2.1 },
    { x: 0.55, y: 1.0, r: 680, c: '#5865F2', a: 0.34, ax: 70, ay: 50, sx: 0.27, sy: 0.22, p: 4.0 },
  ] },
  s2: { base: ['#060B18', '#0B1528', '#080D1C'], blobs: [
    { x: 0.08, y: 0.22, r: 800, c: '#0866FF', a: 0.52, ax: 90, ay: 60, sx: 0.25, sy: 0.3, p: 0.7 },
    { x: 0.95, y: 0.42, r: 720, c: '#22D3EE', a: 0.3, ax: 70, ay: 90, sx: 0.3, sy: 0.22, p: 2.4 },
    { x: 0.5, y: 1.0, r: 760, c: '#5865F2', a: 0.42, ax: 90, ay: 40, sx: 0.22, sy: 0.3, p: 4.4 },
  ] },
  s3: { base: ['#080A1B', '#12102B', '#090E1E'], blobs: [
    { x: 0.1, y: 0.2, r: 780, c: '#5865F2', a: 0.52, ax: 80, ay: 70, sx: 0.27, sy: 0.24, p: 1.2 },
    { x: 0.92, y: 0.28, r: 680, c: '#EC4899', a: 0.3, ax: 70, ay: 70, sx: 0.31, sy: 0.21, p: 3.3 },
    { x: 0.55, y: 1.0, r: 800, c: '#0EA5E9', a: 0.36, ax: 90, ay: 50, sx: 0.24, sy: 0.28, p: 5.0 },
  ] },
  s4: { base: ['#05101A', '#0A1424', '#070C18'], blobs: [
    { x: 0.86, y: 0.24, r: 760, c: '#14B8A6', a: 0.36, ax: 80, ay: 70, sx: 0.28, sy: 0.25, p: 0.9 },
    { x: 0.08, y: 0.48, r: 820, c: '#0866FF', a: 0.46, ax: 90, ay: 80, sx: 0.23, sy: 0.29, p: 2.8 },
    { x: 0.5, y: 1.0, r: 740, c: '#5865F2', a: 0.36, ax: 80, ay: 40, sx: 0.26, sy: 0.23, p: 4.6 },
  ] },
  s5: { base: ['#040817', '#0A1550', '#071033'], blobs: [
    { x: 0.5, y: 0.16, r: 920, c: '#0866FF', a: 0.55, ax: 90, ay: 50, sx: 0.26, sy: 0.24, p: 0.3 },
    { x: 0.95, y: 0.5, r: 700, c: '#22D3EE', a: 0.3, ax: 70, ay: 80, sx: 0.3, sy: 0.24, p: 2.2 },
    { x: 0.05, y: 0.75, r: 760, c: '#5865F2', a: 0.46, ax: 80, ay: 60, sx: 0.25, sy: 0.27, p: 4.1 },
    { x: 0.8, y: 0.9, r: 560, c: '#FFB020', a: 0.2, ax: 60, ay: 50, sx: 0.3, sy: 0.22, p: 1.4 },
  ] },
};

function drawRays(ctx, t, cx, cy, count, color, alpha) {
  ctx.save(); ctx.translate(cx, cy); ctx.rotate(t * 0.07); ctx.globalCompositeOperation = 'screen';
  for (let i = 0; i < count; i++) {
    const a = (i / count) * Math.PI * 2; const w = 0.055 + 0.025 * (i % 3);
    const g = ctx.createRadialGradient(0, 0, 40, 0, 0, 1250);
    g.addColorStop(0, rgba(color, alpha)); g.addColorStop(1, rgba(color, 0));
    ctx.fillStyle = g; ctx.beginPath(); ctx.moveTo(0, 0); ctx.arc(0, 0, 1400, a - w, a + w); ctx.closePath(); ctx.fill();
  }
  ctx.restore();
}

function drawBackdrop(ctx, t, themeKey, opts = {}) {
  const th = THEMES[themeKey];
  const g = ctx.createLinearGradient(0, 0, W * 0.35, H);
  g.addColorStop(0, th.base[0]); g.addColorStop(0.55, th.base[1]); g.addColorStop(1, th.base[2]);
  ctx.fillStyle = g; ctx.fillRect(0, 0, W, H);
  ctx.save(); ctx.globalCompositeOperation = 'screen';
  for (const b of th.blobs) {
    const bx = b.x * W + Math.sin(t * b.sx + b.p) * b.ax;
    const by = b.y * H + Math.cos(t * b.sy + b.p * 0.8) * b.ay;
    const rg = ctx.createRadialGradient(bx, by, 0, bx, by, b.r);
    rg.addColorStop(0, rgba(b.c, b.a)); rg.addColorStop(0.45, rgba(b.c, b.a * 0.45)); rg.addColorStop(1, rgba(b.c, 0));
    ctx.fillStyle = rg; ctx.fillRect(0, 0, W, H);
  }
  ctx.restore();
  if (opts.rays) drawRays(ctx, t, opts.rays.x, opts.rays.y, opts.rays.count || 16, opts.rays.color || '#7dd3fc', opts.rays.alpha || 0.08);
  // grid
  ctx.save(); ctx.strokeStyle = 'rgba(255,255,255,.032)'; ctx.lineWidth = 1;
  for (let x = 36; x < W; x += 72) { ctx.beginPath(); ctx.moveTo(x, 0); ctx.lineTo(x, H); ctx.stroke(); }
  for (let y = 24; y < H; y += 72) { ctx.beginPath(); ctx.moveTo(0, y); ctx.lineTo(W, y); ctx.stroke(); }
  ctx.restore();
  // particles
  ctx.save();
  for (const p of PARTICLES) {
    const yy = (((p.y * H - t * p.sp * 26) % H) + H) % H;
    const xx = p.x * W + Math.sin(t * p.sp + p.ph) * 24;
    const a = p.a * (0.55 + 0.45 * Math.sin(t * 1.5 * p.sp + p.ph));
    ctx.globalAlpha = Math.max(0, a); ctx.fillStyle = p.c;
    ctx.beginPath(); ctx.arc(xx, yy, p.r, 0, Math.PI * 2); ctx.fill();
  }
  ctx.restore();
  // vignette
  const vg = ctx.createRadialGradient(W / 2, H * 0.46, H * 0.18, W / 2, H * 0.5, H * 0.72);
  vg.addColorStop(0, 'rgba(0,0,0,0)'); vg.addColorStop(1, 'rgba(0,0,0,.5)');
  ctx.fillStyle = vg; ctx.fillRect(0, 0, W, H);
  // grain
  const gc = GRAIN[Math.floor(t * FPS) % GRAIN.length];
  ctx.save(); ctx.globalAlpha = 0.5; ctx.drawImage(gc, 0, 0, W, H); ctx.restore();
}

function drawHeader(ctx, t, sceneStart, right = 'MIỄN PHÍ 100%') {
  const a = fadeIn(t, sceneStart + 0.12, 0.4);
  if (a <= 0) return;
  const yOff = (1 - a) * -16;
  drawBrand(ctx, 94, 160 + yOff, 56, a, false);
  txt(ctx, 'Lồng tiếng video', 136, 170 + yOff, { size: 33, fam: 'BVP-B', color: '#fff', alpha: a });
  ctx.save(); ctx.globalAlpha = a;
  const tw = measure(ctx, right, 22, 'BVP-B', 0.6); const w = tw + 48;
  rr(ctx, 1016 - w, 136 + yOff, w, 46, 23); ctx.fillStyle = 'rgba(255,255,255,.08)'; ctx.fill();
  ctx.strokeStyle = 'rgba(255,255,255,.16)'; ctx.lineWidth = 1.6; ctx.stroke();
  ctx.restore();
  txt(ctx, right, 1016 - w / 2, 160 + yOff, { size: 22, fam: 'BVP-B', color: '#DDE8FF', align: 'center', baseline: 'middle', ls: 0.6, alpha: a });
}

function drawWipes(ctx, t) {
  for (const b of [B1, B2, B3, B4]) {
    const p = (t - (b - 0.32)) / 0.64;
    if (p > 0 && p < 1) {
      const e = easeInOutCubic(p);
      const x = lerp(-W * 0.75, W * 1.75, e);
      ctx.save(); ctx.translate(x, H / 2); ctx.rotate(-0.34);
      const g = ctx.createLinearGradient(-640, 0, 640, 0);
      g.addColorStop(0, 'rgba(8,102,255,0)'); g.addColorStop(0.2, 'rgba(8,102,255,.85)');
      g.addColorStop(0.45, 'rgba(160,215,255,.98)'); g.addColorStop(0.52, 'rgba(255,255,255,.98)');
      g.addColorStop(0.66, 'rgba(88,101,242,.88)'); g.addColorStop(1, 'rgba(88,101,242,0)');
      ctx.fillStyle = g; ctx.fillRect(-660, -1500, 1320, 3000);
      ctx.restore();
    }
    const fl = 1 - Math.abs(t - b) / 0.12;
    if (fl > 0) { ctx.fillStyle = `rgba(255,255,255,${fl * 0.32})`; ctx.fillRect(0, 0, W, H); }
  }
}

module.exports = {
  W, H, FPS, T, B1, B2, B3, B4, PHASE_B, VO_STARTS, VO_DURS, COL,
  clamp, lerp, inv, easeOutCubic, easeOutQuint, easeInOutCubic, easeOutBack, easeOutExpo, pop, fadeIn, pulse, rgba,
  rr, fillRR, rrPart, shadowFn, circle, tri, measure, fitSize, txt, txtC, gradText,
  loadIcons, icon, icons, drawBrand, drawPill, drawCheck, drawSpinner, drawChevron,
  drawUploadIcon, drawDownloadIcon, drawKeyOff, drawHeart, drawComment, drawShare, drawWave,
  drawBackdrop, drawHeader, drawWipes, createCanvas, QRCode, loadImage, Path2D,
};
