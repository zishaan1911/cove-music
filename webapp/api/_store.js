// Accounts & sync storage for TuneVault (Vercel serverless).
// Uses Upstash Redis over its REST API. The Vercel ↔ Upstash integration sets either
// KV_REST_API_URL / KV_REST_API_TOKEN or UPSTASH_REDIS_REST_URL / UPSTASH_REDIS_REST_TOKEN.
import crypto from 'node:crypto';

const URL_ = process.env.KV_REST_API_URL || process.env.UPSTASH_REDIS_REST_URL;
const TOKEN = process.env.KV_REST_API_TOKEN || process.env.UPSTASH_REDIS_REST_TOKEN;
export const storeReady = () => Boolean(URL_ && TOKEN);

export async function redis(cmd) {
  const r = await fetch(URL_, {
    method: 'POST',
    headers: { authorization: `Bearer ${TOKEN}`, 'content-type': 'application/json' },
    body: JSON.stringify(cmd),
  });
  if (!r.ok) throw new Error(`store error ${r.status}`);
  return (await r.json()).result;
}

export async function getJSON(key) {
  const v = await redis(['GET', key]);
  return v ? JSON.parse(v) : null;
}
export async function setJSON(key, value, ttlSeconds) {
  const cmd = ['SET', key, JSON.stringify(value)];
  if (ttlSeconds) cmd.push('EX', String(ttlSeconds));
  return redis(cmd);
}
export const del = key => redis(['DEL', key]);

// ---- sessions: random token -> user; only a hash of the token is stored ----
const SESSION_TTL = 365 * 86400;
const hashToken = t => crypto.createHash('sha256').update(t).digest('hex');

export async function createSession(user) {
  const token = crypto.randomBytes(32).toString('base64url');
  await setJSON(`sess:${hashToken(token)}`, user, SESSION_TTL);
  const prev = (await getJSON(`user:${user.sub}:profile`)) || {};
  await setJSON(`user:${user.sub}:profile`, { ...user, joined: prev.joined || Date.now(), lastSignIn: Date.now() });
  return token;
}

/** The sign-in token from "Authorization: Bearer …" (apps) or the tv_auth cookie (web player: audio and images). */
export function authToken(req) {
  const m = /^Bearer\s+(.+)$/i.exec(req.headers.authorization || '');
  if (m) return m[1].trim();
  const c = /(?:^|;\s*)tv_auth=([A-Za-z0-9_-]{20,})/.exec(req.headers.cookie || '');
  return c ? c[1] : '';
}

// Songs stream in many small requests; remember recent sessions briefly instead of asking the database each time.
const sessionCache = new Map();

export async function sessionUser(req) {
  const token = authToken(req);
  if (!token || !storeReady()) return null;
  const h = hashToken(token);
  const hit = sessionCache.get(h);
  if (hit && hit.exp > Date.now()) return hit.user;
  const user = await getJSON(`sess:${h}`);
  if (user) {
    if (sessionCache.size > 2000) sessionCache.clear();
    sessionCache.set(h, { user, exp: Date.now() + 10 * 60 * 1000 });
  }
  return user;
}

export async function endSession(req) {
  const token = authToken(req);
  if (token && storeReady()) {
    sessionCache.delete(hashToken(token));
    await del(`sess:${hashToken(token)}`);
  }
}

export const authCookie = token => `tv_auth=${token}; Path=/; Max-Age=${SESSION_TTL}; HttpOnly; Secure; SameSite=Lax`;
export const clearAuthCookie = 'tv_auth=; Path=/; Max-Age=0; HttpOnly; Secure; SameSite=Lax';

/** Listening needs a Google sign-in. Returns the user, or answers 401 and returns null. */
export async function requireSignIn(req, res) {
  const user = await sessionUser(req).catch(() => null);
  if (user) return user;
  res.setHeader('cache-control', 'no-store');
  res.status(401).json({ error: 'sign in needed' });
  return null;
}

// ---- Google sign-in: check an ID token Google issued for our web client ----
export async function verifyGoogle(idToken) {
  const clientId = process.env.GOOGLE_WEB_CLIENT_ID;
  const r = await fetch(`https://oauth2.googleapis.com/tokeninfo?id_token=${encodeURIComponent(idToken)}`);
  if (!r.ok) throw new Error('invalid sign-in');
  const t = await r.json();
  const issuerOk = t.iss === 'accounts.google.com' || t.iss === 'https://accounts.google.com';
  if (!issuerOk || t.aud !== clientId || Number(t.exp) * 1000 < Date.now()) throw new Error('invalid sign-in');
  if (t.email_verified !== 'true' && t.email_verified !== true) throw new Error('email not verified');
  return { sub: t.sub, email: t.email, name: t.name || t.email, picture: t.picture || '' };
}

// ---- merging synced data from several devices ----
// likes:      { songId: ts }            positive = liked at ts, negative = unliked at |ts|; newest wins
// playlists:  { id: {name, songIds, createdAt, updatedAt, deleted} }   newest updatedAt wins
// plays:      { deviceId: { songId: count } }   per device, take the larger count
// history:    [ {id, at, d} ]           union, newest 3000
// taste:      { onboarded, favArtists, favGenres, favLanguages, updatedAt }   newest wins
// prefs:      { onlineLyrics, updatedAt }   newest wins
export function merge(a = {}, b = {}) {
  const out = {};
  out.likes = { ...(a.likes || {}) };
  for (const [id, ts] of Object.entries(b.likes || {})) {
    if (!(id in out.likes) || Math.abs(ts) > Math.abs(out.likes[id])) out.likes[id] = ts;
  }
  out.playlists = { ...(a.playlists || {}) };
  for (const [id, p] of Object.entries(b.playlists || {})) {
    if (!out.playlists[id] || (p.updatedAt || 0) > (out.playlists[id].updatedAt || 0)) out.playlists[id] = p;
  }
  out.plays = {};
  for (const src of [a.plays || {}, b.plays || {}]) {
    for (const [dev, counts] of Object.entries(src)) {
      const d = (out.plays[dev] ||= {});
      for (const [id, n] of Object.entries(counts)) d[id] = Math.max(d[id] || 0, n);
    }
  }
  const seen = new Set();
  out.history = [...(a.history || []), ...(b.history || [])]
    .filter(e => { const k = `${e.d}|${e.at}|${e.id}`; if (seen.has(k)) return false; seen.add(k); return true; })
    .sort((x, y) => x.at - y.at).slice(-3000);
  const newer = (x, y) => ((y?.updatedAt || 0) > (x?.updatedAt || 0) ? y : x) || undefined;
  out.taste = newer(a.taste, b.taste);
  out.prefs = newer(a.prefs, b.prefs);
  return out;
}

export async function readBody(req) {
  if (req.body && typeof req.body === 'object') return req.body;
  if (typeof req.body === 'string') return JSON.parse(req.body || '{}');
  let s = ''; for await (const c of req) s += c;
  return s ? JSON.parse(s) : {};
}

// Library owner (desktop app) check: header x-tv-admin must equal REQUESTS_ADMIN_KEY.
export function isOwner(req) {
  const want = process.env.REQUESTS_ADMIN_KEY || '';
  const got = String(req.headers['x-tv-admin'] || '');
  if (!want || got.length !== want.length) return false;
  return crypto.timingSafeEqual(Buffer.from(got), Buffer.from(want));
}
