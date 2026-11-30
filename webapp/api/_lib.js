// Shared helpers for the TuneVault web app's API (Vercel serverless functions).
// Environment variables (set in Vercel, never in the code):
//   GOOGLE_SA_KEY   the app's read-only service-account key (JSON)
//   INVITE_CODE     the code friends & family type in
//   SESSION_SECRET  random string used to sign the login cookie
import crypto from 'node:crypto';

const API = 'https://www.googleapis.com/drive/v3';
let token = null, tokenExp = 0;

export async function driveToken() {
  if (token && Date.now() < tokenExp) return token;
  const key = JSON.parse(process.env.GOOGLE_SA_KEY);
  const now = Math.floor(Date.now() / 1000);
  const b64 = o => Buffer.from(JSON.stringify(o)).toString('base64url');
  const unsigned = `${b64({ alg: 'RS256', typ: 'JWT' })}.${b64({
    iss: key.client_email, scope: 'https://www.googleapis.com/auth/drive.readonly',
    aud: key.token_uri || 'https://oauth2.googleapis.com/token', iat: now, exp: now + 3600,
  })}`;
  const sig = crypto.createSign('RSA-SHA256').update(unsigned).sign(key.private_key, 'base64url');
  const r = await fetch(key.token_uri || 'https://oauth2.googleapis.com/token', {
    method: 'POST',
    headers: { 'content-type': 'application/x-www-form-urlencoded' },
    body: new URLSearchParams({ grant_type: 'urn:ietf:params:oauth:grant-type:jwt-bearer', assertion: `${unsigned}.${sig}` }),
  });
  if (!r.ok) throw new Error(`Google token error ${r.status}`);
  const j = await r.json();
  token = j.access_token;
  tokenExp = Date.now() + (j.expires_in - 120) * 1000;
  return token;
}

export async function drive(path, headers = {}) {
  return fetch(`${API}${path}`, { headers: { authorization: `Bearer ${await driveToken()}`, ...headers } });
}

// ---- login cookie: "<expiry>.<hmac>" ----
const COOKIE = 'tv_session';
const sign = v => crypto.createHmac('sha256', process.env.SESSION_SECRET || '').update(String(v)).digest('base64url');

export function sessionCookie() {
  const exp = Date.now() + 365 * 86400 * 1000;
  return `${COOKIE}=${exp}.${sign(exp)}; Path=/; Max-Age=${365 * 86400}; HttpOnly; Secure; SameSite=Lax`;
}

export function isLoggedIn(req) {
  const m = (req.headers.cookie || '').match(/(?:^|;\s*)tv_session=([^;]+)/);
  if (!m) return false;
  const [exp, mac] = m[1].split('.');
  if (!exp || !mac || Number(exp) < Date.now()) return false;
  const good = sign(exp);
  return mac.length === good.length && crypto.timingSafeEqual(Buffer.from(mac), Buffer.from(good));
}

export function codeMatches(code) {
  const a = crypto.createHash('sha256').update(String(code || '').trim()).digest();
  const b = crypto.createHash('sha256').update(String(process.env.INVITE_CODE || '')).digest();
  return Boolean(process.env.INVITE_CODE) && crypto.timingSafeEqual(a, b);
}

// OPEN_ACCESS=1 in Vercel lets anyone with the address listen, with no invite code.
// Remove it (and redeploy) to bring the invite code back.
export const openAccess = () => process.env.OPEN_ACCESS === '1';

export function requireLogin(req, res) {
  if (openAccess() || isLoggedIn(req)) return true;
  res.status(401).json({ error: 'invite code needed' });
  return false;
}
