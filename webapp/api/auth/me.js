import { authCookie, authToken, clearAuthCookie, endSession, sessionUser } from '../_store.js';

// GET -> {user} (or {user:null}); refreshes the tv_auth cookie for a valid session (web player streaming).
// DELETE -> sign out this device.
export default async function handler(req, res) {
  res.setHeader('cache-control', 'no-store');
  if (req.method === 'DELETE') {
    await endSession(req).catch(() => {});
    res.setHeader('set-cookie', clearAuthCookie);
    return res.json({ ok: true });
  }
  const user = await sessionUser(req).catch(() => null);
  res.setHeader('set-cookie', user ? authCookie(authToken(req)) : clearAuthCookie);
  res.json({ user: user || null });
}
