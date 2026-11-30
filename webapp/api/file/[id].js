import { Readable } from 'node:stream';
import { pipeline } from 'node:stream/promises';
import { drive } from '../_lib.js';
import { requireSignIn } from '../_store.js';

// Songs are sent in pieces of at most this size. Players ask for the next piece as they go,
// which keeps every response well inside Vercel's limits.
const MAX_CHUNK = 2 * 1024 * 1024;

async function fetchPiece(id, range) {
  for (let attempt = 0; ; attempt++) {
    try {
      return await drive(`/files/${id}?alt=media`, { range });
    } catch (e) {
      if (attempt >= 1) throw e; // one retry for a dropped connection
    }
  }
}

export default async function handler(req, res) {
  if (!(await requireSignIn(req, res))) return;
  const id = String(req.query.id || '');
  if (!/^[\w-]{10,}$/.test(id)) return res.status(400).end();

  // Turn "bytes=0-" (or no range) into a capped range.
  const m = /^bytes=(\d+)-(\d*)$/.exec(req.headers.range || '');
  const start = m ? Number(m[1]) : 0;
  const end = m && m[2] ? Math.min(Number(m[2]), start + MAX_CHUNK - 1) : start + MAX_CHUNK - 1;

  let r;
  try {
    r = await fetchPiece(id, `bytes=${start}-${end}`);
  } catch {
    return res.status(502).end();
  }
  if (r.status === 416) return res.status(416).end();
  if (!r.ok) return res.status(r.status === 404 ? 404 : 502).end();

  res.status(r.status); // 206 for audio pieces, 200 for small files Drive sends whole
  for (const h of ['content-type', 'content-length', 'content-range']) {
    const v = r.headers.get(h);
    if (v) res.setHeader(h, v);
  }
  res.setHeader('accept-ranges', 'bytes');
  res.setHeader('cache-control', 'private, max-age=86400'); // file ids never change
  try {
    await pipeline(Readable.fromWeb(r.body), res);
  } catch {
    // Connection dropped mid-piece (listener skipped, or network hiccup): the player simply asks again.
    res.destroy();
  }
}
