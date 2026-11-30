import { storeReady } from './_store.js';

// Open to everyone: the app needs this to show the sign-in screen.
export default function handler(req, res) {
  res.setHeader('cache-control', 'no-store');
  res.json({
    mode: 'web',
    canUpload: false,
    signInRequired: true,
    // Public identifier for "Sign in with Google" (not a secret).
    googleClientId: storeReady() ? (process.env.GOOGLE_WEB_CLIENT_ID || '') : '',
  });
}
