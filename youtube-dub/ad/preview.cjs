'use strict';
const fs = require('fs'); const path = require('path');
const L = require('./lib.cjs'); const { drawScene1 } = require('./scene1.cjs');
(async () => {
  await L.loadIcons();
  const [,, scene, ...times] = process.argv;
  const c = L.createCanvas(L.W, L.H); const ctx = c.getContext('2d');
  for (const ts of times) {
    const t = parseFloat(ts);
    ctx.clearRect(0, 0, L.W, L.H);
    if (scene === 's1') drawScene1(ctx, t);
    else if (scene === 's2') { const m = require('./scene2.cjs'); m.drawScene2(ctx, t); }
    else if (scene === 's3') { const m = require('./scene3.cjs'); m.drawScene3(ctx, t); }
    else if (scene === 's4') { const m = require('./scene4.cjs'); m.drawScene4(ctx, t); }
    else if (scene === 's5') { const m = require('./scene5.cjs'); m.drawScene5(ctx, t); }
    else if (scene === 'full') { const m = require('./render.cjs'); m.drawFrame(ctx, t); }
    const out = path.join(__dirname, 'build', `prev_${scene}_${ts}.png`);
    fs.writeFileSync(out, c.toBuffer('image/png'));
    console.log('wrote', out);
  }
})();
