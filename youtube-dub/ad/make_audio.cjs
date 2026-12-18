'use strict';
// Self-composed electronic bed + SFX for the 40s vertical ad (120 BPM, 48kHz stereo).
const fs = require('fs');
const path = require('path');

const SR = 48000, DUR = 40.0, N = SR * DUR;
const L = new Float32Array(N), R = new Float32Array(N);
const B1 = 5.85, B2 = 15.75, B3 = 24.65, B4 = 31.20;
const TAU = Math.PI * 2;

const clamp = (v, a = 0, b = 1) => Math.max(a, Math.min(b, v));
const lerp = (a, b, t) => a + (b - a) * t;
const mtof = (m) => 440 * Math.pow(2, (m - 69) / 12);

function add(i, l, r) {
  if (i < 0 || i >= N) return;
  L[i] += l; R[i] += r;
}
function peak() {
  let p = 0; for (let i = 0; i < N; i++) { const a = Math.abs(L[i]); if (a > p) p = a; const b = Math.abs(R[i]); if (b > p) p = b; }
  return p;
}

// ---------- drums ----------
function kick(t0, amp = 0.62) {
  const n = Math.floor(0.34 * SR), s0 = Math.floor(t0 * SR);
  let ph = 0;
  for (let i = 0; i < n; i++) {
    const t = i / SR, f = 44 + 105 * Math.exp(-t * 30);
    ph += TAU * f / SR;
    let v = Math.sin(ph) * Math.exp(-t * 11.5);
    v += Math.sin(TAU * 1900 * t) * Math.exp(-t * 260) * 0.14;
    v = Math.tanh(v * 1.5) * 0.72;
    const k = s0 + i; if (k >= 0 && k < N) { L[k] += v * amp; R[k] += v * amp; }
  }
}
let noiseSeed = 0x1234567;
function rnd() { noiseSeed = (noiseSeed * 1664525 + 1013904223) >>> 0; return noiseSeed / 2147483648 - 1; }

function clap(t0, amp = 0.26) {
  const n = Math.floor(0.24 * SR), s0 = Math.floor(t0 * SR);
  let lpL = 0, lpR = 0, hpL = 0, hpR = 0, prevL = 0, prevR = 0;
  for (let i = 0; i < n; i++) {
    const t = i / SR;
    // 3 short bursts then tail
    let env = 0;
    for (const off of [0, 0.012, 0.026]) { const dt = t - off; if (dt >= 0) env = Math.max(env, Math.exp(-dt * 150)); }
    env = Math.max(env, t > 0.026 ? Math.exp(-(t - 0.026) * 24) * 0.75 : 0);
    const nl = rnd(), nr = rnd();
    hpL = nl - prevL; prevL = nl; hpR = nr - prevR; prevR = nr;
    lpL += 0.42 * (hpL - lpL); lpR += 0.42 * (hpR - lpR);
    const k = s0 + i; if (k < 0 || k >= N) continue;
    L[k] += (lpL * 0.75 + nl * 0.12) * env * amp * 1.5;
    R[k] += (lpR * 0.75 + nr * 0.12) * env * amp * 1.5;
  }
}
function hat(t0, amp = 0.085, open = false, pan = 0.15) {
  const dur = open ? 0.22 : 0.065;
  const n = Math.floor(dur * SR), s0 = Math.floor(t0 * SR);
  let p1 = 0, p2 = 0, lp = 0;
  const gl = Math.cos((pan + 1) * Math.PI / 4), gr = Math.sin((pan + 1) * Math.PI / 4);
  for (let i = 0; i < n; i++) {
    const t = i / SR, x = rnd();
    p1 = x - p2 * 0.85; p2 = x + p1 * 0.4 * 0; // simple highpass-ish
    const hp = x - p1 * 0.55;
    lp += 0.7 * (hp - lp);
    const v = (hp - lp * 0.35) * Math.exp(-t * (open ? 15 : 62)) * amp;
    const k = s0 + i; if (k < 0 || k >= N) continue;
    L[k] += v * gl * 1.25; R[k] += v * gr * 1.25;
  }
}
function crash(t0, amp = 0.18) {
  const n = Math.floor(1.5 * SR), s0 = Math.floor(t0 * SR);
  let lpL = 0, lpR = 0;
  for (let i = 0; i < n; i++) {
    const t = i / SR, nl = rnd(), nr = rnd();
    lpL += 0.55 * (nl - lpL); lpR += 0.55 * (nr - lpR);
    const env = Math.exp(-t * 2.8) * (0.8 + 0.2 * Math.sin(t * 50));
    const k = s0 + i; if (k < 0 || k >= N) continue;
    L[k] += (nl - lpL * 0.6) * env * amp * 0.85;
    R[k] += (nr - lpR * 0.6) * env * amp * 0.85;
  }
}

// ---------- tonal ----------
function bass(t0, dur, midi, amp = 0.30) {
  const f = mtof(midi), n = Math.floor((dur + 0.05) * SR), s0 = Math.floor(t0 * SR);
  let p1 = 0, p2 = 0, lp = 0;
  for (let i = 0; i < n; i++) {
    const t = i / SR;
    const env = Math.min(1, t / 0.008) * (0.72 + 0.28 * Math.exp(-t * 9)) * (t > dur ? Math.max(0, 1 - (t - dur) / 0.045) : 1);
    p1 += f / SR; if (p1 > 1) p1 -= 1;
    p2 += (f * 2.006) / SR; if (p2 > 1) p2 -= 1;
    const saw = (2 * p1 - 1) * 0.65 + (2 * p2 - 1) * 0.22;
    lp += 0.11 * (saw - lp);
    const v = (Math.sin(TAU * p1) * 0.62 + lp * 0.62) * env * amp;
    const k = s0 + i; if (k < 0 || k >= N) continue;
    L[k] += v * 0.96; R[k] += v * 0.96;
  }
}

function pad(t0, dur, midis, amp = 0.06, cutoff = 0.045) {
  const n = Math.floor((dur + 0.7) * SR), s0 = Math.floor(t0 * SR);
  midis.forEach((m, idx) => {
    const f = mtof(m);
    const detL = 1 - 0.003 - idx * 0.0004, detR = 1 + 0.003 + idx * 0.0004;
    let pL = (idx * 0.31) % 1, pR = (idx * 0.57 + 0.2) % 1, lpL = 0, lpR = 0;
    const pan = 0.22 + (idx % 2 ? 1 : -1) * (0.25 + idx * 0.08);
    const gl = Math.cos((pan + 1) * Math.PI / 4), gr = Math.sin((pan + 1) * Math.PI / 4);
    for (let i = 0; i < n; i++) {
      const t = i / SR;
      const env = Math.min(1, t / 0.35) * (t > dur ? Math.max(0, 1 - (t - dur) / 0.62) : 1);
      pL += (f * detL) / SR; if (pL > 1) pL -= 1;
      pR += (f * detR) / SR; if (pR > 1) pR -= 1;
      const sawL = (2 * pL - 1) * 0.5 + Math.sin(TAU * pL * 2) * 0.14;
      const sawR = (2 * pR - 1) * 0.5 + Math.sin(TAU * pR * 2) * 0.14;
      lpL += cutoff * (sawL - lpL); lpR += cutoff * (sawR - lpR);
      const k = s0 + i; if (k < 0 || k >= N) continue;
      L[k] += lpL * env * amp * gl * 1.25;
      R[k] += lpR * env * amp * gr * 1.25;
    }
  });
}

function pluck(t0, midi, amp = 0.1, pan = 0, echo = true) {
  const f = mtof(midi);
  const play = (start, a, p) => {
    const n = Math.floor(0.34 * SR), s0 = Math.floor(start * SR);
    const gl = Math.cos((p + 1) * Math.PI / 4), gr = Math.sin((p + 1) * Math.PI / 4);
    for (let i = 0; i < n; i++) {
      const t = i / SR;
      const env = Math.min(1, t / 0.004) * Math.exp(-t * 11);
      const v = (Math.sin(TAU * f * t) * 0.75 + Math.sin(TAU * f * 2 * t) * 0.28 * Math.exp(-t * 16) + Math.sin(TAU * f * 3 * t) * 0.1 * Math.exp(-t * 26)) * env * a;
      const k = s0 + i; if (k < 0 || k >= N) continue;
      L[k] += v * gl; R[k] += v * gr;
    }
  };
  play(t0, amp, pan);
  if (echo) { play(t0 + 0.1875, amp * 0.3, -pan); play(t0 + 0.375, amp * 0.11, pan); }
}

function bell(t0, midi, amp = 0.11, pan = 0, dur = 1.6) {
  const f = mtof(midi), n = Math.floor(dur * SR), s0 = Math.floor(t0 * SR);
  const gl = Math.cos((pan + 1) * Math.PI / 4), gr = Math.sin((pan + 1) * Math.PI / 4);
  for (let i = 0; i < n; i++) {
    const t = i / SR;
    const env = Math.min(1, t / 0.005) * Math.exp(-t * 3.8);
    const v = (Math.sin(TAU * f * t) + 0.32 * Math.sin(TAU * f * 2.01 * t) * Math.exp(-t * 4) + 0.15 * Math.sin(TAU * f * 3.98 * t) * Math.exp(-t * 7)) * env * amp;
    const k = s0 + i; if (k < 0 || k >= N) continue;
    L[k] += v * gl; R[k] += v * gr;
  }
}

// ---------- sfx ----------
function popSfx(t0, amp = 0.2, f0 = 520, f1 = 980) {
  const n = Math.floor(0.11 * SR), s0 = Math.floor(t0 * SR); let ph = 0;
  for (let i = 0; i < n; i++) {
    const t = i / SR, f = f0 + (f1 - f0) * Math.min(1, t / 0.055);
    ph += TAU * f / SR;
    const v = Math.sin(ph) * Math.exp(-t * 32) * Math.min(1, t / 0.003) * amp;
    const k = s0 + i; if (k < 0 || k >= N) continue;
    L[k] += v * 0.82; R[k] += v * 0.82;
  }
}
function clickSfx(t0, amp = 0.16) {
  const n = Math.floor(0.05 * SR), s0 = Math.floor(t0 * SR);
  for (let i = 0; i < n; i++) {
    const t = i / SR, v = (rnd() * 0.5 + Math.sin(TAU * 2400 * t) * 0.6) * Math.exp(-t * 150) * amp;
    const k = s0 + i; if (k < 0 || k >= N) continue;
    L[k] += v * 0.85; R[k] += v * 0.85;
  }
}
function whoosh(tc, dur = 0.7, amp = 0.22, rev = false) {
  const n = Math.floor(dur * SR), s0 = Math.floor((tc - dur * (rev ? 0.35 : 0.55)) * SR);
  let lpL = 0, lpR = 0, lp2L = 0, lp2R = 0;
  for (let i = 0; i < n; i++) {
    const u = i / n;
    const env = Math.pow(Math.sin(Math.PI * clamp(u)), 2.2);
    const nl = rnd(), nr = rnd();
    lpL += 0.045 * (nl - lpL); lpR += 0.045 * (nr - lpR);
    lp2L += 0.22 * (lpL - lp2L); lp2R += 0.22 * (lpR - lp2R);
    const pan = rev ? 1 - u : u;
    const gl = Math.cos((pan * 1.2 - 0.1 + 1) * Math.PI / 4), gr = Math.sin((pan * 1.2 - 0.1 + 1) * Math.PI / 4);
    const k = s0 + i; if (k < 0 || k >= N) continue;
    L[k] += lp2L * env * amp * gl * 2.4;
    R[k] += lp2R * env * amp * gr * 2.4;
  }
}
function riser(tEnd, dur = 1.1, amp = 0.16) {
  const n = Math.floor(dur * SR), s0 = Math.floor((tEnd - dur) * SR);
  let lpL = 0, lpR = 0, ph = 0;
  for (let i = 0; i < n; i++) {
    const u = i / n, env = Math.pow(u, 2.2);
    const f = 220 + 780 * u * u;
    ph += TAU * f / SR;
    const nl = rnd(), nr = rnd();
    lpL += (0.02 + 0.2 * u) * (nl - lpL); lpR += (0.02 + 0.2 * u) * (nr - lpR);
    const sw = Math.sin(ph) * 0.25 + Math.sin(ph * 1.5) * 0.1;
    const vL = (lpL * 0.55 + sw) * env * amp, vR = (lpR * 0.55 + sw) * env * amp;
    const k = s0 + i; if (k < 0 || k >= N) continue;
    L[k] += vL; R[k] += vR;
  }
}
function chime(t0, notes, step = 0.075, amp = 0.12, pan = 0) {
  notes.forEach((m, i) => bell(t0 + i * step, m, amp, pan + (i % 2 ? 0.25 : -0.25), 1.4));
}

// ================= arrangement =================
const BEAT = 0.5; // 120 BPM
const PROG = [
  { root: 33, chord: [57, 60, 64, 67] },   // Am
  { root: 29, chord: [53, 57, 60, 64] },   // F
  { root: 36, chord: [60, 64, 67, 71] },   // C
  { root: 31, chord: [55, 59, 62, 67] },   // G
];
const BOUNDS = [B1, B2, B3, B4];
const kickTimes = [];
// --- drums & bass & pads & arps per bar (bar = 2s)
for (let bar = 0; bar < 20; bar++) {
  const t0 = bar * 2.0;
  const ch = PROG[bar % 4];
  const isCta = t0 >= 30;
  const intro = t0 < 6;
  const outro = t0 >= 38;
  // pads
  pad(t0, 2.0, ch.chord.map((m) => m - 12), isCta ? 0.075 : intro ? 0.052 : 0.06, isCta ? 0.06 : 0.045);
  // extra high pad shimmer in CTA
  if (isCta) pad(t0, 2.0, ch.chord.map((m) => m + 12), 0.026, 0.08);
  // bass 8th notes
  const bassPat = [0, 0, 12, 0, 0, 12, 7, 12];
  for (let e = 0; e < 8; e++) {
    const tb = t0 + e * 0.25;
    if (intro && tb < 0.5) continue;
    if (outro && tb > 39.4) continue;
    let semi = bassPat[e];
    if (isCta) semi = [0, 12, 0, 12, 0, 12, 7, 12][e];
    bass(tb, 0.21, ch.root + 12 + semi, e === 0 || e === 3 || e === 6 ? 0.34 : 0.27);
  }
  // arp 16th notes
  const arpPat = [0, 1, 2, 3, 2, 1, 2, 3, 0, 1, 2, 3, 2, 3, 1, 2];
  for (let s = 0; s < 16; s++) {
    const ta = t0 + s * 0.125;
    if (outro && ta > 39.3) continue;
    if (intro && ta < 1.0) continue;
    const chord = ch.chord;
    let m = chord[arpPat[s] % 4] + (s % 4 === 3 ? 12 : 0) + (isCta ? 12 : 0);
    let a = (s % 4 === 0 ? 0.085 : s % 2 === 0 ? 0.062 : 0.048);
    if (isCta) a *= 1.18;
    pluck(ta, m, a, (s % 2 ? 1 : -1) * (0.3 + (s % 3) * 0.12), !isCta);
  }
  // kicks: four on the floor (skip first half-beat and near end)
  for (let q = 0; q < 4; q++) {
    const tk = t0 + q * 0.5;
    if (tk > 39.45) continue;
    if (intro && tk < 0.0) continue;
    let amp = 0.6;
    if (intro && tk < 1.5) amp = 0.5;
    kick(tk, amp);
    kickTimes.push(tk);
  }
  // claps on 2 & 4 from 0.5s
  for (const q of [1, 3]) {
    const tc = t0 + q * 0.5;
    if (tc > 39.3) continue;
    clap(tc, intro && tc < 2 ? 0.18 : 0.25);
  }
  // hats 16ths
  for (let s = 0; s < 16; s++) {
    const th = t0 + s * 0.125;
    if (th > 39.35) continue;
    if (intro && th < 0.75) continue;
    if (s % 4 === 2) hat(th, 0.1, isCta && bar % 2 === 1, 0.2);
    else if (s % 2 === 0) hat(th, 0.065, false, -0.12);
    else hat(th, 0.038, false, 0.28);
  }
}

// --- crash + risers + whooshes at section boundaries
[B1, B2, B3, B4].forEach((b, i) => {
  crash(b, i === 3 ? 0.19 : 0.14);
  whoosh(b, 0.8, 0.2, false);
  whoosh(b, 0.55, 0.14, true);
  riser(b, 1.05, 0.12);
});
crash(0.0, 0.12);
crash(39.0, 0.08);

// --- CTA melody / hook (CTA section 31.2 - 39.2)
const melody = [
  [31.25, 76], [31.75, 79], [32.25, 81], [32.75, 79],
  [33.25, 76], [33.75, 72], [34.25, 74], [34.75, 76],
  [35.25, 79], [35.75, 81], [36.25, 84], [36.75, 83],
  [37.25, 81], [37.75, 79], [38.25, 76], [38.75, 79],
];
melody.forEach(([t, m], i) => {
  bell(t, m, 0.095, i % 2 ? 0.22 : -0.22, 1.3);
  bell(t + 0.25, m + 12, 0.028, i % 2 ? -0.25 : 0.25, 0.9);
});

// --- Hero hook motif in intro to grab attention: 0.0 - 3.0 and 3.76 - 5.7
[[0.0, 69], [0.5, 72], [1.0, 76], [1.5, 74], [2.0, 72], [2.5, 69], [3.0, 67], [3.76, 69], [4.08, 72], [4.33, 76], [4.58, 79], [4.83, 81]].forEach(([t, m], i) => {
  bell(t, m, 0.075 + (i > 7 ? 0.02 : 0), i % 2 ? 0.18 : -0.18, 1.1);
});

// --- SFX synced to on-screen moments
popSfx(3.76, 0.22, 420, 880);              // banner "ĐỪNG LO!"
clickSfx(10.22, 0.16); popSfx(10.25, 0.1, 700, 1100); // Dịch click
chime(11.28, [76, 79], 0.06, 0.07);       // step 1 done
chime(12.38, [79, 83], 0.06, 0.07);       // step 2 done
chime(13.58, [72, 76, 79, 84], 0.065, 0.115); // step 3 / job complete
popSfx(15.80, 0.12, 460, 920);
popSfx(19.30, 0.14, 400, 820);
popSfx(24.68, 0.14, 460, 900);
popSfx(25.44, 0.18, 420, 760); clickSfx(25.44, 0.1); // bubble tap
chime(25.80, [67, 72, 76, 79], 0.075, 0.095); // bubble activates -> Vietnamese
popSfx(31.24, 0.14, 500, 980);
chime(35.12, [72, 76, 79, 84], 0.08, 0.08, 0.1); // QR reveal
clickSfx(35.48, 0.08);
// gentle sparkle on CTA button entry
chime(35.55, [79, 84, 88], 0.065, 0.05, -0.15);

// ---------- master: normalize, soft-limit, fade in/out ----------
let pk = peak();
const target = 0.82;
const gain = target / pk;
for (let i = 0; i < N; i++) {
  const t = i / SR;
  let fade = 1;
  if (t < 0.04) fade = t / 0.04;
  // final fade: music tail fades after 39.35 (VO ends 39.51, keep bed until ~39.9)
  if (t > 39.25) fade = Math.max(0, 1 - (t - 39.25) / 0.72);
  let l = L[i] * gain * fade, r = R[i] * gain * fade;
  // gentle air/presence lift and soft clip
  l = Math.tanh(l * 1.08) / 1.08; r = Math.tanh(r * 1.08) / 1.08;
  L[i] = l; R[i] = r;
}
pk = peak();
let rms = 0; for (let i = 0; i < N; i++) rms += L[i] * L[i] + R[i] * R[i];
rms = Math.sqrt(rms / (2 * N));

// write WAV 16-bit
const outDir = path.join(__dirname, 'build'); fs.mkdirSync(outDir, { recursive: true });
const out = path.join(outDir, 'music.wav');
const dataSize = N * 2 * 2;
const buf = Buffer.alloc(44 + dataSize);
buf.write('RIFF', 0); buf.writeUInt32LE(36 + dataSize, 4); buf.write('WAVE', 8); buf.write('fmt ', 12);
buf.writeUInt32LE(16, 16); buf.writeUInt16LE(1, 20); buf.writeUInt16LE(2, 22); buf.writeUInt32LE(SR, 24);
buf.writeUInt32LE(SR * 4, 28); buf.writeUInt16LE(4, 32); buf.writeUInt16LE(16, 34); buf.write('data', 36); buf.writeUInt32LE(dataSize, 40);
for (let i = 0; i < N; i++) {
  const l = Math.max(-1, Math.min(1, L[i])), r = Math.max(-1, Math.min(1, R[i]));
  buf.writeInt16LE(Math.round(l * 32767), 44 + i * 4);
  buf.writeInt16LE(Math.round(r * 32767), 44 + i * 4 + 2);
}
fs.writeFileSync(out, buf);
console.log(`music.wav written: ${out} | peak=${pk.toFixed(3)} rms=${(20 * Math.log10(rms)).toFixed(1)} dBFS gain=${gain.toFixed(2)}`);
