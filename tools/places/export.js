// Turns the drawings of the places into Resources/places.txt, which both apps draw themselves. The drawings are SVG,
// written by the scripts next to this one, and animations.css moves them.
//
// Needs Playwright and svgpath: NODE_PATH=... node tools/places/export.js
//
// The format, one item per line with tabs between its fields:
//   place   openings it belongs to (beginnings of their names, with ; between)   x y width height of the best part
//   open    matrix   pivot   duration delay alternates(0/1) easing   key frames: time x y degrees scaleX scaleY skewX opacity
//   close
//   clip    path                                      applies to the rest of the open group
//   fill    paint   opacity   path
//   line    paint   opacity   width   path
//   window  position in the order they light up       path
//   shine   position of its window   opacity   path   the reflection of a lit window
// A paint is RRGGBBAA, or for a gradient "x1 y1 x2 y2" and "offset RRGGBBAA" for each color. Paths only use M, L, C and Z.
const fs = require('fs'), vm = require('vm'), path = require('path'), svgpath = require('svgpath');
const { chromium } = require('playwright');

const OPENINGS = {
  kia: "King's Indian", scandi: 'Scandinavian', dutch: 'Dutch', sicilian: 'Sicilian', french: 'French', english: 'English Opening',
  italian: 'Italian Game', spanish: 'Ruy Lopez', scotch: 'Scotch Game', vienna: 'Vienna', caro: 'Caro-Kann',
  qg: "Queen's Gambit;Slav;Semi-Slav;Tarrasch", alice: "Queen's Pawn Game", camelot: "King's Gambit", nautilus: 'Pirc',
  troy: 'Nimzowitsch Defense', opera: 'Philidor', hollow: 'Four Knights', piper: 'Alekhine', laputa: 'Réti', petrov: 'Petrov',
};
const VILLAGES = ['Modern Defense', 'Bishop’s Opening', 'Hungarian Opening', 'Zukertort Opening', 'Owen Defense', 'Benoni Defense', 'Bird Opening', 'Catalan Opening',
  'Polish Opening', 'Center Game', 'Grob Opening', 'Ponziani Opening', 'Indian Defense', 'Nimzo-Larsen Attack'];

const context = vm.createContext({});
for (const file of ['scenes', 'stories', 'petrov', 'village']) vm.runInContext(fs.readFileSync(path.join(__dirname, file + '.js'), 'utf8'), context);
vm.runInContext("var windows = k => { const win = [], houses = SCENES[k].b.map((x, i) => house(x, win, i)).join(''); win.forEach(w => w.s = 'lit'); return { houses, win } }", context);
const draw = key => vm.runInContext(`scene(${JSON.stringify(key)})`, context).svg;
const crop = key => vm.runInContext(`SCENES[${JSON.stringify(key)}].crop`, context);

/** Runs in the page: the drawing as a list of shapes in groups that move. */
function read(svg) {
  const number = (el, name) => parseFloat(el.getAttribute(name) || 0);
  const matrix = m => [m.a, m.b, m.c, m.d, m.e, m.f];
  const root = new DOMMatrix();
  const out = [];
  function shape(el) {
    const n = name => number(el, name);
    const round = (x, y, w, h, rx, ry) => `M${x + rx} ${y}h${w - 2 * rx}a${rx} ${ry} 0 0 1 ${rx} ${ry}v${h - 2 * ry}a${rx} ${ry} 0 0 1 ${-rx} ${ry}h${2 * rx - w}a${rx} ${ry} 0 0 1 ${-rx} ${-ry}v${2 * ry - h}a${rx} ${ry} 0 0 1 ${rx} ${-ry}z`;
    switch (el.tagName) {
      case 'path': return el.getAttribute('d');
      case 'circle': return round(n('cx') - n('r'), n('cy') - n('r'), 2 * n('r'), 2 * n('r'), n('r'), n('r'));
      case 'ellipse': return round(n('cx') - n('rx'), n('cy') - n('ry'), 2 * n('rx'), 2 * n('ry'), n('rx'), n('ry'));
      case 'rect': {
        const rx = Math.min(n('rx'), n('width') / 2), ry = Math.min(n('rx'), n('height') / 2);
        return rx ? round(n('x'), n('y'), n('width'), n('height'), rx, ry) : `M${n('x')} ${n('y')}h${n('width')}v${n('height')}h${-n('width')}z`;
      }
    }
    throw Error('unknown ' + el.tagName);
  }
  function paint(value, el, m) {
    const url = value.match(/url\("?#([^")]+)/);
    if (!url) {
      const c = value.match(/[\d.]+/g).map(Number);
      return c.slice(0, 3).concat(c[3] === undefined ? 1 : c[3]);
    }
    const g = document.getElementById(url[1]);
    if (g.tagName !== 'linearGradient') throw Error('only linear gradients');
    const at = (name, d) => g.hasAttribute(name) ? parseFloat(g.getAttribute(name)) : d;
    let ends = [[at('x1', 0), at('y1', 0)], [at('x2', 1), at('y2', 0)]];
    if (g.getAttribute('gradientUnits') !== 'userSpaceOnUse') {
      const b = el.getBBox();
      ends = ends.map(([x, y]) => [b.x + x * b.width, b.y + y * b.height]);
    }
    ends = ends.map(([x, y]) => m.transformPoint(new DOMPoint(x, y))).map(p => [p.x, p.y]);
    return { ends, stops: [...g.children].map(s => { const c = getComputedStyle(s); return [parseFloat(s.getAttribute('offset') || 0), paint(c.stopColor, s).slice(0, 3).concat(+c.stopOpacity)] }) };
  }
  const transform = el => el.transform && el.transform.baseVal.consolidate() ? DOMMatrix.fromMatrix(el.transform.baseVal.consolidate().matrix) : new DOMMatrix();
  function key(frame) {
    const v = { x: 0, y: 0, r: 0, sx: 1, sy: 1, k: 0, o: frame.opacity === undefined ? null : +frame.opacity };
    if (frame.offsetDistance !== undefined) v.y = 74 * (1 - parseFloat(frame.offsetDistance) / 100); // only Alice walks along a path, straight up
    for (const [, name, args] of (frame.transform && frame.transform !== 'none' ? frame.transform : '').matchAll(/(\w+)\(([^)]*)\)/g)) {
      const a = args.split(',').map(parseFloat);
      if (name === 'translate') { v.x = a[0]; v.y = a[1] || 0; }
      else if (name === 'translateX') v.x = a[0];
      else if (name === 'translateY') v.y = a[0];
      else if (name === 'rotate') v.r = a[0];
      else if (name === 'scale') { v.sx = a[0]; v.sy = a.length > 1 ? a[1] : a[0]; }
      else if (name === 'scaleX') v.sx = a[0];
      else if (name === 'scaleY') v.sy = a[0];
      else if (name === 'skewX') v.k = a[0];
      else throw Error('unknown ' + name);
    }
    return v;
  }
  let windows = 0, shines = 0;
  function walk(el, m, opacity) {
    if (['defs', 'clipPath', 'title'].includes(el.tagName)) return;
    const style = getComputedStyle(el), animation = el.getAnimations()[0];
    const own = +style.opacity;
    let depth = 0;
    if (animation) {
      const timing = animation.effect.getTiming(), frames = animation.effect.getKeyframes();
      const box = el.getBBox(), origin = style.transformOrigin.split(' ').map(parseFloat);
      const isBox = style.transformBox === 'fill-box';
      const base = +(el.getAttribute('opacity') || 1);
      const keys = frames.map(f => ({ t: f.computedOffset, ...key(f) }));
      // A key frame without an opacity takes it from the ones around it, or from the drawing.
      if (keys.some(k => k.o !== null)) for (const k of keys) {
        if (k.o !== null) continue;
        if (k.t === 0 || k.t === 1) { k.o = base; continue; }
        const a = keys.filter(q => q.t < k.t && q.o !== null).pop(), b = keys.find(q => q.t > k.t && q.o !== null);
        k.o = a && b ? a.o + (b.o - a.o) * (k.t - a.t) / (b.t - a.t) : base;
      } else keys.forEach(k => k.o = base);
      // The same for the movement: fade frames keep still.
      const moves = frames.map(f => f.transform !== undefined || f.offsetDistance !== undefined);
      keys.forEach((k, i) => {
        if (moves[i] || !moves.some(Boolean)) return;
        if (k.t === 0 || k.t === 1) return;
        const a = keys.map((q, j) => j).filter(j => j < i && moves[j]).pop(), b = keys.findIndex((q, j) => j > i && moves[j]);
        const A = a === undefined ? { ...keys[0], x: 0, y: 0 } : keys[a], B = b < 0 ? A : keys[b], s = B === A ? 0 : (k.t - A.t) / (B.t - A.t);
        for (const p of ['x', 'y', 'r', 'sx', 'sy', 'k']) k[p] = A[p] + (B[p] - A[p]) * s;
      });
      out.push({ open: 1, m: matrix(m), pivot: [origin[0] + (isBox ? box.x : 0), origin[1] + (isBox ? box.y : 0)],
        time: [timing.duration / 1000, timing.delay / 1000, timing.direction === 'alternate' ? 1 : 0, style.animationTimingFunction.split(',')[0] === 'linear' ? 'linear' : 'smooth'], keys,
        kind: el.getAttribute('class') });
      m = root;
      depth = 1;
    } else {
      opacity *= own;
      m = m.multiply(transform(el));
    }
    const clip = el.getAttribute('clip-path');
    if (clip) {
      out.push({ open: 1, m: [1, 0, 0, 1, 0, 0], pivot: [0, 0], time: [0, 0, 0, 'linear'], keys: [{ t: 0, x: 0, y: 0, r: 0, sx: 1, sy: 1, k: 0, o: 1 }], kind: 'clip' });
      out.push({ clip: shape(document.querySelector(clip.slice(4, -1).replace(/"/g, '')).firstElementChild), m: matrix(m) });
    }
    if (el.tagName === 'g' || el.tagName === 'svg') for (const child of el.children) walk(child, m, opacity);
    else if (!/^url\(#f/.test(el.getAttribute('fill') || '') && !(el.tagName === 'rect' && el.getAttribute('y') === '600')) {
      const d = shape(el), at = matrix(m);
      if (el.classList.contains('w')) out.push({ window: windows++, d, m: at });
      else if (el.previousElementSibling && el.getAttribute('opacity') === '.16' && el.getAttribute('fill') === '#ffd384' && el.tagName === 'rect') out.push({ shine: shines++, o: opacity, d, m: at });
      else {
        if (style.fill !== 'none') out.push({ fill: paint(style.fill, el, m), o: opacity * +style.fillOpacity, d, m: at });
        if (style.stroke !== 'none') out.push({ line: paint(style.stroke, el, m), o: opacity, width: parseFloat(style.strokeWidth) * Math.sqrt(Math.abs(m.a * m.d - m.b * m.c)), d, m: at });
      }
    }
    if (clip) out.push({ close: 1 });
    if (depth) out.push({ close: 1 });
  }
  document.body.innerHTML = svg;
  walk(document.querySelector('svg'), root, 1);
  if (shines && shines !== windows) throw Error(`${shines} reflections of ${windows} windows`);
  return { out, windows };
}

const n = x => String(+x.toFixed(2)).replace(/^(-?)0\./, '$1.');
const color = c => c.slice(0, 3).map(x => Math.round(x)).concat(Math.round(c[3] * 255)).map(x => x.toString(16).padStart(2, '0')).join('').toUpperCase();
const paint = p => Array.isArray(p) ? color(p) : [p.ends.flat().map(n).join(' '), ...p.stops.map(([at, c]) => `${n(at)} ${color(c)}`)].join('|');
function plain(d, m) {
  let x = 0, y = 0, s = '';
  const f = v => String(+v.toFixed(1));
  let start = [0, 0];
  svgpath(d).abs().unarc().unshort().iterate(([c, ...a]) => {
    if (c === 'H') { x = a[0]; return [['L', x, y]]; }
    if (c === 'V') { y = a[0]; return [['L', x, y]]; }
    if (c === 'Z') { [x, y] = start; return; }
    const from = [x, y];
    [x, y] = a.slice(-2);
    if (c === 'M') start = [x, y];
    if (c === 'Q') return [['C', from[0] + (a[0] - from[0]) * 2 / 3, from[1] + (a[1] - from[1]) * 2 / 3, x + (a[0] - x) * 2 / 3, y + (a[1] - y) * 2 / 3, x, y]];
  }).matrix(m).iterate(([c, ...a]) => {
    if (!'MLCZ'.includes(c)) throw Error('unexpected ' + c);
    s += c + a.map(f).join(' ');
  });
  return s;
}
/** An order that lights windows all over the place, always the same. */
function order(count) {
  let seed = 12345;
  const list = [...Array(count).keys()];
  for (let i = count - 1; i > 0; i--) { seed = seed * 16807 % 2147483647; const j = seed % (i + 1); [list[i], list[j]] = [list[j], list[i]]; }
  return list;
}

(async () => {
  const browser = await chromium.launch(), page = await browser.newPage();
  await page.setContent(`<style>${fs.readFileSync(path.join(__dirname, 'animations.css'), 'utf8')}</style><body></body>`);
  const lines = [];
  const keys = [...Object.keys(OPENINGS), ...VILLAGES.map(name => vm.runInContext(`SCENES[${JSON.stringify('x ' + name)}] = village(${JSON.stringify('x ' + name)}), ${JSON.stringify('x ' + name)}`, context))];
  for (const key of keys) {
    const { out, windows } = await page.evaluate(read, draw(key)), lit = order(windows);
    lines.push(['place', OPENINGS[key] || '', crop(key).join(' ')].join('\t'));
    // Stars that twinkle come after those that don't, so that the still ones can be drawn once and kept.
    const first = out.findIndex(i => i.open && i.kind === 'tw'), rest = [];
    let i = 0;
    const isStar = i => i.fill && Array.isArray(i.fill) && i.fill.slice(0, 3).every(c => c === 255) && i.d.length < 160;
    const result = [], twinkling = [];
    for (; i < out.length; i++) {
      if (out[i].open && out[i].kind === 'tw' && i >= first && first < 6) twinkling.push(out[i], out[++i], out[++i]);
      else if (first >= 0 && first < 6 && (i < first || isStar(out[i]))) result.push(out[i]);
      else if (first < 0 || first >= 6) break;
      else break;
    }
    for (const item of [...result, ...twinkling, ...out.slice(i)]) {
      if (item.open) lines.push(['open', item.m.map(n).join(' '), item.pivot.map(n).join(' '), item.time.map(t => typeof t === 'number' ? n(t) : t).join(' '),
        item.keys.map(k => [k.t, k.x, k.y, k.r, k.sx, k.sy, k.k, k.o].map(n).join(' ')).join('|')].join('\t'));
      else if (item.close) lines.push('close');
      else if (item.clip) lines.push('clip\t' + plain(item.clip, item.m));
      else if (item.window !== undefined) lines.push(['window', lit[item.window], plain(item.d, item.m)].join('\t'));
      else if (item.shine !== undefined) lines.push(['shine', lit[item.shine], n(item.o), plain(item.d, item.m)].join('\t'));
      else if (item.fill) lines.push(['fill', paint(item.fill), n(item.o), plain(item.d, item.m)].join('\t'));
      else lines.push(['line', paint(item.line), n(item.o), n(item.width), plain(item.d, item.m)].join('\t'));
    }
    let runs = 0, depth = 0, still = false;
    for (const l of lines.slice(lines.map(l => l.startsWith('place')).lastIndexOf(true) + 1)) {
      if (l.startsWith('open')) { depth++; still = false; } else if (l === 'close') depth--; else if (!depth && !still) { runs++; still = true; }
    }
    console.log(key, out.length, 'items,', windows, 'windows,', runs, 'still layers');
  }
  fs.writeFileSync(path.join(__dirname, '../../Resources/places.txt'), lines.join('\n') + '\n');
  await browser.close();
})();
