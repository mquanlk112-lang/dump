'use strict';
const fs = require('fs');
const path = require('path');
const { spawn } = require('child_process');
const { once } = require('events');
const L = require('./lib.cjs');
const { W, H, FPS, T, B1, B2, B3, B4 } = L;
const { drawScene1 } = require('./scene1.cjs');
const { drawScene2 } = require('./scene2.cjs');
const { drawScene3 } = require('./scene3.cjs');
const { drawScene4 } = require('./scene4.cjs');
const { drawScene5 } = require('./scene5.cjs');

function drawFrame(ctx, t) {
  if (t < B1) drawScene1(ctx, t);
  else if (t < B2) drawScene2(ctx, t);
  else if (t < B3) drawScene3(ctx, t);
  else if (t < B4) drawScene4(ctx, t);
  else drawScene5(ctx, t);
  L.drawWipes(ctx, t);
}

async function render(outPath, audioPath, opts = {}) {
  await L.loadIcons();
  const { crf = 18, preset = 'medium', start = 0, end = T, fps = FPS, noB = false, threads = 0 } = opts;
  fs.mkdirSync(path.dirname(outPath), { recursive: true });
  const totalFrames = Math.round((end - start) * fps);
  const args = [
    '-y', '-hide_banner', '-loglevel', 'warning',
    '-f', 'rawvideo', '-pix_fmt', 'rgba', '-s', `${W}x${H}`, '-r', String(fps), '-i', '-',
  ];
  if (audioPath) args.push('-ss', String(start), '-t', String(end - start), '-i', audioPath);
  args.push(
    '-map', '0:v:0',
  );
  if (audioPath) args.push('-map', '1:a:0');
  args.push(
    '-c:v', 'libx264', '-preset', preset, '-crf', String(crf),
    '-profile:v', 'high', '-level', '4.2',
    '-pix_fmt', 'yuv420p', '-r', String(fps),
    '-g', String(fps * 2), '-keyint_min', String(fps), '-sc_threshold', '0',
    '-x264-params', `keyint=${fps * 2}:min-keyint=${fps * 2}:scenecut=0:open-gop=0`,
    '-bf', noB ? '0' : '2', '-maxrate', '16M', '-bufsize', '32M',
    '-video_track_timescale', '90000',
    '-color_primaries', 'bt709', '-color_trc', 'bt709', '-colorspace', 'bt709',
  );
  if (audioPath) args.push('-c:a', 'aac', '-b:a', '192k', '-ar', '48000', '-ac', '2');
  if (threads > 0) args.push('-threads', String(threads));
  args.push('-t', String(end - start), '-movflags', '+faststart', outPath);

  const ff = spawn('ffmpeg', args, { stdio: ['pipe', 'inherit', 'inherit'] });
  let ffErr = null;
  ff.on('error', (e) => { ffErr = e; });
  const ffClosed = new Promise((resolve) => ff.on('close', (code) => resolve(code)));
  const canvas = L.createCanvas(W, H);
  const ctx = canvas.getContext('2d');
  const t0 = Date.now();
  for (let f = 0; f < totalFrames; f++) {
    const t = start + f / fps;
    ctx.setTransform(1, 0, 0, 1, 0, 0);
    ctx.globalAlpha = 1;
    ctx.globalCompositeOperation = 'source-over';
    ctx.clearRect(0, 0, W, H);
    drawFrame(ctx, t);
    const raw = canvas.data();
    if (!ff.stdin.write(raw)) await once(ff.stdin, 'drain');
    if (f % 150 === 0 || f === totalFrames - 1) {
      const el = ((Date.now() - t0) / 1000).toFixed(1);
      const fpsNow = ((f + 1) / ((Date.now() - t0) / 1000)).toFixed(1);
      console.log(`frame ${f + 1}/${totalFrames} t=${t.toFixed(2)}s elapsed=${el}s (${fpsNow} fps)`);
    }
    if (ffErr) throw ffErr;
  }
  ff.stdin.end();
  const code = await ffClosed;
  if (code !== 0) throw new Error(`ffmpeg exited with code ${code}`);
  console.log(`done: ${outPath} in ${((Date.now() - t0) / 1000).toFixed(1)}s`);
}

if (require.main === module) {
  const args = process.argv.slice(2);
  const get = (k, d) => { const i = args.indexOf(k); return i >= 0 ? args[i + 1] : d; };
  const out = get('--out', path.join(__dirname, 'build', 'ad-draft.mp4'));
  const audio = get('--audio', path.join(__dirname, 'build', 'mix.wav'));
  const crf = Number(get('--crf', '18'));
  const preset = get('--preset', 'medium');
  const noB = args.includes('--nob');
  const threads = Number(get('--threads', '0'));
  const start = Number(get('--start', '0'));
  const end = Number(get('--end', String(T)));
  render(out, audio === 'none' ? null : audio, { crf, preset, start, end, noB, threads }).catch((e) => { console.error(e); process.exit(1); });
}

module.exports = { drawFrame, render };
