import { readBody, redis, sessionUser, storeReady } from './_store.js';

// POST {device, platform, app} from apps that are open but not signed in.
// Lets the library owner see people who haven't signed in yet: device type, rough location, first/last visit.
// Kept 90 days; removed when that device signs in.
export default async function handler(req, res) {
  res.setHeader('cache-control', 'no-store');
  if (req.method !== 'POST') return res.status(405).end();
  if (!storeReady()) return res.json({ ok: true });
  try {
    const body = await readBody(req);
    const device = String(body.device || '').replace(/[^\w-]/g, '').slice(0, 40);
    if (device.length < 6) return res.status(400).json({ error: 'bad device' });
    if (await sessionUser(req).catch(() => null)) return res.json({ ok: true }); // signed in: nothing to record
    const key = `anon:${device}`;
    const prev = JSON.parse((await redis(['GET', key])) || 'null') || {};
    const dec = v => { try { return decodeURIComponent(String(v || '')); } catch { return ''; } };
    const now = Date.now();
    const item = {
      device,
      platform: String(body.platform || '').slice(0, 40) || prev.platform || '',
      app: String(body.app || '').slice(0, 20) || prev.app || '',
      country: String(req.headers['x-vercel-ip-country'] || prev.country || '').slice(0, 4),
      city: dec(req.headers['x-vercel-ip-city']).slice(0, 60) || prev.city || '',
      first: prev.first || now,
      last: now,
      // One "visit" per 30 minutes of activity.
      visits: (prev.visits || 0) + (now - (prev.last || 0) > 30 * 60 * 1000 ? 1 : 0),
    };
    await redis(['SET', key, JSON.stringify(item), 'EX', String(90 * 86400)]);
    res.json({ ok: true });
  } catch {
    res.json({ ok: true }); // never get in the way of the app
  }
}
