import { createHash } from 'node:crypto';
import { libraryText } from './_library.js';
import { requireSignIn } from './_store.js';

export default async function handler(req, res) {
  if (!(await requireSignIn(req, res))) return;
  try {
    const text = await libraryText();
    // The app asks again on every open; when nothing changed it gets a tiny "not modified" instead of the whole list.
    const etag = '"' + createHash('sha1').update(text).digest('base64url').slice(0, 20) + '"';
    res.setHeader('etag', etag);
    res.setHeader('cache-control', 'private, no-cache');
    if ((req.headers['if-none-match'] || '').split(/,\s*/).includes(etag)) return res.status(304).end();
    res.setHeader('content-type', 'application/json');
    res.send(text);
  } catch (e) {
    res.status(502).json({ error: String(e.message || e) });
  }
}
