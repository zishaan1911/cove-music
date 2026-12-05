import { getJSON, merge, readBody, sessionUser, setJSON } from './_store.js';
import together from './_together.js';

// GET  -> {data}            the signed-in person's synced library data
// PUT  {data} -> {data}     merge this device's data in, return the combined result
export default async function handler(req, res) {
  if (req.query?.tg) return together(req, res); // listen together, sharing this function
  res.setHeader('cache-control', 'no-store');
  const user = await sessionUser(req).catch(() => null);
  if (!user) return res.status(401).json({ error: 'not signed in' });
  const key = `user:${user.sub}:data`;
  try {
    const stored = (await getJSON(key)) || {};
    if (req.method === 'GET') return res.json({ data: stored });
    if (req.method !== 'PUT') return res.status(405).end();
    const { data } = await readBody(req);
    const merged = merge(stored, data || {});
    const size = JSON.stringify(merged).length;
    if (size > 900_000) return res.status(413).json({ error: 'too much data' });
    await setJSON(key, merged);
    await setJSON(`user:${user.sub}:seen`, Date.now());
    res.json({ data: merged });
  } catch (e) {
    res.status(502).json({ error: 'sync failed' });
  }
}
