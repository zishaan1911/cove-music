import crypto from 'node:crypto';
import { readBody, redis, sessionUser, storeReady } from './_store.js';

// Song requests: listeners share a Spotify song / album / playlist link they'd like added.
//   POST {url, name?}  anyone. Who sent it: their Google name if signed in, else the name they typed.
//   GET                library owner only (x-tv-admin header = REQUESTS_ADMIN_KEY) -> {requests}
//   PATCH {id, done, added?}  owner only: mark handled / not handled (added = songs it brought in)
//   DELETE ?id=        owner only: remove one
const LIST = 'requests';
const MAX_KEPT = 500;

const SPOTIFY = /^https:\/\/(open\.spotify\.com\/(?:intl-[a-z-]+\/)?(track|album|playlist|artist)\/[A-Za-z0-9]{10,40}|spotify\.link\/[A-Za-z0-9]{4,40})(?:[/?#][^\s]*)?$/;

function isOwner(req) {
  const want = process.env.REQUESTS_ADMIN_KEY || '';
  const got = String(req.headers['x-tv-admin'] || '');
  if (!want || got.length !== want.length) return false;
  return crypto.timingSafeEqual(Buffer.from(got), Buffer.from(want));
}

const clean = (s, n) => String(s || '').replace(/[\u0000-\u001f<>]/g, '').trim().slice(0, n);

/** Title and cover from Spotify's public oEmbed (no account needed). Best effort. */
async function describe(url) {
  try {
    const r = await fetch(`https://open.spotify.com/oembed?url=${encodeURIComponent(url)}`, { signal: AbortSignal.timeout(4000) });
    if (!r.ok) return {};
    const j = await r.json();
    return { title: clean(j.title, 200), thumb: /^https:\/\//.test(j.thumbnail_url || '') ? j.thumbnail_url : '' };
  } catch { return {}; }
}

async function readAll() {
  const raw = (await redis(['LRANGE', LIST, '0', String(MAX_KEPT - 1)])) || [];
  return raw.map(s => { try { return JSON.parse(s); } catch { return null; } }).filter(Boolean);
}

export default async function handler(req, res) {
  res.setHeader('cache-control', 'no-store');
  if (!storeReady()) return res.status(503).json({ error: 'requests are not set up yet' });
  try {
    if (req.method === 'POST') {
      const body = await readBody(req);
      const url = clean(body.url, 400).replace(/^http:\/\//, 'https://');
      const m = SPOTIFY.exec(url);
      if (!m) return res.status(400).json({ error: 'Paste a Spotify song, album or playlist link (open.spotify.com/…).' });
      const user = await sessionUser(req).catch(() => null);
      const name = user ? clean(user.name, 80) : clean(body.name, 60);
      if (!name) return res.status(400).json({ error: 'Add your name so we know who asked.' });

      // Gentle limit against floods: 20 requests per hour per address.
      const ip = String(req.headers['x-forwarded-for'] || '').split(',')[0].trim() || 'unknown';
      const rk = `rl:req:${crypto.createHash('sha256').update(ip).digest('hex').slice(0, 24)}`;
      const n = await redis(['INCR', rk]);
      if (n === 1) await redis(['EXPIRE', rk, '3600']);
      if (n > 20) return res.status(429).json({ error: 'Too many requests for now. Try again in an hour.' });

      const existing = await readAll();
      const dup = existing.find(r => r.url === url && !r.done);
      if (dup) return res.json({ ok: true, duplicate: true });

      const info = await describe(url);
      const item = {
        id: crypto.randomBytes(8).toString('hex'), url, kind: m[2] || 'link',
        title: info.title || '', thumb: info.thumb || '',
        name, signedIn: Boolean(user), at: Date.now(), done: false,
      };
      await redis(['LPUSH', LIST, JSON.stringify(item)]);
      await redis(['LTRIM', LIST, '0', String(MAX_KEPT - 1)]);
      return res.json({ ok: true });
    }

    if (!isOwner(req)) return res.status(403).json({ error: 'owner only' });

    if (req.method === 'GET') return res.json({ requests: await readAll() });

    if (req.method === 'PATCH' || req.method === 'DELETE') {
      const body = req.method === 'PATCH' ? await readBody(req) : {};
      const id = String(body.id || req.query?.id || '');
      const all = await readAll();
      const result = r => {
        const x = { ...r, done: Boolean(body.done) };
        if (Number.isInteger(body.added) && body.added >= 0) { x.added = body.added; x.addedAt = Date.now(); }
        if (!x.done) { delete x.added; delete x.addedAt; }
        return x;
      };
      const next = req.method === 'DELETE' ? all.filter(r => r.id !== id) : all.map(r => (r.id === id ? result(r) : r));
      // Rewrite the list (small, owner-only, rare).
      await redis(['DEL', LIST]);
      if (next.length) await redis(['RPUSH', LIST, ...next.map(r => JSON.stringify(r))]);
      return res.json({ ok: true, requests: next });
    }
    res.status(405).end();
  } catch {
    res.status(502).json({ error: 'Something went wrong. Try again.' });
  }
}
