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
