// YouTube cookies for Sunnify, without any browser add-on.
//   node yt_cookies.mjs login   opens a separate Edge window (its own profile) to sign in to YouTube
//   node yt_cookies.mjs save    reads that profile's cookies (in the background) into ~/.tunevault/youtube-cookies.txt
// Never prints cookie values; only how many were saved.
import { spawn } from 'node:child_process';
import { existsSync, writeFileSync, mkdirSync } from 'node:fs';
import { homedir } from 'node:os';
import { join } from 'node:path';

const HOME = join(homedir(), '.tunevault');
const PROFILE = join(HOME, 'yt-login-profile');
const OUT = join(HOME, 'youtube-cookies.txt');
const PORT = 9338;
const EDGE = [
  process.env['ProgramFiles(x86)'] && join(process.env['ProgramFiles(x86)'], 'Microsoft/Edge/Application/msedge.exe'),
  process.env.ProgramFiles && join(process.env.ProgramFiles, 'Microsoft/Edge/Application/msedge.exe'),
].find(p => p && existsSync(p));
if (!EDGE) { console.error('Microsoft Edge not found.'); process.exit(1); }
mkdirSync(PROFILE, { recursive: true });
const base = [`--user-data-dir=${PROFILE}`, '--no-first-run', '--no-default-browser-check'];

if (process.argv[2] === 'login') {
  spawn(EDGE, [...base, '--new-window',
    'https://accounts.google.com/ServiceLogin?service=youtube&continue=https%3A%2F%2Fwww.youtube.com%2F'],
    { detached: true, stdio: 'ignore' }).unref();
  console.log('Sign-in window opened.');
} else if (process.argv[2] === 'save') {
  const edge = spawn(EDGE, [...base, '--headless=new', `--remote-debugging-port=${PORT}`, 'about:blank'], { stdio: 'ignore' });
  let ws;
  for (let i = 0; i < 40 && !ws; i++) {
    await new Promise(r => setTimeout(r, 250));
    try { ws = (await (await fetch(`http://127.0.0.1:${PORT}/json/version`)).json()).webSocketDebuggerUrl; } catch {}
  }
  if (!ws) { edge.kill(); console.error('Could not start Edge in the background. Close the sign-in window first.'); process.exit(1); }
  const sock = new WebSocket(ws);
  await new Promise(r => sock.addEventListener('open', r, { once: true }));
  const cookies = await new Promise(r => {
    sock.addEventListener('message', e => { const m = JSON.parse(e.data); if (m.id === 1) r(m.result?.cookies || []); });
    sock.send(JSON.stringify({ id: 1, method: 'Storage.getCookies' }));
  });
  sock.send(JSON.stringify({ id: 2, method: 'Browser.close' }));
  setTimeout(() => edge.kill(), 1500);
  const keep = cookies.filter(c => /(^|\.)(youtube|google)\.com$/.test(c.domain));
  const signedIn = keep.some(c => /youtube\.com$/.test(c.domain) && /^(__Secure-3PSID|SID|LOGIN_INFO)$/.test(c.name));
  if (!signedIn) { console.error(`Not signed in to YouTube in that window yet (${keep.length} cookies, none for an account).`); process.exit(2); }
  const lines = ['# Netscape HTTP Cookie File', ''];
  for (const c of keep) {
    const dom = (c.httpOnly ? '#HttpOnly_' : '') + c.domain;
    lines.push([dom, c.domain.startsWith('.') ? 'TRUE' : 'FALSE', c.path, c.secure ? 'TRUE' : 'FALSE',
      c.expires > 0 ? Math.floor(c.expires) : 0, c.name, c.value].join('\t'));
  }
  writeFileSync(OUT, lines.join('\n') + '\n', { mode: 0o600 });
  console.log(`Saved ${keep.length} cookies.`);
} else {
  console.log('usage: node yt_cookies.mjs login|save');
}
