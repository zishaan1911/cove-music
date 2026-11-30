import { codeMatches, sessionCookie } from './_lib.js';

const attempts = new Map(); // per-instance brake on guessing

export default async function handler(req, res) {
  if (req.method !== 'POST') return res.status(405).end();
  const ip = String(req.headers['x-forwarded-for'] || '').split(',')[0];
  const a = attempts.get(ip) || { n: 0, t: Date.now() };
  if (Date.now() - a.t > 15 * 60 * 1000) { a.n = 0; a.t = Date.now(); }
  if (a.n >= 10) return res.status(429).json({ error: 'Too many tries. Wait 15 minutes.' });

  const body = typeof req.body === 'string' ? JSON.parse(req.body || '{}') : (req.body || {});
  if (!codeMatches(body.code)) {
    a.n++; attempts.set(ip, a);
    await new Promise(r => setTimeout(r, 600));
    return res.status(403).json({ error: 'wrong code' });
  }
  res.setHeader('set-cookie', sessionCookie());
  res.json({ ok: true });
}
