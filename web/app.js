/* TuneVault web player: shared by the Windows desktop app and the iPhone/browser web app.
   Talks to a small backend:  api/config, api/library, api/file/<id>  (+ api/upload*, api/jobs on desktop,
   api/login on the web).  Likes, playlists and listening history stay in this browser (localStorage). */
'use strict';

// ---------------------------------------------------------------- helpers
const $ = (s, el = document) => el.querySelector(s);
const $$ = (s, el = document) => [...el.querySelectorAll(s)];
const esc = s => String(s ?? '').replace(/[&<>"']/g, c => ({ '&': '&amp;', '<': '&lt;', '>': '&gt;', '"': '&quot;', "'": '&#39;' }[c]));
const fmt = sec => { sec = Math.max(0, Math.floor(sec || 0)); return `${Math.floor(sec / 60)}:${String(sec % 60).padStart(2, '0')}`; };
const hash = s => { let h = 0; for (const c of String(s)) h = (h * 31 + c.charCodeAt(0)) | 0; return Math.abs(h); };
const store = {
  get(k, d) { try { const v = localStorage.getItem('tv.' + k); return v == null ? d : JSON.parse(v); } catch { return d; } },
  set(k, v) { try { localStorage.setItem('tv.' + k, JSON.stringify(v)); } catch { /* private mode etc. */ } },
};
const fileUrl = id => `api/file/${encodeURIComponent(id)}`;
// On the web, covers come from a public address the server's CDN can keep, so they don't run the server each time.
const artUrl = id => S.config?.mode === 'web' ? `api/cover/${encodeURIComponent(id)}` : fileUrl(id);
function rng(seed) { let s = seed >>> 0 || 1; return () => ((s = (s * 1664525 + 1013904223) >>> 0) / 4294967296); }
function shuffled(arr, rand = Math.random) { const a = arr.slice(); for (let i = a.length - 1; i > 0; i--) { const j = Math.floor(rand() * (i + 1)); [a[i], a[j]] = [a[j], a[i]]; } return a; }

function toast(msg) {
  const t = $('#toast'); t.textContent = msg; t.hidden = false;
  clearTimeout(toast.t); toast.t = setTimeout(() => (t.hidden = true), 2200);
}

const svg = (d, { size = 22, fill = false, sw = 2 } = {}) =>
  `<svg width="${size}" height="${size}" viewBox="0 0 24 24" ${fill ? 'fill="currentColor"' : `fill="none" stroke="currentColor" stroke-width="${sw}" stroke-linecap="round" stroke-linejoin="round"`} aria-hidden="true">${d}</svg>`;
const IC = {
  play: s => svg('<path d="M7 4.6v14.8c0 .9 1 1.4 1.7.9l11.2-7.4c.6-.4.6-1.3 0-1.7L8.7 3.8C8 3.3 7 3.8 7 4.6z"/>', { size: s, fill: true }),
  pause: s => svg('<rect x="5.5" y="3.5" width="4.6" height="17" rx="1.3"/><rect x="13.9" y="3.5" width="4.6" height="17" rx="1.3"/>', { size: s, fill: true }),
  next: s => svg('<path d="M3.5 6.2v11.6c0 .8.9 1.3 1.6.8L13 13v4.8c0 .8.9 1.3 1.6.8l8-5.8c.5-.4.5-1.2 0-1.6l-8-5.8c-.7-.5-1.6 0-1.6.8V11L5.1 5.4c-.7-.5-1.6 0-1.6.8z"/>', { size: s, fill: true }),
  prev: s => svg('<path d="M20.5 6.2v11.6c0 .8-.9 1.3-1.6.8L11 13v4.8c0 .8-.9 1.3-1.6.8l-8-5.8c-.5-.4-.5-1.2 0-1.6l8-5.8c.7-.5 1.6 0 1.6.8V11l7.9-5.6c.7-.5 1.6 0 1.6.8z"/>', { size: s, fill: true }),
  shuffle: s => svg('<path d="M16 3h5v5M4 20 21 3M21 16v5h-5M15 15l6 6M4 4l5 5"/>', { size: s }),
  repeat: s => svg('<path d="M17 2l4 4-4 4M3 11V9a3 3 0 0 1 3-3h15M7 22l-4-4 4-4M21 13v2a3 3 0 0 1-3 3H3"/>', { size: s }),
  repeat1: s => svg('<path d="M17 2l4 4-4 4M3 11V9a3 3 0 0 1 3-3h15M7 22l-4-4 4-4M21 13v2a3 3 0 0 1-3 3H3"/><path d="M11.5 10.5 13 9.5v5"/>', { size: s }),
  heart: s => svg('<path d="M12 20.5s-7.3-4.4-9.5-9.1C1 8.2 2.9 4.5 6.5 4.5c2.2 0 3.6 1.3 5.5 3.4 1.9-2.1 3.3-3.4 5.5-3.4 3.6 0 5.5 3.7 4 6.9-2.2 4.7-9.5 9.1-9.5 9.1z"/>', { size: s, fill: true }),
  heartO: s => svg('<path d="M12 20.5s-7.3-4.4-9.5-9.1C1 8.2 2.9 4.5 6.5 4.5c2.2 0 3.6 1.3 5.5 3.4 1.9-2.1 3.3-3.4 5.5-3.4 3.6 0 5.5 3.7 4 6.9-2.2 4.7-9.5 9.1-9.5 9.1z"/>', { size: s }),
  lyrics: s => svg('<path d="M4 5.5h16a1 1 0 0 1 1 1v9a1 1 0 0 1-1 1h-9l-4.5 3.5v-3.5H4a1 1 0 0 1-1-1v-9a1 1 0 0 1 1-1z"/><path d="M7.5 9.5h9M7.5 12.5h5.5"/>', { size: s }),
  queue: s => svg('<path d="M8 6h12M8 12h12M8 18h12"/><circle cx="4" cy="6" r="1" fill="currentColor"/><circle cx="4" cy="12" r="1" fill="currentColor"/><circle cx="4" cy="18" r="1" fill="currentColor"/>', { size: s }),
  chev: s => svg('<path d="m9 5 7 7-7 7"/>', { size: s, sw: 2.6 }),
  back: s => svg('<path d="m15 5-7 7 7 7"/>', { size: s, sw: 2.6 }),
  down: s => svg('<path d="m6 9 6 6 6-6"/>', { size: s, sw: 2.4 }),
  list: s => svg('<path d="M4 6h11M4 11h11M4 16h7"/><path d="M19 6v10.5a2.5 2.5 0 1 1-2-2.45"/>', { size: s }),
  person: s => svg('<circle cx="12" cy="8.5" r="4"/><path d="M4.5 20c1.3-3.7 4.2-5.5 7.5-5.5s6.2 1.8 7.5 5.5"/>', { size: s }),
  album: s => svg('<rect x="3.5" y="3.5" width="17" height="17" rx="3"/><circle cx="12" cy="12" r="3.5"/>', { size: s }),
  note: s => svg('<path d="M9 18V5l11-2v13"/><circle cx="6.5" cy="18" r="2.5"/><circle cx="17.5" cy="16" r="2.5"/>', { size: s }),
  download: s => svg('<circle cx="12" cy="12" r="9"/><path d="M12 7.5v8M8.5 12.5 12 16l3.5-3.5"/>', { size: s }),
  mini: s => svg('<rect x="3" y="5" width="18" height="14" rx="2.5"/><rect x="11.5" y="11" width="7" height="5.5" rx="1.2" fill="currentColor" stroke="none"/>', { size: s }),
  moon: s => svg('<path d="M20 14.5A8.5 8.5 0 0 1 9.5 4a8.5 8.5 0 1 0 10.5 10.5z"/>', { size: s }),
  chart: s => svg('<path d="M5 20V11M12 20V5M19 20v-6"/>', { size: s, sw: 2.4 }),
  eq: s => svg('<path d="M4 7h10M18 7h2M4 17h4M12 17h8"/><circle cx="16" cy="7" r="2"/><circle cx="10" cy="17" r="2"/>', { size: s }),
  plus: s => svg('<path d="M12 5v14M5 12h14"/>', { size: s, sw: 2.4 }),
};

/** Artwork, or a soft mesh of the album's colours when there's no cover. */
const mesh = seed => {
  const h = hash(seed || '') % 360;
  return `background:radial-gradient(60% 60% at 22% 18%,hsl(${(h + 25) % 360} 90% 68%) 0,transparent 70%),radial-gradient(55% 55% at 85% 35%,hsl(${(h + 330) % 360} 75% 58%) 0,transparent 70%),radial-gradient(70% 70% at 40% 95%,hsl(${(h + 250) % 360} 70% 45%) 0,transparent 70%),hsl(${h} 48% 15%)`;
};
// Caption strips take the cover's real average colour (darkened so white text stays readable).
window.tvTint = img => {
  const host = img.closest('.pick'); if (!host) return;
  try {
    const c = document.createElement('canvas'); c.width = c.height = 8;
    const x = c.getContext('2d'); x.drawImage(img, 0, 0, 8, 8);
    const d = x.getImageData(0, 0, 8, 8).data; let r = 0, g = 0, b = 0;
    for (let i = 0; i < d.length; i += 4) { r += d[i]; g += d[i + 1]; b += d[i + 2]; }
    const n = d.length / 4, k = 0.42;
    host.style.background = `rgb(${(r / n * k) | 0},${(g / n * k) | 0},${(b / n * k) | 0})`;
  } catch { /* cross-origin image: keep the name-based tone */ }
};
const tone = (seed, l = 16) => `hsl(${hash(seed || '') % 360} 42% ${l}%)`;
function art(id, seed, extra = '') {
