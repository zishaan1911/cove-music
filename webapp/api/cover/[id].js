import { drive } from '../_lib.js';
import { coverIds } from '../_library.js';

// GET a cover image for the sign-in screen without signing in.
// Only ids that are album covers in the library are served; songs, lyrics and anything else get 404.
export default async function handler(req, res) {
  const id = String(req.query.id || '');
  if (!/^[\w-]{10,}$/.test(id)) return res.status(400).end();
  try {
    if (!(await coverIds()).has(id)) return res.status(404).end();
    const r = await drive(`/files/${id}?alt=media`);
    const type = r.headers.get('content-type') || '';
    if (!r.ok || !type.startsWith('image/')) return res.status(404).end();
    const buf = Buffer.from(await r.arrayBuffer());
    if (buf.length > 3 * 1024 * 1024) return res.status(404).end();
    res.setHeader('content-type', type);
    // Cover file ids never change (a new cover gets a new id), so browsers and Vercel's CDN can keep them
    // for a year: repeat views are served by the CDN without running this function.
    res.setHeader('cache-control', 'public, max-age=31536000, s-maxage=31536000, immutable');
    res.send(buf);
  } catch {
    res.status(502).end();
  }
}
