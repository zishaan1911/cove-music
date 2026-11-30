import { authCookie, createSession, del, readBody, storeReady, verifyGoogle } from '../_store.js';

// POST {credential: <Google ID token>, device?}  ->  {token, user}
// Used by the web app (Google button), the desktop app (same, via its local helper) and Android.
// Also sets the tv_auth cookie so the web player can stream songs.
export default async function handler(req, res) {
  if (req.method !== 'POST') return res.status(405).end();
  if (!storeReady()) return res.status(503).json({ error: 'Sign-in is not set up yet.' });
  try {
    const { credential, device } = await readBody(req);
    const user = await verifyGoogle(String(credential || ''));
    const token = await createSession(user);
    // This device is now a signed-in listener, so it leaves the "not signed in" list.
    const d = String(device || '').replace(/[^\w-]/g, '').slice(0, 40);
    if (d.length >= 6) await del(`anon:${d}`).catch(() => {});
    res.setHeader('cache-control', 'no-store');
    res.setHeader('set-cookie', authCookie(token));
    res.json({ token, user });
  } catch (e) {
    res.status(401).json({ error: e.message === 'email not verified' ? 'Your Google email isn\'t verified.' : 'Sign-in failed. Try again.' });
  }
}
