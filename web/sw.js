// Makes Cove installable, lets the app shell open without a connection, and keeps songs on this device
// so replays don't go back to the server (less load on it, and they play offline).
const CACHE = 'cove-shell-202611301300';
const SHELL = ['./', 'index.html', 'app.css?v=202611301300', 'app.js?v=202611301300', 'icon.svg', 'manifest.json', 'icon-192.png'];
const AUDIO = 'cove-audio-v1';   // pieces of songs, exactly as the player streamed them
const COVERS = 'cove-covers-v1'; // album covers (their ids never change)
const KEEP = [CACHE, AUDIO, COVERS];
const META = '/__cove/audio-meta';
const DEFAULT_BUDGET = 1024 ** 3; // 1 GB
const DAY = 86400000;

self.addEventListener('install', e => e.waitUntil(caches.open(CACHE).then(c => c.addAll(SHELL)).then(() => self.skipWaiting())));
self.addEventListener('activate', e => e.waitUntil(
  caches.keys().then(keys => Promise.all(keys.filter(k => !KEEP.includes(k)).map(k => caches.delete(k)))).then(() => self.clients.claim())
));

self.addEventListener('fetch', e => {
  const url = new URL(e.request.url);
  if (e.request.method !== 'GET' || url.origin !== location.origin) return;
  const song = /\/api\/file\/([\w-]+)$/.exec(url.pathname);
  if (song) return e.respondWith(songPiece(e, song[1]));
  if (/\/api\/cover\/[\w-]+$/.test(url.pathname)) return e.respondWith(cover(e));
  if (url.pathname.includes('/api/')) return;
  // Network first so updates show up right away; fall back to the cached shell when offline.
  e.respondWith(fetch(e.request).then(r => {
    const copy = r.clone(); caches.open(CACHE).then(c => c.put(e.request, copy)); return r;
  }).catch(() => caches.match(e.request).then(r => r || caches.match('index.html'))));
});

// ---- covers: cache first
async function cover(e) {
  const c = await caches.open(COVERS);
  const hit = await c.match(e.request);
  if (hit) return hit;
  const r = await fetch(e.request);
  if (r.ok) e.waitUntil(c.put(e.request, r.clone()));
  return r;
}

// ---- songs
// meta.songs[id] = { total, type, pieces: [[start, end], ...], bytes, plays, last }
let meta = null, saving = null;
async function loadMeta() {
  if (meta) return meta;
  try { meta = await (await (await caches.open(AUDIO)).match(META)).json(); } catch { meta = null; }
  meta = meta || { budget: DEFAULT_BUDGET, songs: {} };
  return meta;
}
function saveMeta() {
  clearTimeout(saving);
  saving = setTimeout(async () => {
    (await caches.open(AUDIO)).put(META, new Response(JSON.stringify(meta), { headers: { 'content-type': 'application/json' } }));
  }, 800);
}
const pieceKey = (id, start) => `/__cove/audio/${id}/${start}`;
const used = m => Object.values(m.songs).reduce((t, s) => t + s.bytes, 0);
// Frequently played songs stay; songs played once long ago go first. A play counts less as it ages.
const keepScore = s => s.plays / (1 + (Date.now() - s.last) / (30 * DAY));

async function songPiece(e, id) {
  const m = await loadMeta();
  const req = e.request;
  const range = /^bytes=(\d+)-(\d*)$/.exec(req.headers.get('range') || '');
  const start = range ? +range[1] : 0;
  const s = m.songs[id];
  if (start === 0 && s) { s.plays++; s.last = Date.now(); saveMeta(); }
  const piece = s?.pieces.find(([a, b]) => a <= start && start <= b);
  if (piece) {
    const hit = await (await caches.open(AUDIO)).match(pieceKey(id, piece[0]));
    if (hit) {
      const buf = await hit.arrayBuffer();
      const end = range && range[2] ? Math.min(piece[1], +range[2]) : piece[1];
      const body = buf.slice(start - piece[0], end - piece[0] + 1);
      const whole = !range && start === 0 && end === s.total - 1;
      return new Response(body, {
        status: whole ? 200 : 206,
        headers: { 'content-type': s.type, 'content-length': String(body.byteLength), 'accept-ranges': 'bytes',
          ...(whole ? {} : { 'content-range': `bytes ${start}-${end}/${s.total}` }) },
      });
    }
    s.pieces = s.pieces.filter(p => p !== piece); // went missing (storage cleared); fetch it again
  }
  const r = await fetch(req);
  if ((r.status === 200 || r.status === 206) && m.budget > 0) e.waitUntil(store(id, r.clone(), start).catch(() => {}));
  return r;
}

async function store(id, r, start) {
  const m = await loadMeta();
  const buf = await r.arrayBuffer();
  if (!buf.byteLength) return;
  let a = 0, b = buf.byteLength - 1, total = buf.byteLength;
  const cr = /bytes (\d+)-(\d+)\/(\d+)/.exec(r.headers.get('content-range') || '');
  if (cr) [a, b, total] = [+cr[1], +cr[2], +cr[3]];
  else if (r.status === 206) return;
  const s = m.songs[id] || (m.songs[id] = { total, type: r.headers.get('content-type') || 'audio/ogg', pieces: [], bytes: 0, plays: start === 0 ? 1 : 0, last: Date.now() });
  if (s.pieces.some(([x, y]) => x <= a && b <= y)) return; // already have these bytes
  const c = await caches.open(AUDIO);
  await c.put(pieceKey(id, a), new Response(buf));
  const old = s.pieces.find(p => p[0] === a);
  if (old) { s.bytes -= old[1] - old[0] + 1; s.pieces = s.pieces.filter(p => p !== old); }
  s.pieces.push([a, b]); s.bytes += b - a + 1; s.total = total;
  await evict(m, id);
  saveMeta();
}

async function evict(m, keep) {
  if (used(m) <= m.budget) return;
  const c = await caches.open(AUDIO);
  const order = Object.entries(m.songs).filter(([id]) => id !== keep).sort((x, y) => keepScore(x[1]) - keepScore(y[1]));
  for (const [id, s] of order) {
    if (used(m) <= m.budget * 0.9) break;
    await Promise.all(s.pieces.map(p => c.delete(pieceKey(id, p[0]))));
    delete m.songs[id];
  }
}

// ---- settings from the page: { type: 'audio-budget', budget } | { type: 'audio-clear' } | { type: 'audio-usage' }
self.addEventListener('message', e => e.waitUntil((async () => {
  const m = await loadMeta();
  const d = e.data || {};
  if (d.type === 'audio-budget') { m.budget = Math.max(0, +d.budget || 0); await evict(m, null); if (!m.budget) await clearAll(m); saveMeta(); }
  if (d.type === 'audio-clear') { await clearAll(m); saveMeta(); }
  const full = Object.values(m.songs).filter(s => s.bytes >= s.total).length;
  e.ports[0]?.postMessage({ budget: m.budget, used: used(m), songs: Object.keys(m.songs).length, full });
})()));

async function clearAll(m) {
  await caches.delete(AUDIO);
  m.songs = {};
}
