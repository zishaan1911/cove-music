import { isOwner, redis, storeReady } from './_store.js';

// GET -> People & Stats for the library owner's desktop app (x-tv-admin header required).
// Only people who signed in with Google are included; nobody else is tracked.
const DAY = 86400;

export default async function handler(req, res) {
  res.setHeader('cache-control', 'no-store');
  if (!storeReady()) return res.status(503).json({ error: 'not set up' });
  if (!isOwner(req)) return res.status(403).json({ error: 'owner only' });
  if (req.method === 'DELETE') {
    // Remove one "not signed in" device from the list.
    const device = String(req.query?.anon || '').replace(/[^\w-]/g, '').slice(0, 40);
    if (device) await redis(['DEL', `anon:${device}`]);
    return res.json({ ok: true });
  }
  if (req.method !== 'GET') return res.status(405).end();
  try {
    // Find every signed-in person.
    const subs = new Set();
    let cursor = '0';
    do {
      const [next, keys] = await redis(['SCAN', cursor, 'MATCH', 'user:*:profile', 'COUNT', '500']);
      keys.forEach(k => subs.add(k.slice(5, -8)));
      cursor = next;
    } while (cursor !== '0' && subs.size < 5000);

    const list = [...subs];
    const now = Math.floor(Date.now() / 1000);
    const users = [];
    const songPlays = {};
    const daily = {}; // 'YYYY-MM-DD' -> plays, last 30 days, everyone
    let totalPlays = 0;

    for (let i = 0; i < list.length; i += 50) {
      const chunk = list.slice(i, i + 50);
      const keys = chunk.flatMap(s => [`user:${s}:profile`, `user:${s}:data`, `user:${s}:seen`]);
      const vals = await redis(['MGET', ...keys]);
      chunk.forEach((sub, j) => {
        const parse = v => { try { return v ? JSON.parse(v) : null; } catch { return null; } };
        const p = parse(vals[j * 3]) || {}, d = parse(vals[j * 3 + 1]) || {}, seen = Number(parse(vals[j * 3 + 2])) || 0;
        // Synced shape (see merge in _store.js): likes {id: ±ms}, playlists {id: {…, deleted?}},
        // plays {device: {songId: count}}, history [{id, at, d}].
        const history = (Array.isArray(d.history) ? d.history : []).filter(e => e && e.id && Number(e.at));
        const perSong = {};
        for (const counts of Object.values(d.plays && typeof d.plays === 'object' ? d.plays : {})) {
          if (!counts || typeof counts !== 'object') continue;
          for (const [id, n] of Object.entries(counts)) perSong[id] = (perSong[id] || 0) + (Number(n) || 0);
        }
        const plays = Object.values(perSong).reduce((a, b) => a + b, 0) || history.length;
        const lastPlay = history.reduce((m, e) => Math.max(m, Number(e.at) || 0), 0);
        const week = history.filter(e => now - e.at < 7 * DAY).length;
        for (const [id, n] of Object.entries(perSong)) songPlays[id] = (songPlays[id] || 0) + n;
        const likes = d.likes && typeof d.likes === 'object' ? Object.values(d.likes).filter(t => Number(t) > 0).length : 0;
        const lists = d.playlists && typeof d.playlists === 'object' ? Object.values(d.playlists).filter(x => x && !x.deleted).length : 0;
        const devices = d.plays && typeof d.plays === 'object' ? Object.keys(d.plays).length : 0;
        for (const e of history) {
          if (now - e.at > 30 * DAY) continue;
          const day = new Date(e.at * 1000).toISOString().slice(0, 10);
          daily[day] = (daily[day] || 0) + 1;
        }
        totalPlays += plays;
        users.push({
          name: p.name || p.email || 'Unknown', email: p.email || '', picture: p.picture || '',
          joined: p.joined || 0, lastActive: Math.max(lastPlay * 1000, seen, p.lastSignIn || 0),
          plays, playsThisWeek: week, liked: likes, playlists: lists, devices,
          recent: history.slice(-200).map(e => [e.id, e.at]), // owner's app turns ids into titles locally
        });
      });
    }
    users.sort((a, b) => b.lastActive - a.lastActive);

    // Devices that opened the app but haven't signed in (see hello.js).
    const anonKeys = [];
    cursor = '0';
    do {
      const [next, keys] = await redis(['SCAN', cursor, 'MATCH', 'anon:*', 'COUNT', '500']);
      anonKeys.push(...keys);
      cursor = next;
    } while (cursor !== '0' && anonKeys.length < 5000);
    const anonymous = [];
    for (let i = 0; i < anonKeys.length; i += 100) {
      const vals = await redis(['MGET', ...anonKeys.slice(i, i + 100)]);
      for (const v of vals) { try { if (v) anonymous.push(JSON.parse(v)); } catch { /* skip */ } }
    }
    anonymous.sort((a, b) => (b.last || 0) - (a.last || 0));
    const ms = Date.now();
    res.json({
      totals: {
        users: users.length,
        notSignedIn: anonymous.length,
        active7: users.filter(u => ms - u.lastActive < 7 * DAY * 1000).length,
        active30: users.filter(u => ms - u.lastActive < 30 * DAY * 1000).length,
        plays: totalPlays,
      },
      users, anonymous, songPlays, daily,
    });
  } catch (e) {
    res.status(502).json({ error: 'Couldn\'t load stats.', kind: e?.name || 'Error' }); // error type only, no data
  }
}
