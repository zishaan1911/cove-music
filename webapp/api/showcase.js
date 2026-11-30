import { coverIds } from './_library.js';

// GET ?n=1..24 -> {covers: [id, …]}  Random album covers for the sign-in screen's cover wall.
// Open to everyone on purpose: only cover-image ids, never titles, artists or audio.
export default async function handler(req, res) {
  res.setHeader('cache-control', 'no-store');
  try {
    const ids = [...(await coverIds())];
    for (let i = ids.length - 1; i > 0; i--) { const j = Math.floor(Math.random() * (i + 1)); [ids[i], ids[j]] = [ids[j], ids[i]]; }
    const n = Math.min(24, Math.max(1, Number(req.query?.n) || 5));
    res.json({ covers: ids.slice(0, n) });
  } catch {
    res.json({ covers: [] });
  }
}
