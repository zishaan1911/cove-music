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
  share: s => svg('<path d="M12 3.5v11M7.5 8 12 3.5 16.5 8"/><path d="M8 11H6.5a2 2 0 0 0-2 2v6a2 2 0 0 0 2 2h11a2 2 0 0 0 2-2v-6a2 2 0 0 0-2-2H16"/>', { size: s }),
  together: s => svg('<circle cx="9" cy="8.5" r="3.5"/><path d="M2.5 19.5c1-3.3 3.4-5 6.5-5s5.5 1.7 6.5 5"/><circle cx="17" cy="9" r="2.8"/><path d="M16.5 14.6c2.5.1 4.2 1.6 5 4.4"/>', { size: s }),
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
  const img = id ? `<img class="img" loading="lazy" alt="" src="${artUrl(id)}" onerror="this.remove()" onload="tvTint(this)" style="position:absolute;inset:0">` : '';
  return `<div class="ph" style="${mesh(seed)}">${img}${extra}</div>`;
}

// ---------------------------------------------------------------- state
const DEFAULT_USER = { liked: [], playlists: [], plays: {}, history: [], recent: [], onboarded: false, favArtists: [], favGenres: [], favLanguages: [] };
const S = {
  config: { mode: 'web', canUpload: false },
  songs: [], byId: new Map(), albums: [], artists: [], mixes: [],
  user: Object.assign({}, DEFAULT_USER, store.get('user', {})),
  queue: [], order: [], pos: -1, shuffle: false, repeat: 0, // repeat: 0 off, 1 all, 2 one
  panel: null, jobs: [], lists: new Map(), lyrics: null,
};
const saveUser = () => { store.set('user', S.user); Account.schedule(); };
const deviceId = () => { let d = store.get('deviceId', ''); if (!d) { d = 'w' + Math.random().toString(36).slice(2, 10); store.set('deviceId', d); } return d; };
const liked = id => S.user.liked.includes(id);

async function api(path, opts = {}) {
  const r = await fetch(path, { credentials: 'same-origin', ...opts });
  if (r.status === 401) { Account.forget(); showGate(); throw new Error('locked'); }
  if (!r.ok) throw new Error(`${path}: ${r.status}`);
  return r;
}

// ---------------------------------------------------------------- library
async function loadLibrary() {
  const data = await (await api('api/library')).json();
  const songs = (data.songs || []).map((s, i) => {
    const artist = s.artist || 'Unknown artist';
    const albumArtist = s.albumArtist && s.albumArtist !== artist ? s.albumArtist : '';
    const owner = albumArtist || artist;
    const album = s.album || 'Unknown album';
    return {
      id: s.id, title: s.title || 'Untitled', artist, album, albumArtist, owner,
      albumKey: owner + '\u001f' + album, track: s.track || 0, disc: s.disc || 0,
      duration: s.duration || 0, art: s.art || null, genre: s.genre || '', year: s.year || 0,
      addedAt: s.added || i, lyrics: s.lyrics || null, lang: s.lang || 'Other', size: s.size || 0,
      lead: s.lead || 0, trail: s.trail || 0, // seconds of silence at each end, skipped so songs follow on with no break
    };
  });
  S.songs = songs;
  S.byId = new Map(songs.map(s => [s.id, s]));
  derive();
}

// Collaborations: "A, B", "A/B", "A feat. B" and "A x B" are always several artists. "A & B" and "A and B"
// only when every part is also an artist on their own somewhere in the library, so duos ("Simon & Garfunkel",
// "Vishal & Shekhar") stay one artist. "(feat. C)" in a title adds C too.
const ARTIST_SPLIT = /\s*(?:,|;|\s+(?:feat\.?|ft\.?|featuring|x|vs\.?)\s+)\s*/i;
const ARTIST_AND = /\s+(?:&|and)\s+/i;
const ARTIST_SLASH = /\s*\/\s*/; // "A/B", but not names like "AC/DC" where every part is tiny
const slashParts = p => { const w = p.split(ARTIST_SLASH).map(x => x.trim()).filter(Boolean); return w.length > 1 && w.some(x => x.length > 2) ? w : [p]; };
const TITLE_FEAT = /[([]\s*(?:feat\.?|ft\.?|featuring|with)\s+([^)\]]+)[)\]]/i;
function splitArtists(songs) {
  const strong = s => (s.artist || '').split(ARTIST_SPLIT).map(x => x.trim()).filter(Boolean).flatMap(slashParts);
  const solo = new Set();
  for (const s of songs) for (const p of strong(s)) if (!ARTIST_AND.test(p)) solo.add(p.toLowerCase());
  const names = new Map(); // one spelling per artist, whatever the case
  const named = x => { const k = x.toLowerCase(); if (!names.has(k)) names.set(k, x); return names.get(k); };
  for (const s of songs) {
    const parts = strong(s);
    const feat = TITLE_FEAT.exec(s.title || '');
    if (feat) parts.push(...feat[1].split(ARTIST_SPLIT).map(x => x.trim()).filter(Boolean).flatMap(slashParts));
    const out = [];
    for (const p of parts) {
      const w = p.split(ARTIST_AND).map(x => x.trim()).filter(Boolean);
      out.push(...(w.length > 1 && w.every(x => solo.has(x.toLowerCase())) ? w : [p]));
    }
    s.artists = [...new Set((out.length ? out : [s.artist]).map(named))];
  }
}
const byArtist = (s, name) => s.artists.includes(name);

const inAlbumOrder = (a, b) => a.disc - b.disc || a.track - b.track || a.title.localeCompare(b.title);

function derive() {
  const albums = new Map(), artists = new Map();
  splitArtists(S.songs);
  for (const s of S.songs) {
    if (!albums.has(s.albumKey)) albums.set(s.albumKey, { key: s.albumKey, title: s.album, artist: s.owner, songs: [] });
    albums.get(s.albumKey).songs.push(s);
    for (const a of s.artists) {
      if (!artists.has(a)) artists.set(a, { name: a, songs: [] });
      artists.get(a).songs.push(s);
    }
  }
  S.albums = [...albums.values()].map(a => ({ ...a, songs: a.songs.sort(inAlbumOrder), art: a.songs.find(x => x.art)?.art }))
    .sort((a, b) => a.title.localeCompare(b.title));
  S.artists = [...artists.values()].map(a => ({ ...a, art: a.songs.find(x => x.art)?.art }))
    .sort((a, b) => a.name.localeCompare(b.name));
  S.mixes = recommend();
}

const newestFirst = list => list.slice().sort((a, b) => b.addedAt - a.addedAt);
const mostPlayed = list => list.filter(s => S.user.plays[s.id] > 0).sort((a, b) => S.user.plays[b.id] - S.user.plays[a.id]);

// ---------------------------------------------------------------- recommendations (runs locally)
function recommend() {
  const u = S.user, now = Date.now() / 1000, DAY = 86400;
  // Language filter: suggestions only come from the languages picked in onboarding.
  const inLang = u.favLanguages.length ? S.songs.filter(s => u.favLanguages.includes(s.lang)) : [];
  const songs = inLang.length ? inLang : S.songs;
  if (!songs.length) return [];
  const likedSet = new Set(u.liked), played = new Set(Object.keys(u.plays));
  const history = u.history.filter(e => S.byId.has(e.id));
  const today = Math.floor(now / DAY);
  const artistAff = {}, genreAff = {}, lastPlayed = {};
  const add = (m, k, w) => { if (k) m[k] = (m[k] || 0) + w; };
  for (const e of history) {
    const s = S.byId.get(e.id); const w = Math.exp(-Math.max(0, now - e.at) / (30 * DAY));
    s.artists.forEach(a => add(artistAff, a, w)); add(genreAff, s.genre, w); lastPlayed[s.id] = Math.max(lastPlayed[s.id] || 0, e.at);
  }
  for (const id of likedSet) { const s = S.byId.get(id); if (s) { s.artists.forEach(a => add(artistAff, a, 2)); add(genreAff, s.genre, 1.5); } }
  u.favArtists.forEach(a => add(artistAff, a, 3));
  u.favGenres.forEach(g => add(genreAff, g, 2));
  const score = s => Math.max(0, ...s.artists.map(a => artistAff[a] || 0)) + 0.6 * (genreAff[s.genre] || 0) + (likedSet.has(s.id) ? 1.5 : 0);
  const mixes = [];
  const mix = (id, title, subtitle, list) => list.length >= 3 && mixes.push({ id, title, subtitle, songs: list, art: list.find(s => s.art)?.art });

  if (!history.length && !likedSet.size && !u.favArtists.length && !u.favGenres.length) {
    // Round-robin across artists so the mix is varied, but keep going until it has enough songs.
    const r = rng(today);
    const queues = shuffled(Object.values(songs.reduce((m, s) => ((m[s.artist] ||= []).push(s), m), {})).map(l => shuffled(l, r)), r);
    const starter = [];
    while (starter.length < 40 && queues.some(q => q.length)) for (const q of queues) if (q.length && starter.length < 40) starter.push(q.shift());
    mix('starter', 'Start here', u.favLanguages.length ? `A bit of everything in ${u.favLanguages.join(', ')}` : 'A bit of everything in your library', starter);
    return mixes;
  }
  if (history.length < 20 && (u.favArtists.length || u.favGenres.length)) {
    const r = rng(today * 17);
    mix('picks', 'Your Picks', 'Built from the artists and genres you chose',
      shuffled(songs.filter(s => s.artists.some(a => u.favArtists.includes(a)) || u.favGenres.includes(s.genre)).sort((a, b) => score(b) - score(a)).slice(0, 60), r).slice(0, 40));
  }
  const recentCounts = {}; history.filter(e => now - e.at < 30 * DAY).forEach(e => (recentCounts[e.id] = (recentCounts[e.id] || 0) + 1));
  mix('on_repeat', 'On Repeat', "Songs you can't stop playing",
    Object.entries(recentCounts).filter(([, c]) => c >= 2).sort((a, b) => b[1] - a[1]).slice(0, 30).map(([id]) => S.byId.get(id)));
  const useGenres = Object.keys(genreAff).length >= 2;
  const seeds = Object.entries(useGenres ? genreAff : artistAff).sort((a, b) => b[1] - a[1]).slice(0, 4).map(([k]) => k);
  let n = 0;
  for (const seed of seeds) {
    if (n >= 3) break;
    const pool = songs.filter(s => useGenres ? s.genre === seed : byArtist(s, seed));
    if (pool.length < 5) continue;
    const r = rng(today * 31 + hash(seed));
    const fam = shuffled(pool.filter(s => played.has(s.id) || likedSet.has(s.id)).sort((a, b) => score(b) - score(a)).slice(0, 25), r);
    const fresh = shuffled(pool.filter(s => !played.has(s.id) && !likedSet.has(s.id)).sort((a, b) => score(b) - score(a)).slice(0, 25), r);
    const out = []; while (fam.length || fresh.length) { const q = (out.length % 2 === 0 && fam.length) || !fresh.length ? fam : fresh; out.push(q.shift()); }
    n++;
    mix('daily' + n, 'Daily Mix ' + n, [...new Set(out.map(s => s.artist))].slice(0, 3).join(', ') || seed, out.slice(0, 40));
  }
  const week = Math.floor(today / 7);
  mix('discover', 'Discover', 'New to you, picked from what you like',
    songs.filter(s => !played.has(s.id) && !likedSet.has(s.id)).map(s => [s, score(s) + rng(week * 7919 + hash(s.id))() * 0.5])
      .filter(([, v]) => v > 0.2).sort((a, b) => b[1] - a[1]).slice(0, 30).map(([s]) => s));
  const dated = songs.filter(s => s.addedAt > 1e9); const newest = Math.max(0, ...dated.map(s => s.addedAt));
  mix('fresh', 'Fresh Finds', 'Just added, not played yet',
    dated.filter(s => newest - s.addedAt < 30 * DAY && !played.has(s.id)).sort((a, b) => score(b) - score(a)).slice(0, 30));
  mix('rediscover', 'Rediscover', "Old favourites you haven't played lately",
    songs.filter(s => (likedSet.has(s.id) || (u.plays[s.id] || 0) >= 3) && now - (lastPlayed[s.id] || 0) > 60 * DAY)
      .sort((a, b) => (u.plays[b.id] || 0) - (u.plays[a.id] || 0)).slice(0, 30));
  return mixes;
}

// ---------------------------------------------------------------- player
const audio = $('#audio');
audio.volume = store.get('volume', 0.8);
const current = () => S.byId.get(S.queue[S.order[S.pos]]);
// A seek you make (not one the app makes by itself), so a listening session can share it.
const seekTo = t => { Together.userSeek = Date.now(); audio.currentTime = t; };

function playList(list, start = 0, shuffle = false) {
  if (!list.length) return;
  S.queue = list.map(s => s.id);
  S.shuffle = shuffle;
  const startIdx = shuffle ? Math.floor(Math.random() * list.length) : Math.min(start, list.length - 1);
  buildOrder(startIdx);
  S.pos = 0;
  loadCurrent(true);
}

function buildOrder(first) {
  const rest = S.queue.map((_, i) => i).filter(i => i !== first);
  S.order = [first, ...(S.shuffle ? shuffled(rest) : rest)];
}

function loadCurrent(autoplay, startAt = 0) {
  const s = current();
  if (!s) return;
  if (!Listen.crossing) Listen.stopTail(); // you skipped or picked a song: the old one stops now
  Listen.crossing = false;
  audio.src = fileUrl(s.id);
  const from = startAt || s.lead;
  if (from) audio.addEventListener('loadedmetadata', () => { audio.currentTime = from; }, { once: true });
  if (autoplay) {
    audio.play().catch(() => {});
    recordPlay(s.id);
  }
  updateNowPlaying();
  saveSession();
  if (S.panel === 'lyrics') renderPanel();
}

function recordPlay(id) {
  const u = S.user;
  u.plays[id] = (u.plays[id] || 0) + 1;
  const mine = ((u.playsDev ||= {})[deviceId()] ||= {});
  mine[id] = (mine[id] || 0) + 1;
  u.history.push({ id, at: Math.floor(Date.now() / 1000), d: deviceId() });
  if (u.history.length > 3000) u.history = u.history.slice(-3000);
  u.recent = [id, ...u.recent.filter(r => r !== id)].slice(0, 50);
  saveUser();
}

function next(auto = false) {
  if (!S.queue.length) return;
  if (auto && Listen.sleep.endOfSong) {
    // Sleep timer "end of song": stop here, ready to carry on with the next song later.
    Listen.cancelSleep(); toast('Sleep timer: paused');
    if (S.pos + 1 < S.order.length) { S.pos++; loadCurrent(false); } else { audio.currentTime = 0; }
    updatePlayButton(); return;
  }
  Listen.autoStarted = auto;
  Together.kind = auto ? 'auto' : 'user';
  if (auto && S.repeat === 2) { audio.currentTime = current()?.lead || 0; audio.play(); return; }
  if (S.pos + 1 >= S.order.length) {
    if (S.repeat === 1) S.pos = 0;
    else { audio.pause(); audio.currentTime = 0; updatePlayButton(); return; }
  } else S.pos++;
  loadCurrent(true);
}

function prev() {
  if (audio.currentTime > 3 || S.pos === 0) { seekTo(0); return; }
  S.pos--;
  loadCurrent(true);
}

function togglePlay() {
  if (!current()) { if (S.songs.length) playList(S.songs, 0, true); return; }
  if (audio.paused) audio.play().catch(() => {}); else audio.pause();
}

function playNext(song) {
  if (!S.queue.length) return playList([song]);
  S.queue.push(song.id); S.order.splice(S.pos + 1, 0, S.queue.length - 1); saveSession(); toast('Playing next');
  if (S.panel === 'queue') renderPanel();
}
function addToQueue(song) {
  if (!S.queue.length) return playList([song]);
  S.queue.push(song.id); S.order.push(S.queue.length - 1); saveSession(); toast('Added to queue');
  if (S.panel === 'queue') renderPanel();
}

function toggleShuffle() {
  S.shuffle = !S.shuffle;
  if (S.queue.length) {
    const cur = S.order[S.pos];
    const upcoming = S.order.slice(S.pos + 1);
    S.order = [...S.order.slice(0, S.pos), cur, ...(S.shuffle ? shuffled(upcoming) : upcoming.sort((a, b) => a - b))];
  }
  $('#btn-shuffle').classList.toggle('on', S.shuffle);
  saveSession();
  if (S.panel === 'queue') renderPanel();
}

function cycleRepeat() {
  S.repeat = (S.repeat + 1) % 3;
  const b = $('#btn-repeat');
  b.classList.toggle('on', S.repeat > 0);
  b.innerHTML = S.repeat === 2 ? IC.repeat1(20) : IC.repeat(20);
  b.title = ['Repeat off', 'Repeat all', 'Repeat one'][S.repeat];
  saveSession();
}

function saveSession(quiet = false) {
  if (!quiet) try { Together.changed(); } catch { /* still starting up */ }
  store.set('session', { queue: S.queue, order: S.order, pos: S.pos, shuffle: S.shuffle, repeat: S.repeat, t: audio.currentTime || 0 });
}
function restoreSession() {
  const s = store.get('session', null);
  if (!s || !s.queue?.length) return;
  S.queue = s.queue.filter(id => S.byId.has(id));
  if (S.queue.length !== s.queue.length) return; // library changed; start fresh
  S.order = s.order; S.pos = s.pos; S.shuffle = s.shuffle; S.repeat = s.repeat || 0;
  $('#btn-shuffle').classList.toggle('on', S.shuffle);
  S.repeat = (S.repeat + 2) % 3; cycleRepeat();
  loadCurrent(false, s.t);
}

function updatePlayButton() {
  Mini?.update();
  const b = $('#btn-play'); const playing = !audio.paused;
  b.innerHTML = playing ? IC.pause(26) : IC.play(26); b.title = playing ? 'Pause (Space)' : 'Play (Space)';
  b.setAttribute('aria-label', playing ? 'Pause' : 'Play');
  const m = $('#btn-play-m'); m.innerHTML = playing ? IC.pause(24) : IC.play(24); m.setAttribute('aria-label', playing ? 'Pause' : 'Play');
  if ($('#now .sheet')) renderNowControls();
  if ('mediaSession' in navigator) navigator.mediaSession.playbackState = playing ? 'playing' : 'paused';
}

function updateNowPlaying() {
  const s = current();
  Mini?.update();
  $('#np-title').textContent = s ? s.title : 'Not Playing';
  document.body.classList.toggle('idle', !s);
  $('#np-artist').textContent = s ? s.artist : '';
  $('#np-art').innerHTML = s ? art(s.art, s.album) : '';
  const like = $('#np-like'); like.hidden = !s;
  if (s) { like.innerHTML = liked(s.id) ? IC.heart(20) : IC.heartO(20); like.classList.toggle('on', liked(s.id)); }
  if ($('#now .sheet')) renderNow();
  document.title = s ? `${s.title} · ${s.artist}` : 'Cove';
  $$('.song').forEach(r => r.classList.toggle('current', !!s && r.dataset.id === s.id));
  if ('mediaSession' in navigator && s) {
    navigator.mediaSession.metadata = new MediaMetadata({
      title: s.title, artist: s.artist, album: s.album,
      artwork: s.art ? [{ src: new URL(artUrl(s.art), location.href).href, sizes: '600x600', type: 'image/jpeg' }] : [],
    });
  }
}

audio.addEventListener('play', () => { updatePlayButton(); Together.changed(); });
audio.addEventListener('seeked', () => Together.seeked());
audio.addEventListener('pause', () => { updatePlayButton(); saveSession(); });
audio.addEventListener('ended', () => next(true));
// Paused for real (not just switching songs, which plays again at once): the fading song stops too.
audio.addEventListener('pause', () => setTimeout(() => { if (audio.paused && Listen.tail.on) Listen.stopTail(); }, 0));
audio.addEventListener('error', () => {
  // In a listening session one device's hiccup mustn't skip the song for everyone: it catches up at the next song.
  if (Together.code) { if (current()) toast("Couldn't play this song here"); return; }
  if (current()) toast("Couldn't play this song, skipping"); setTimeout(() => next(true), 800);
});
let lastSave = 0;
audio.addEventListener('timeupdate', () => {
  const d = audio.duration || current()?.duration || 0;
  if (!seeking) { $('#seek').value = d ? Math.round((audio.currentTime / d) * 1000) : 0; fillRange($('#seek')); }
  updateNowTime();
  Mini?.progress();
  $('#t-pos').textContent = fmt(audio.currentTime);
  $('#t-dur').textContent = fmt(d);
  if (S.panel === 'lyrics') highlightLyrics();
  if (Date.now() - lastSave > 5000) { lastSave = Date.now(); saveSession(true); }
});
let seeking = false;
$('#seek').addEventListener('input', () => { seeking = true; const d = audio.duration || 0; $('#t-pos').textContent = fmt(($('#seek').value / 1000) * d); });
$('#seek').addEventListener('change', () => { const d = audio.duration || 0; if (d) seekTo(($('#seek').value / 1000) * d); seeking = false; });
$('#volume').value = Math.round(audio.volume * 100);
$('#volume').addEventListener('input', e => { Listen.base = e.target.value / 100; store.set('volume', Listen.base); fillRange(e.target); });
fillRange($('#volume'));
$('#seek').addEventListener('input', e => fillRange(e.target));
$('#btn-shuffle').innerHTML = IC.shuffle(20); $('#btn-prev').innerHTML = IC.prev(22); $('#btn-next').innerHTML = IC.next(22);
$('#btn-repeat').innerHTML = IC.repeat(20); $('#btn-lyrics').innerHTML = IC.lyrics(20); $('#btn-queue').innerHTML = IC.queue(20); $('#btn-sleep').innerHTML = IC.moon(20); $('#btn-mini').innerHTML = IC.mini(20);
$('#btn-next-m').innerHTML = IC.next(24); $('#btn-play-m').innerHTML = IC.play(24);
updatePlayButton();
$('#btn-play-m').onclick = e => { e.stopPropagation(); togglePlay(); };
$('#btn-next-m').onclick = e => { e.stopPropagation(); next(); };
$('#btn-play').onclick = togglePlay;
$('#btn-next').onclick = () => next();
$('#btn-prev').onclick = prev;
$('#btn-shuffle').onclick = toggleShuffle;
$('#btn-repeat').onclick = cycleRepeat;
$('#btn-queue').onclick = () => togglePanel('queue');
$('#btn-lyrics').onclick = () => togglePanel('lyrics');
$('#btn-sleep').onclick = () => openSleep();
$('#btn-together').innerHTML = IC.together(20);
$('#btn-together').onclick = () => Together.open();
$('#btn-mini').onclick = () => Mini.toggle();
$('#btn-mini').hidden = !('documentPictureInPicture' in window);
$('#np-like').onclick = () => { const s = current(); if (s) toggleLike(s.id); };
$('#np-info').onclick = () => openNow();
$('#np-info').onkeydown = e => { if (e.key === 'Enter') openNow(); };

if ('mediaSession' in navigator) {
  const ms = navigator.mediaSession;
  ms.setActionHandler('play', () => audio.play());
  ms.setActionHandler('pause', () => audio.pause());
  ms.setActionHandler('previoustrack', prev);
  ms.setActionHandler('nexttrack', () => next());
  try { ms.setActionHandler('seekto', d => seekTo(d.seekTime)); } catch { /* older browsers */ }
}

document.addEventListener('keydown', e => {
  if (e.key === 'Enter' && e.target.matches('#req-url, #req-name')) { e.preventDefault(); sendRequest(); return; }
  if (e.target.matches('input, textarea') || e.altKey) return;
  if (e.code === 'Space') { e.preventDefault(); togglePlay(); }
  else if (e.key === 'ArrowRight' && e.ctrlKey) next();
  else if (e.key === 'ArrowLeft' && e.ctrlKey) prev();
  else if (e.key === 'ArrowRight') seekTo(audio.currentTime + 5);
  else if (e.key === 'ArrowLeft') seekTo(Math.max(0, audio.currentTime - 5));
  else if (e.key === '/') { e.preventDefault(); go('search'); }
});

// ---------------------------------------------------------------- listening: radio, sleep timer, fades, equalizer, stats
// Ten bands an octave apart, ±12 dB. Same bands and presets as the Android app.
const EQ_FREQS = [32, 64, 125, 250, 500, 1000, 2000, 4000, 8000, 16000];
const EQ_LABELS = ['32', '64', '125', '250', '500', '1k', '2k', '4k', '8k', '16k'];
const EQ_Q = 1.41; // one octave wide
const EQ_PRESETS = {
  'Flat': [0, 0, 0, 0, 0, 0, 0, 0, 0, 0],
  'Bass Boost': [6, 5, 4, 2, 0, 0, 0, 0, 0, 0],
  'Bass Reducer': [-6, -5, -4, -2, 0, 0, 0, 0, 0, 0],
  'Treble Boost': [0, 0, 0, 0, 0, 0, 1, 3, 5, 6],
  'Treble Reducer': [0, 0, 0, 0, 0, 0, -1, -3, -5, -6],
  'Vocal': [-3, -2, -1, 0, 2, 4, 4, 3, 1, 0],
  'Rock': [5, 4, 3, 1, -1, -1, 1, 3, 4, 5],
  'Pop': [-1, 0, 2, 3, 4, 3, 1, 0, -1, -1],
  'Hip-Hop': [6, 5, 2, 3, -1, -1, 1, 0, 2, 3],
  'Electronic': [5, 4, 1, 0, -2, 1, 0, 2, 4, 5],
  'Bollywood': [3, 3, 1, 0, 1, 2, 3, 2, 2, 1],
  'Acoustic': [3, 3, 2, 1, 1, 1, 2, 3, 2, 1],
  'Classical': [4, 3, 2, 1, -1, -1, 0, 2, 3, 4],
  'Jazz': [3, 2, 1, 2, -1, -1, 0, 1, 2, 3],
  'Loudness': [5, 4, 2, 0, -1, -1, 0, 2, 4, 5],
  'Podcast': [-4, -3, -1, 1, 3, 4, 3, 1, -1, -3],
  'Small Speakers': [5, 5, 4, 2, 0, -1, 0, 1, 2, 2],
  'Late Night': [-5, -4, -2, 0, 1, 2, 1, 0, -2, -3],
};
// Older versions saved five bands (60, 230, 910, 3600, 14000 Hz): spread them over the ten.
function eqUpgrade(g) {
  if (!Array.isArray(g)) return EQ_PRESETS.Flat.slice();
  if (g.length === 10) return g.map(x => +x || 0);
  const old = [60, 230, 910, 3600, 14000].map(Math.log);
  return EQ_FREQS.map(f => {
    const x = Math.log(f), i = old.findLastIndex(o => o <= x);
    if (i < 0) return g[0] || 0;
    if (i >= old.length - 1) return g[old.length - 1] || 0;
    const t = (x - old[i]) / (old[i + 1] - old[i]);
    return Math.round(((g[i] || 0) + ((g[i + 1] || 0) - (g[i] || 0)) * t) * 2) / 2;
  });
}
// Gain in dB of one RBJ biquad at frequency f (what Web Audio and Android both build), for drawing the curve.
function biquadDb(type, f0, gain, f, fs = 48000) {
  const A = 10 ** (gain / 40), w0 = 2 * Math.PI * f0 / fs, cw = Math.cos(w0), sw = Math.sin(w0);
  let b0, b1, b2, a0, a1, a2;
  if (type === 'peaking') {
    const al = sw / (2 * EQ_Q);
    [b0, b1, b2, a0, a1, a2] = [1 + al * A, -2 * cw, 1 - al * A, 1 + al / A, -2 * cw, 1 - al / A];
  } else {
    const al = sw / 2 * Math.SQRT2, sq = 2 * Math.sqrt(A) * al, lo = type === 'lowshelf' ? 1 : -1;
    b0 = A * ((A + 1) - lo * (A - 1) * cw + sq); b1 = lo * 2 * A * ((A - 1) - lo * (A + 1) * cw); b2 = A * ((A + 1) - lo * (A - 1) * cw - sq);
    a0 = (A + 1) + lo * (A - 1) * cw + sq; a1 = -lo * 2 * ((A - 1) + lo * (A + 1) * cw); a2 = (A + 1) + lo * (A - 1) * cw - sq;
  }
  const w = 2 * Math.PI * f / fs, c1 = Math.cos(w), s1 = Math.sin(w), c2 = Math.cos(2 * w), s2 = Math.sin(2 * w);
  const nr = b0 + b1 * c1 + b2 * c2, ni = -(b1 * s1 + b2 * s2), dr = a0 + a1 * c1 + a2 * c2, di = -(a1 * s1 + a2 * s2);
  return 10 * Math.log10((nr * nr + ni * ni) / (dr * dr + di * di));
}
const eqType = i => i === 0 ? 'lowshelf' : i === EQ_FREQS.length - 1 ? 'highshelf' : 'peaking';
function eqResponse(gains, preamp, f) { return preamp + gains.reduce((t, g, i) => t + (g ? biquadDb(eqType(i), EQ_FREQS[i], g, f) : 0), 0); }

const IOS_DEVICE = /iPhone|iPad|iPod/.test(navigator.userAgent) || (navigator.platform === 'MacIntel' && navigator.maxTouchPoints > 1);
// Tell iPhone this is music playback (Safari 17+): keeps playing with the screen locked or the silent switch on.
try { if (navigator.audioSession) navigator.audioSession.type = 'playback'; } catch { /* older Safari */ }
const Listen = {
  prefs: (() => {
    const p = Object.assign({ fade: 0, eqPreset: 'Flat', eqGains: null, eqPreamp: 0, eqLimiter: true, eqOn: null, eqCustom: {}, boost: 0 }, store.get('playback', {}));
    p.eqGains = eqUpgrade(p.eqGains);
    if (p.eqOn === null) p.eqOn = p.eqGains.some(g => g !== 0); // older versions: on whenever a band was moved
    return p;
  })(),
  sleep: { until: 0, endOfSong: false },
  base: store.get('volume', 0.8), // the volume slider; fades multiply on top of it
  autoStarted: false,
  graph: null,
  save() { store.set('playback', this.prefs); },
  eqOn() { return this.prefs.eqOn && (this.prefs.eqGains.some(g => g !== 0) || this.prefs.eqPreamp !== 0); },
  eqName() { return this.eqOn() ? this.prefs.eqPreset : 'Off'; },
  boostOn() { return this.prefs.boost > 0; },
  soundName() { return [this.eqOn() ? this.prefs.eqPreset : '', this.boostOn() ? `Boost +${this.prefs.boost} dB` : ''].filter(Boolean).join(' · ') || 'Off'; },
  // The equalizer runs the song through Web Audio. Built only once someone turns it on, because on iPhone
  // Web Audio can go quiet when the screen locks. Chain: preamp, 10 bands, limiter, fade gain.
  ensureGraph() {
    if (this.graph || !(this.eqOn() || this.boostOn())) return;
    try {
      const ctx = new (window.AudioContext || window.webkitAudioContext)();
      const src = ctx.createMediaElementSource(audio);
      const pre = ctx.createGain();
      const bands = EQ_FREQS.map((f, i) => {
        const b = ctx.createBiquadFilter();
        b.type = eqType(i); b.frequency.value = f; b.Q.value = EQ_Q; return b;
      });
      const lim = ctx.createDynamicsCompressor(); // a fast, hard limiter just under 0 dB: stops boosts from crackling
      lim.threshold.value = -1; lim.knee.value = 0; lim.ratio.value = 20; lim.attack.value = 0.002; lim.release.value = 0.12;
      const boost = ctx.createGain(); // the volume booster, after the equalizer
      const fade = ctx.createGain(); // this song's fade, before the equalizer
      const gain = ctx.createGain(); // sleep-timer fade, for everything
      gain.connect(ctx.destination);
      this.graph = { ctx, src, fade, pre, bands, boost, lim, gain, wired: '' };
      const wake = () => { if (ctx.state !== 'running' && !audio.paused) ctx.resume().catch(() => {}); };
      audio.addEventListener('play', wake);
      ctx.addEventListener('statechange', wake);
      document.addEventListener('visibilitychange', wake);
      if (this.tail.el) this.graphTail();
    } catch { this.graph = null; }
  },
  // The crossfade's second player goes through the same equalizer and booster, with its own fade.
  graphTail() {
    const g = this.graph;
    if (!g || g.tailSrc || !this.tail.el) return;
    try {
      g.tailSrc = g.ctx.createMediaElementSource(this.tail.el);
      g.tailFade = g.ctx.createGain();
      g.tailSrc.connect(g.tailFade);
      g.wired = ''; this.wire();
    } catch { /* plays without the equalizer for those few seconds */ }
  },
  wire() {
    // Boosting always goes through the limiter: it's what keeps a louder song from crackling.
    const g = this.graph, on = this.eqOn(), up = this.boostOn(), lim = up || (on && this.prefs.eqLimiter), key = `${on}${up}${lim}`;
    if (g.wired === key) return;
    [g.src, g.fade, g.tailFade, g.pre, ...g.bands, g.boost, g.lim].forEach(n => { try { n?.disconnect(); } catch {} });
    const chain = [g.src, g.fade, ...(on ? [g.pre, ...g.bands] : []), ...(up ? [g.boost] : []), ...(lim ? [g.lim] : []), g.gain];
    chain.reduce((a, b) => (a.connect(b), b));
    g.tailFade?.connect(chain[2]); // the old song joins right after its own fade
    g.wired = key;
  },
  applyEq() {
    this.ensureGraph();
    const g = this.graph; if (!g) return;
    const on = this.eqOn(), t = g.ctx.currentTime;
    // glide while playing (no clicks); set straight away otherwise
    const set = (param, v) => g.ctx.state === 'running' ? param.setTargetAtTime(v, t, 0.02) : (param.cancelScheduledValues(0), param.value = v);
    g.bands.forEach((b, i) => set(b.gain, on ? this.prefs.eqGains[i] || 0 : 0));
    set(g.pre.gain, on ? 10 ** (this.prefs.eqPreamp / 20) : 1);
    set(g.boost.gain, 10 ** (this.prefs.boost / 20));
    this.wire();
    if (g.ctx.state === 'suspended' && !audio.paused) g.ctx.resume();
  },
  // ---- Crossfade: near the end of a song a second player carries on with it, fading out, while the
  // main player moves to the next song and fades it in, so the two overlap.
  tail: { el: null, on: false, ready: '', end: 0, startedAt: 0 },
  tailEl() {
    if (!this.tail.el) { this.tail.el = new Audio(); this.tail.el.preload = 'auto'; this.graphTail(); }
    return this.tail.el;
  },
  prepTail(id, at) { // load the end of this song a moment early so the overlap starts cleanly
    const el = this.tailEl();
    el.src = audio.currentSrc || audio.src;
    el.addEventListener('loadedmetadata', () => { el.currentTime = at; }, { once: true });
    el.load();
    this.tail.ready = id;
  },
  crossfade() {
    const s = current(); if (!s) return;
    if (this.tail.ready !== s.id) this.prepTail(s.id, audio.currentTime);
    const el = this.tail.el;
    try { el.currentTime = audio.currentTime; } catch {}
    Object.assign(this.tail, { on: true, end: this.endAt(), startedAt: Date.now() });
    el.play().catch(() => this.stopTail());
    this.crossing = true; // tells loadCurrent not to stop the old song
    next(true);
  },
  stopTail() {
    if (this.tail.el && !this.tail.el.paused) this.tail.el.pause();
    Object.assign(this.tail, { on: false, ready: '' });
  },
  // Where the music ends: the file's end, less any silence after it.
  endAt() { const d = audio.duration; return isFinite(d) ? Math.max(1, d - (current()?.trail || 0)) : d; },
  // Songs follow on with no break: the next one's start is fetched early (kept by the songs cache), and the
  // silence at the end of this one is skipped by moving on exactly when the music stops.
  gapless(t, d) {
    const s = current(); if (!s || audio.paused || !isFinite(d)) return;
    const left = (d - t) / (audio.playbackRate || 1);
    const nextId = S.queue[S.order[S.pos + 1]];
    if (S.config.mode === 'web' && nextId && left < 25 && this.prefetched !== nextId) {
      this.prefetched = nextId;
      fetch(fileUrl(nextId), { headers: { range: 'bytes=0-262143' }, credentials: 'same-origin' }).then(r => r.arrayBuffer()).catch(() => {});
    }
    if (s.trail > 0 && left < 0.4 && this.endFor !== s.id) {
      this.endFor = s.id;
      setTimeout(() => {
        if (current() === s && !audio.paused && !this.crossing && this.endAt() - audio.currentTime < 0.12) next(true);
        else this.endFor = '';
      }, Math.max(0, left * 1000 - 20));
    }
  },
  tick() {
    const fade = this.prefs.fade, d = this.endAt(), t = audio.currentTime;
    this.gapless(t, d);
    const hasNext = S.pos + 1 < S.order.length || S.repeat === 1;
    // iPhone plays only one audio player at a time, so it fades out and in instead of overlapping.
    const canCross = fade > 0 && hasNext && S.repeat !== 2 && !this.sleep.endOfSong && !IOS_DEVICE;
    let vMain = 1;
    if (fade > 0 && isFinite(d) && d > fade * 3) {
      const fadeIn = this.autoStarted ? (t - (current()?.lead || 0)) / fade : 1;
      const fadeOut = !canCross && (hasNext || S.repeat === 2) ? (d - t) / fade : 1; // the old way, when songs can't overlap
      vMain = Math.max(0, Math.min(1, fadeIn, fadeOut));
      if (t > fade) this.autoStarted = false;
      if (canCross && !audio.paused && !this.tail.on) {
        const s = current();
        if (d - t <= fade + 2 && s && this.tail.ready !== s.id) this.prepTail(s.id, Math.max(0, d - fade));
        if (d - t <= fade) this.crossfade();
      }
    }
    let vTail = 0;
    if (this.tail.on) {
      const el = this.tail.el;
      vTail = fade > 0 ? Math.max(0, Math.min(1, (this.tail.end - el.currentTime) / fade)) : 0;
      if (el.ended || el.currentTime >= this.tail.end || (el.paused && Date.now() - this.tail.startedAt > 1500)) this.stopTail();
    }
    let sleepV = 1;
    if (this.sleep.until) {
      const left = this.sleep.until - Date.now();
      if (left <= 0) { audio.pause(); this.stopTail(); this.cancelSleep(); toast('Sleep timer: paused'); }
      else if (left < 10000) sleepV = left / 10000;
    }
    const g = this.graph, tailEl = this.tail.el;
    if (g) {
      g.fade.gain.value = vMain; g.gain.gain.value = sleepV;
      if (g.tailFade) g.tailFade.gain.value = vTail;
      if (audio.volume !== this.base) audio.volume = this.base;
      if (tailEl && g.tailSrc && tailEl.volume !== this.base) tailEl.volume = this.base;
      if (tailEl && !g.tailSrc) tailEl.volume = this.base * vTail * sleepV;
    } else {
      const want = this.base * vMain * sleepV; if (Math.abs(audio.volume - want) > 0.001) audio.volume = want;
      if (tailEl) tailEl.volume = Math.max(0, Math.min(1, this.base * vTail * sleepV));
    }
  },
  sleepIn(min) { this.sleep = { until: Date.now() + min * 60000, endOfSong: false }; this.sleepChanged(); toast(`Pausing in ${min} minutes`); },
  sleepEnd() { this.sleep = { until: 0, endOfSong: true }; this.sleepChanged(); toast('Pausing when this song ends'); },
  cancelSleep() { this.sleep = { until: 0, endOfSong: false }; this.sleepChanged(); },
  sleepActive() { return !!(this.sleep.until || this.sleep.endOfSong); },
  sleepChanged() { $('#btn-sleep')?.classList.toggle('on', this.sleepActive()); $('#now-sleep')?.classList.toggle('on', this.sleepActive()); },
};
setInterval(() => Listen.tick(), 150);
Listen.applyEq();

/** Artists you play in the same sitting (within 30 minutes) count as related. */
function relatedArtists() {
  const rel = {}; let session = [], last = 0;
  const close = () => { const a = [...new Set(session)]; for (const x of a) for (const y of a) if (x !== y) ((rel[x] ||= {})[y] = (rel[x][y] || 0) + 1); session = []; };
  for (const e of S.user.history.slice().sort((a, b) => a.at - b.at)) {
    if (e.at - last > 1800) close();
    const s = S.byId.get(e.id); if (s) session.push(...s.artists); last = e.at;
  }
  close(); return rel;
}

/** "Play similar": a station that starts with this song and continues with songs close to it. */
function radio(seed, size = 50) {
  const u = S.user;
  const pool = u.favLanguages.length ? S.songs.filter(s => u.favLanguages.includes(s.lang) || s.lang === seed.lang) : S.songs;
  const allRel = relatedArtists(), rel = Object.assign({}, ...seed.artists.map(a => allRel[a] || {})); const maxRel = Math.max(1, ...Object.values(rel));
  const likedSet = new Set(u.liked);
  const scored = pool.filter(s => s.id !== seed.id).map(s => {
    let v = 0;
    if (s.artists.some(a => seed.artists.includes(a))) v += 3;
    v += 2 * (Math.max(0, ...s.artists.map(a => rel[a] || 0)) / maxRel);
    if (s.genre && s.genre === seed.genre) v += 1.6;
    if (s.lang && s.lang === seed.lang) v += 0.6;
    if (s.year && seed.year && Math.abs(s.year - seed.year) <= 3) v += 0.4;
    if (likedSet.has(s.id)) v += 0.5;
    v += Math.min(u.plays[s.id] || 0, 10) * 0.05;
    return [s, v + Math.random() * 0.9];
  }).filter(([, v]) => v > 0.9).sort((a, b) => b[1] - a[1]).slice(0, size * 2).map(([s]) => s);
  const out = [seed], per = { [seed.artist]: 1 }, rest = scored.slice();
  while (out.length < size && rest.length) {
    const i = rest.findIndex(s => s.artist !== out.at(-1).artist && (per[s.artist] || 0) < 6);
    if (i < 0) break;
    const [s] = rest.splice(i, 1); out.push(s); per[s.artist] = (per[s.artist] || 0) + 1;
  }
  if (out.length < 15) out.push(...scored.filter(s => !out.includes(s)).slice(0, 15 - out.length));
  return out;
}
function playSimilar(s) { playList(radio(s)); toast(`Playing songs like “${s.title}”`); }

function openSleep() {
  const st = Listen.sleep;
  const note = st.endOfSong ? 'Pauses when this song ends' : st.until ? `Pauses in ${fmt((st.until - Date.now()) / 1000)}` : 'Music fades out and pauses';
  modal(`<h3>Sleep Timer</h3><p class="set-note" style="margin:0 0 8px">${note}</p><div class="pick-list">
    ${[15, 30, 45, 60].map(m => `<button data-m="${m}">${m} minutes</button>`).join('')}
    <button data-end>End of this song${st.endOfSong ? ' ✓' : ''}</button>${Listen.sleepActive() ? '<button data-off>Turn off timer</button>' : ''}</div>
    <div class="btns"><button class="btn ghost" data-close>Close</button></div>`, m => {
    $('.pick-list', m).onclick = e => {
      const b = e.target.closest('button'); if (!b) return; m.hidden = true;
      if (b.dataset.m) Listen.sleepIn(+b.dataset.m); else if ('end' in b.dataset) Listen.sleepEnd(); else { Listen.cancelSleep(); toast('Sleep timer off'); }
    };
  });
}

// ---------------------------------------------------------------- songs kept on this device (web app)
// The service worker keeps every song as it streams, up to a limit, dropping the least-played first.
// Replays then come from this device: no trip to the server, and they work offline.
const Offline = {
  available: () => S.config?.mode === 'web' && 'serviceWorker' in navigator && 'caches' in window,
  async ask(msg) {
    const sw = navigator.serviceWorker?.controller || (await navigator.serviceWorker?.ready)?.active;
    if (!sw) return null;
    return new Promise(res => {
      const ch = new MessageChannel();
      ch.port1.onmessage = e => res(e.data);
      sw.postMessage(msg, [ch.port2]);
      setTimeout(() => res(null), 4000);
    });
  },
  mb: b => b >= 1024 ** 3 ? `${(b / 1024 ** 3).toFixed(b >= 10 * 1024 ** 3 ? 0 : 1)} GB` : b && b < 1024 ** 2 ? 'under 1 MB' : `${Math.round(b / 1024 ** 2)} MB`,
  async summary() {
    const el = $('#offline-sum'); if (!el) return;
    const u = await this.ask({ type: 'audio-usage' });
    if (u && $('#offline-sum')) $('#offline-sum').textContent = u.budget ? `${u.songs} · ${this.mb(u.used)}` : 'Off';
  },
};

function openOffline() {
  const limits = [[0, 'Off'], [512 * 1024 ** 2, '500 MB'], [1024 ** 3, '1 GB'], [2 * 1024 ** 3, '2 GB']];
  Offline.ask({ type: 'audio-usage' }).then(u => {
    u = u || { budget: 1024 ** 3, used: 0, songs: 0, full: 0 };
    modal(`<h3>Songs on This Device</h3>
      <p class="set-note" style="margin:6px 0 12px">Songs you play are kept here, so playing them again is instant, works offline and doesn't use the server. When it's full, the songs you play least make room.</p>
      <div class="offline-meter"><i style="width:${u.budget ? Math.min(100, u.used / u.budget * 100) : 0}%"></i></div>
      <p class="set-note" style="margin:8px 0 0">${u.budget ? `${u.songs} song${u.songs === 1 ? '' : 's'} · ${Offline.mb(u.used)} of ${Offline.mb(u.budget)}` : 'Off: every play streams from the server.'}</p>
      <div class="set-label">Space to use</div>
      <div class="chips" id="off-chips">${limits.map(([v, l]) => `<button class="pill${u.budget === v ? ' on' : ''}" data-b="${v}">${l}</button>`).join('')}</div>
      <div class="btns">${u.used ? '<button class="btn ghost danger" id="off-clear">Remove all</button>' : ''}<button class="btn primary" data-close>Done</button></div>`, m => {
      $('#off-chips', m).onclick = async e => {
        const b = e.target.closest('[data-b]'); if (!b) return;
        const budget = +b.dataset.b;
        if (budget) navigator.storage?.persist?.().catch(() => {}); // ask the browser not to clear it when space is low
        await Offline.ask({ type: 'audio-budget', budget });
        toast(budget ? `Keeping up to ${Offline.mb(budget)} of songs` : 'Songs are no longer kept on this device');
        m.hidden = true; openOffline(); Offline.summary();
      };
      $('#off-clear', m)?.addEventListener('click', async () => {
        await Offline.ask({ type: 'audio-clear' }); toast('Removed songs from this device'); m.hidden = true; openOffline(); Offline.summary();
      });
    });
  });
}

function openPlaybackSettings() {
  const p = Listen.prefs;
  const ios = /iPhone|iPad|iPod/.test(navigator.userAgent);
  modal(`<h3>Playback</h3>
    <div class="set-label">Crossfade</div>
    <div class="chips" id="fade-chips">${[[0, 'Off'], [3, '3 s'], [6, '6 s'], [10, '10 s']].map(([v, l]) => `<button class="pill${p.fade === v ? ' on' : ''}" data-fade="${v}">${l}</button>`).join('')}</div>
    <p class="set-note">Songs overlap: the next one fades in while this one fades out.${ios ? ' On iPhone, fades only work while the equalizer is on.' : ''}</p>
    <div class="set-label">Equalizer</div>
    <div class="group"><a href="#" id="open-eq"><span class="gi">${IC.eq(22)}</span><span class="gl">Equalizer &amp; Volume Boost</span><span class="gc">${esc(Listen.soundName())}</span><span class="chev">${IC.chev(14)}</span></a></div>
    <div class="btns"><button class="btn primary" data-close>Done</button></div>`, m => {
    const redraw = () => { m.hidden = true; openPlaybackSettings(); };
    $('#fade-chips', m).onclick = e => { const b = e.target.closest('[data-fade]'); if (!b) return; p.fade = +b.dataset.fade; Listen.save(); redraw(); };
    $('#open-eq', m).onclick = e => { e.preventDefault(); openEqualizer(); };
  });
}

function openEqualizer() {
  const p = Listen.prefs;
  const ios = /iPhone|iPad|iPod/.test(navigator.userAgent);
  const names = [...Object.keys(EQ_PRESETS), ...Object.keys(p.eqCustom)];
  const isMine = n => n in p.eqCustom;
  const db = v => `${v > 0 ? '+' : ''}${v}`;
  modal(`<div class="eqd">
    <h3 style="margin:0">Volume Boost</h3>
    <div class="eq-row boost-row"><span>Boost</span><input type="range" id="eq-boost" min="0" max="12" step="1" value="${p.boost}" aria-label="Volume boost"><b id="eq-boost-v">${p.boost ? `+${p.boost} dB` : 'Off'}</b></div>
    <p class="set-note">Makes quiet songs louder than your device allows, up to about 4×. Peaks are limited so it doesn't crackle; very high boost can flatten the sound. Mind your ears and speakers.</p>
    <div class="eq-head" style="margin-top:18px"><h3>Equalizer</h3><label class="switch"><input type="checkbox" id="eq-on"${p.eqOn ? ' checked' : ''} aria-label="Equalizer on"><i></i></label></div>
    <div class="eq-body${p.eqOn ? '' : ' off'}">
      <div class="eq-presets" id="eq-chips">${[...names, ...(names.includes(p.eqPreset) ? [] : [p.eqPreset])].map(n =>
        `<button class="pill${p.eqPreset === n ? ' on' : ''}${isMine(n) ? ' mine' : ''}" data-eq="${esc(n)}">${esc(n)}</button>`).join('')}</div>
      <div class="eq-graph">
        <svg viewBox="0 0 1000 200" preserveAspectRatio="none" aria-hidden="true">
          <line x1="0" y1="100" x2="1000" y2="100" class="eq-zero"/><path id="eq-fill" class="eq-area"/><path id="eq-curve" class="eq-line"/>
        </svg>
        <div class="eq-bands">${EQ_LABELS.map((l, i) => `<label><b data-v="${i}">${db(p.eqGains[i])}</b>
          <input type="range" min="-12" max="12" step="0.5" value="${p.eqGains[i]}" data-band="${i}" aria-label="${l} Hz">
          <span>${l}</span></label>`).join('')}</div>
      </div>
      <div class="eq-row"><span>Preamp</span><input type="range" id="eq-pre" min="-12" max="12" step="0.5" value="${p.eqPreamp}" aria-label="Preamp"><b id="eq-pre-v">${db(p.eqPreamp)} dB</b></div>
      <label class="eq-row eq-tog"><span><b>Prevent distortion</b><br>Limits peaks so big boosts don't crackle.</span>
        <span class="switch"><input type="checkbox" id="eq-lim"${p.eqLimiter ? ' checked' : ''}><i></i></span></label>
      <p class="set-note">Drag a band up to boost it or down to cut it; double-click to reset it. Boosting a lot? Lower the preamp to keep songs clean.${ios ? ' On iPhone, the equalizer may stop working when the screen locks; turn it off if music goes quiet.' : ''}</p>
    </div>
    <div class="btns">${isMine(p.eqPreset) ? '<button class="btn ghost danger" id="eq-del">Delete</button>' : ''}<button class="btn ghost" id="eq-reset">Reset</button><button class="btn ghost" id="eq-save">Save preset…</button><button class="btn primary" data-close>Done</button></div>
  </div>`, m => {
    const redraw = () => { m.hidden = true; openEqualizer(); };
    const commit = () => { Listen.save(); Listen.applyEq(); };
    const curve = () => {
      const pts = [];
      for (let x = 0; x <= 1000; x += 8) {
        const f = 32 * 2 ** ((x / 1000) * 10 - 0.5); // lines up with the band columns
        const y = 100 - Math.max(-12.5, Math.min(12.5, eqResponse(p.eqGains, 0, f))) * (100 / 12);
        pts.push(`${x},${y.toFixed(1)}`);
      }
      $('#eq-curve', m).setAttribute('d', 'M' + pts.join('L'));
      $('#eq-fill', m).setAttribute('d', 'M0,100L' + pts.join('L') + 'L1000,100Z');
    };
    const changed = () => { // moving anything turns a preset into "Custom" (until it's saved)
      const mine = p.eqCustom[p.eqPreset], base = EQ_PRESETS[p.eqPreset];
      const same = mine ? mine.g.every((g, i) => g === p.eqGains[i]) && (mine.p || 0) === p.eqPreamp
        : base ? base.every((g, i) => g === p.eqGains[i]) && p.eqPreamp === 0 : false;
      if (!same && p.eqPreset !== 'Custom') { p.eqPreset = 'Custom'; $$('#eq-chips .pill', m).forEach(c => c.classList.remove('on')); }
      curve(); commit();
    };
    curve();
    $('#eq-on', m).onchange = e => { p.eqOn = e.target.checked; $('.eq-body', m).classList.toggle('off', !p.eqOn); commit(); };
    $('#eq-lim', m).onchange = e => { p.eqLimiter = e.target.checked; commit(); };
    const boost = $('#eq-boost', m); fillRange(boost);
    boost.oninput = () => { p.boost = +boost.value; fillRange(boost); $('#eq-boost-v', m).textContent = p.boost ? `+${p.boost} dB` : 'Off'; commit(); };
    $('#eq-chips', m).onclick = e => {
      const b = e.target.closest('[data-eq]'); if (!b) return;
      const n = b.dataset.eq, preset = EQ_PRESETS[n] ? { g: EQ_PRESETS[n], p: 0 } : p.eqCustom[n];
      if (!preset) return;
      Object.assign(p, { eqPreset: n, eqGains: preset.g.slice(), eqPreamp: preset.p || 0, eqOn: true }); commit(); redraw();
    };
    $$('[data-band]', m).forEach(r => {
      const i = +r.dataset.band;
      const setTo = v => { p.eqGains[i] = v; r.value = v; $(`[data-v="${i}"]`, m).textContent = db(v); changed(); };
      r.oninput = () => setTo(+r.value);
      r.ondblclick = () => setTo(0);
    });
    const pre = $('#eq-pre', m); fillRange(pre);
    pre.oninput = () => { p.eqPreamp = +pre.value; fillRange(pre); $('#eq-pre-v', m).textContent = `${db(p.eqPreamp)} dB`; changed(); };
    pre.ondblclick = () => { pre.value = 0; pre.oninput(); };
    $('#eq-reset', m).onclick = () => { Object.assign(p, { eqPreset: 'Flat', eqGains: EQ_PRESETS.Flat.slice(), eqPreamp: 0 }); commit(); redraw(); };
    $('#eq-save', m).onclick = () => askName('Save preset', isMine(p.eqPreset) ? p.eqPreset : '', 'Save', name => {
      name = (name || '').trim().slice(0, 30);
      if (!name || EQ_PRESETS[name] || name === 'Custom') { toast(name ? 'Pick a name that isn’t a built-in preset' : 'Give the preset a name'); return openEqualizer(); }
      p.eqCustom[name] = { g: p.eqGains.slice(), p: p.eqPreamp }; p.eqPreset = name; p.eqOn = true; commit(); toast(`Saved “${name}”`); openEqualizer();
    });
    $('#eq-del', m)?.addEventListener('click', () => { delete p.eqCustom[p.eqPreset]; p.eqPreset = 'Custom'; commit(); redraw(); });
  });
}

function statsPage(periodArg = '') {
  const period = ['month', 'year', 'all'].includes(periodArg) ? periodArg : 'month';
  const now = new Date();
  const from = period === 'month' ? new Date(now.getFullYear(), now.getMonth(), 1) : period === 'year' ? new Date(now.getFullYear(), 0, 1) : new Date(0);
  const ev = S.user.history.filter(e => e.at >= from / 1000).map(e => [S.byId.get(e.id), e.at]).filter(([s]) => s);
  const count = f => { const m = new Map(); for (const x of ev) for (const k of [f(x)].flat()) if (k) m.set(k, (m.get(k) || 0) + 1); return [...m].sort((a, b) => b[1] - a[1]); };
  const tabs = `<div class="chips">${[['month', 'This Month'], ['year', 'This Year'], ['all', 'All Time']].map(([k, l]) => `<a class="pill${k === period ? ' on' : ''}" href="#/stats/${k}" style="display:inline-flex;align-items:center">${l}</a>`).join('')}</div>`;
  const head = `<div class="page"><a class="back" href="#/library" data-act="nav-back" data-to="library">${IC.back(20)}Back</a><h1>Listening Stats</h1>${tabs}`;
  if (!ev.length) return head + `<div class="empty" style="padding-left:0">Nothing played ${period === 'all' ? 'yet' : period === 'month' ? 'this month' : 'this year'}. Stats build up as you listen.</div></div>`;
  const songs = count(([s]) => s.id), artists = count(([s]) => s.artists), genres = count(([s]) => s.genre);
  const minutes = Math.round(ev.reduce((t, [s]) => t + (s.duration || 210), 0) / 60);
  const slots = [0, 0, 0, 0];
  ev.forEach(([, at]) => { const h = new Date(at * 1000).getHours(); slots[h >= 5 && h < 12 ? 0 : h >= 12 && h < 17 ? 1 : h >= 17 && h < 22 ? 2 : 3]++; });
  const title = period === 'month' ? now.toLocaleDateString(undefined, { month: 'long', year: 'numeric' }) : period === 'year' ? `Your ${now.getFullYear()} so far` : 'All time';
  const bars = (rows, ranked = true) => { const max = Math.max(1, ...rows.map(r => r[1])); return `<div class="group bars">${rows.map(([l, n], i) =>
    `<div class="bar-row">${ranked ? `<span class="rk">${i + 1}</span>` : ''}<div class="bl"><div>${esc(l)}</div><i><b style="width:${n / max * 100}%"></b></i></div><span class="gc">${n}</span></div>`).join('')}</div>`; };
  const top = songs.slice(0, 10).map(([id]) => S.byId.get(id));
  return head + `<div class="stat-hero" style="${mesh(title)}"><div class="k">${esc(title)}</div><div class="n">${minutes.toLocaleString()}</div><div class="k">minutes listened</div>
    <div class="m">${ev.length} plays · ${songs.length} songs · ${artists.length} artists</div>${artists[0] ? `<div class="ta">Top artist: ${esc(artists[0][0])}</div>` : ''}</div>
    ${section('Top Songs', songRows(top, { numbered: true }))}
    ${section('Top Artists', bars(artists.slice(0, 5)))}
    ${genres.length ? section('Top Genres', bars(genres.slice(0, 5))) : ''}
    ${section('When You Listen', bars([['Morning', slots[0]], ['Afternoon', slots[1]], ['Evening', slots[2]], ['Night', slots[3]]], false))}</div>`;
}

// ---------------------------------------------------------------- song requests
// Listeners paste a Spotify link for music they'd like added; the owner sees them in the desktop app.
function requestCard() {
  const who = Account.user ? `<div class="req-who">Sending as ${esc(Account.user.name || 'you')}</div>`
    : `<input id="req-name" class="req-input" placeholder="Your name" maxlength="60" autocomplete="name" value="${esc(store.get('reqName', ''))}">`;
  return `<div class="req-card"><h2>Didn't find your favorite songs?</h2>
    <p>Share the Spotify link to a song, album or playlist and we'll try to add it.</p>
    <input id="req-url" class="req-input" placeholder="https://open.spotify.com/…" inputmode="url" autocomplete="off">
    ${who}<button class="btn primary" data-act="send-request">Send</button><div class="req-msg" id="req-msg" role="status"></div></div>`;
}

async function sendRequest() {
  const url = $('#req-url')?.value.trim() || '', name = $('#req-name')?.value.trim() || '';
  const msg = $('#req-msg'), btn = $('[data-act="send-request"]');
  const say = (t, bad) => { msg.textContent = t; msg.classList.toggle('bad', !!bad); };
  if (!/^(https?:\/\/)?(open\.spotify\.com|spotify\.link)\//.test(url)) return say('Paste a Spotify link, like https://open.spotify.com/track/…', true);
  if (!Account.user && !name) return say('Add your name so we know who asked.', true);
  if (name) store.set('reqName', name);
  btn.disabled = true; say('Sending…');
  try {
    const headers = { 'content-type': 'application/json', ...(Account.token ? { authorization: `Bearer ${Account.token}` } : {}) };
    const r = await fetch('api/requests', { method: 'POST', headers, body: JSON.stringify({ url: url.startsWith('http') ? url : 'https://' + url, name }) });
    const j = await r.json().catch(() => ({}));
    if (!r.ok) return say(j.error || "Couldn't send that. Try again.", true);
    $('#req-url').value = '';
    say(j.duplicate ? 'Someone already asked for that one. It\'s on the list!' : 'Thanks! Your request was sent.');
  } catch { say("Couldn't reach Cove. Check your connection.", true); }
  finally { btn.disabled = false; }
}

// Owner view (desktop app only).
const ago = ms => { const m = Math.round((Date.now() - ms) / 60000); return m < 60 ? `${Math.max(1, m)} min ago` : m < 1440 ? `${Math.round(m / 60)} h ago` : new Date(ms).toLocaleDateString(); };
function requestsPage() {
  setTimeout(loadRequests);
  setTimeout(loadFetch);
  return `<div class="page"><h1>Requests</h1><p class="set-note" style="margin:6px 0 16px">Spotify links people sent from the web app.</p><div id="fetch-bar"></div><div id="req-list"><div class="empty" style="padding-left:0">Loading…</div></div></div>`;
}
async function loadRequests() {
  const el = $('#req-list'); if (!el) return;
  try {
    const r = await fetch('api/requests');
    const j = await r.json().catch(() => ({}));
    if (r.status === 403) { el.innerHTML = '<div class="empty" style="padding-left:0">This computer doesn\'t have the requests key yet.</div>'; return; }
    if (!r.ok) throw new Error();
    S.requests = j.requests || [];
    renderRequests();
  } catch { el.innerHTML = '<div class="empty" style="padding-left:0">Couldn\'t load requests. Check your connection.</div>'; }
}
/** Sidebar count of requests not yet added (desktop app). */
async function requestBadge() {
  try { const r = await fetch('api/requests'); if (r.ok) { S.requests = (await r.json()).requests || []; renderRequests(); } } catch { /* offline */ }
}
function renderRequests() {
  const list = S.requests || [];
  const open = list.filter(x => !x.done).length;
  $$('[data-nav="requests"] .badge').forEach(b => { b.textContent = open || ''; b.hidden = !open; });
  renderFetchBar();
  const el = $('#req-list'); if (!el) return;
  if (!list.length) { el.innerHTML = '<div class="empty" style="padding-left:0">No requests yet.</div>'; return; }
  const kind = k => ({ track: 'Song', album: 'Album', playlist: 'Playlist', artist: 'Artist' }[k] || 'Link');
  el.innerHTML = `<div class="req-list">${list.map(x => `<div class="req${x.done ? ' done' : ''}" data-id="${esc(x.id)}">
    <div class="thumb">${x.thumb ? `<img alt="" src="${esc(x.thumb)}" referrerpolicy="no-referrer">` : IC.note(20)}</div>
    <div class="tx"><a href="${esc(x.url)}" target="_blank" rel="noopener noreferrer">${esc(x.title || x.url)}</a>
      <div>${kind(x.kind)} · from <b>${esc(x.name)}</b>${x.signedIn ? ' (signed in)' : ''} · ${esc(ago(x.at))}</div></div>
    ${fetchCell(x)}<button class="pill" data-req="done">${x.done ? 'Undo' : 'Mark added'}</button><button class="icon" data-req="rm" title="Remove" aria-label="Remove">✕</button></div>`).join('')}</div>`;
  el.onclick = async e => {
    const b = e.target.closest('[data-req]'); if (!b) return;
    const id = b.closest('.req').dataset.id, x = S.requests.find(r => r.id === id);
    if (b.dataset.req === 'fetch') return startFetch({ items: [{ id, url: x.url, title: x.title }] });
    if (b.dataset.req === 'stop') return startFetch({ cancel: id });
    const r = b.dataset.req === 'rm'
      ? await fetch('api/requests?id=' + encodeURIComponent(id), { method: 'DELETE' })
      : await fetch('api/requests', { method: 'PATCH', headers: { 'content-type': 'application/json' }, body: JSON.stringify({ id, done: !x.done }) });
    const j = await r.json().catch(() => ({}));
    if (r.ok) { S.requests = j.requests || []; renderRequests(); } else toast("Couldn't update that request");
  };
}


// Request -> Sunnify download -> genre, lyrics, covers -> upload (desktop app; the work happens in the app itself).
function fetchCell(x) {
  const f = S.fetch?.items?.find(i => i.id === x.id);
  if (f && !['done', 'error'].includes(f.status)) {
    const line = { queued: 'Waiting…', downloading: `Downloading… ${f.found || ''}`, details: `Adding covers & lyrics ${f.enriched}/${f.total}`, uploading: 'Uploading…', waiting: f.error || 'Paused' }[f.status];
    return `<span class="fetch-st busy"><i class="spin"></i>${esc(line)}</span>${f.status === 'uploading' ? '' : '<button class="pill" data-req="stop">Stop</button>'}`;
  }
  if (f?.status === 'error') return `<span class="fetch-st bad" title="${esc(f.error)}">${esc(f.error)}</span>${x.done ? '' : '<button class="pill" data-req="fetch">Retry</button>'}`;
  if (f?.status === 'done') return `<span class="fetch-st ok">${f.added ? `Added ${f.added} song${f.added > 1 ? 's' : ''}` : 'Nothing new'}${f.already ? ` · ${f.already} already in library` : ''}${f.missing ? ` · ${f.missing} not found` : ''}</span>`;
  if (x.done) return x.added != null ? `<span class="fetch-st ok">Added ${x.added}</span>` : '';
  if (x.kind === 'artist' || !S.fetch?.available) return '';
  return '<button class="pill fetch-go" data-req="fetch">Download &amp; add</button>';
}
async function loadFetch() {
  try { S.fetch = await (await fetch('api/fetch')).json(); } catch { S.fetch = null; }
  renderFetchBar(); renderRequests(); watchFetch();
}
function renderFetchBar() {
  const el = $('#fetch-bar'); if (!el) return;
  const f = S.fetch;
  if (!f) { el.innerHTML = ''; return; }
  if (!f.available) { el.innerHTML = '<div class="fetch-bar"><span class="set-note" style="margin:0">Install Sunnify (Sunnify-Windows-CLI.exe in Downloads) to download requests automatically.</span></div>'; return; }
  const pending = (S.requests || []).filter(x => !x.done && x.kind !== 'artist').length;
  el.innerHTML = `<div class="fetch-bar">
    <label class="fetch-auto"><input type="checkbox" id="fetch-auto"${f.auto ? ' checked' : ''}><span><b>Add new requests automatically</b><br>Checks every 10 minutes while this app is open. Downloads, adds covers, genres and lyrics, then uploads.</span></label>
    <button class="btn primary" id="fetch-all"${pending ? '' : ' disabled'}>Add all pending${pending ? ` (${pending})` : ''}</button></div>`;
  $('#fetch-auto').onchange = e => startFetch({ auto: e.target.checked }, true);
  $('#fetch-all').onclick = () => startFetch({ pending: true });
}
async function startFetch(body, quiet) {
  try {
    const r = await fetch('api/fetch', { method: 'POST', headers: { 'content-type': 'application/json' }, body: JSON.stringify(body) });
    const j = await r.json().catch(() => ({}));
    if (!r.ok) return toast(j.error || 'Couldn\'t start that.');
    S.fetch = j;
    if (body.cancel) toast('Stopped. What it downloaded was deleted.');
    else if (!quiet) toast(j.queued ? `Getting ${j.queued} request${j.queued > 1 ? 's' : ''}…` : 'Nothing new to get.');
    else toast(j.auto ? 'New requests will be added automatically' : 'Automatic adding is off');
    renderFetchBar(); renderRequests(); watchFetch();
  } catch { toast('Couldn\'t start that.'); }
}
function watchFetch() {
  clearTimeout(watchFetch.t);
  const active = () => S.fetch?.items?.some(i => !['done', 'error'].includes(i.status));
  if (!active()) return;
  watchFetch.t = setTimeout(async () => {
    const before = active();
    try { S.fetch = await (await fetch('api/fetch')).json(); } catch { /* keep polling */ }
    if (before && !active()) { loadRequests(); loadLibrary().then(() => { renderSidebar(); }).catch(() => {}); }
    renderRequests(); renderFetchBar();
    watchFetch();
  }, 1500);
}

// ---------------------------------------------------------------- People & Stats (owner, desktop app only)
function peoplePage() {
  setTimeout(loadPeople);
  return `<div class="page"><h1>People &amp; Stats</h1><p class="set-note" style="margin:6px 0 16px">Everyone who signed in with Google. People who listen without signing in aren't tracked.</p><div id="people"><div class="empty" style="padding-left:0">Loading…</div></div></div>`;
}
async function loadPeople() {
  const el = $('#people'); if (!el) return;
  try {
    const r = await fetch('api/admin');
    if (r.status === 403) { el.innerHTML = '<div class="empty" style="padding-left:0">This computer doesn\'t have the owner key.</div>'; return; }
    if (!r.ok) throw new Error();
    renderPeople(el, await r.json());
  } catch { el.innerHTML = '<div class="empty" style="padding-left:0">Couldn\'t load stats. Check your connection.</div>'; }
}
function renderPeople(el, d) {
  const t = d.totals || {};
  const since = ms => !ms ? '—' : ago(ms);
  const tile = (n, l) => `<div class="tile"><b>${Number(n || 0).toLocaleString()}</b><span>${l}</span></div>`;
  // Plays per day, last 30 days (everyone).
  const days = [...Array(30)].map((_, i) => { const dt = new Date(Date.now() - (29 - i) * 86400000).toISOString().slice(0, 10); return [dt, (d.daily || {})[dt] || 0]; });
  const max = Math.max(1, ...days.map(x => x[1]));
  const chart = `<div class="spark" role="img" aria-label="Plays per day, last 30 days">${days.map(([dt, n]) =>
    `<i style="height:${Math.max(3, n / max * 100)}%" title="${dt}: ${n} plays"></i>`).join('')}</div><div class="spark-x"><span>30 days ago</span><span>Today</span></div>`;
  // Most played across everyone, named from this computer's own library.
  const top = Object.entries(d.songPlays || {}).sort((a, b) => b[1] - a[1]).map(([id, n]) => [S.byId.get(id), n]).filter(([s]) => s).slice(0, 10);
  const artists = {}; Object.entries(d.songPlays || {}).forEach(([id, n]) => { const s = S.byId.get(id); if (s) s.artists.forEach(a => { artists[a] = (artists[a] || 0) + n; }); });
  const topArtists = Object.entries(artists).sort((a, b) => b[1] - a[1]).slice(0, 5);
  const rows = (d.users || []).map((u, i) => {
    const fav = {}; (u.recent || []).forEach(([id]) => { const s = S.byId.get(id); if (s) s.artists.forEach(a => { fav[a] = (fav[a] || 0) + 1; }); });
    const favArtist = Object.entries(fav).sort((a, b) => b[1] - a[1])[0]?.[0];
    const last = (u.recent || []).slice().sort((a, b) => b[1] - a[1])[0]; const lastSong = last && S.byId.get(last[0]);
    const active = Date.now() - u.lastActive < 7 * 86400000;
    return `<details class="person"><summary>
      <span class="av" style="${u.picture ? '' : mesh(u.name)}">${u.picture ? `<img alt="" src="${esc(u.picture)}" referrerpolicy="no-referrer">` : esc((u.name || '?')[0].toUpperCase())}</span>
      <span class="pn"><b>${esc(u.name)}</b><span>${esc(u.email)}</span></span>
      <span class="pl"><span class="dot${active ? ' on' : ''}"></span>${esc(since(u.lastActive))}</span>
      <span class="pc">${Number(u.plays || 0).toLocaleString()} plays</span></summary>
      <div class="pd"><div>Joined <b>${u.joined ? new Date(u.joined).toLocaleDateString() : '—'}</b></div><div>This week <b>${u.playsThisWeek || 0} plays</b></div>
        <div>Liked <b>${u.liked || 0}</b></div><div>Playlists <b>${u.playlists || 0}</b></div>
        ${favArtist ? `<div>Listens to most <b>${esc(favArtist)}</b></div>` : ''}${lastSong ? `<div>Last played <b>${esc(lastSong.title)} · ${esc(lastSong.artist)}</b></div>` : ''}</div></details>`;
  }).join('');
  const bars = rows2 => { const m = Math.max(1, ...rows2.map(r => r[1])); return `<div class="group bars">${rows2.map(([l, n], i) =>
    `<div class="bar-row"><span class="rk">${i + 1}</span><div class="bl"><div>${esc(l)}</div><i><b style="width:${n / m * 100}%"></b></i></div><span class="gc">${n}</span></div>`).join('')}</div>`; };
  const anon = (d.anonymous || []).map(a => `<div class="person"><summary style="cursor:default">
      <span class="av anon">${IC.person(20)}</span>
      <span class="pn"><b>${esc(a.platform || 'Unknown device')}</b><span>${esc([a.city, a.country].filter(Boolean).join(', ') || 'Location unknown')} · ${esc(a.app || '')}</span></span>
      <span class="pl">${esc(since(a.last))}</span>
      <span class="pc">${a.visits || 1} visit${(a.visits || 1) > 1 ? 's' : ''}</span>
      <button class="icon" data-anon="${esc(a.device)}" title="Remove from list" aria-label="Remove from list">✕</button></summary></div>`).join('');
  el.innerHTML = `<div class="tiles">${tile(t.users, 'people signed in')}${tile(t.notSignedIn, 'not signed in')}${tile(t.active7, 'active this week')}${tile(t.plays, 'total plays')}</div>
    ${section('Plays per day', chart)}
    ${section('People', rows ? `<div class="people">${rows}</div>` : '<div class="empty" style="padding-left:0">Nobody has signed in yet.</div>')}
    ${section('Not signed in', anon ? `<div class="people">${anon}</div><p class="set-note" style="margin-top:8px">Devices that opened Cove but haven't signed in. They can't play anything until they do.</p>`
      : '<div class="empty" style="padding-left:0">Nobody is waiting at the sign-in screen.</div>')}
    ${top.length ? section('Most played by everyone', bars(top.map(([s, n]) => [`${s.title} · ${s.artist}`, n]))) : ''}
    ${topArtists.length ? section('Top artists for everyone', bars(topArtists)) : ''}
    <div class="footnote" style="padding-left:0"><a href="#" data-act="reload-people">Refresh</a></div>`;
  el.onclick = async e => {
    const b = e.target.closest('[data-anon]'); if (!b) return;
    const r = await fetch('api/admin?anon=' + encodeURIComponent(b.dataset.anon), { method: 'DELETE' }).catch(() => null);
    if (r?.ok) b.closest('.person').remove(); else toast("Couldn't remove that");
  };
}

// ---------------------------------------------------------------- mini player (desktop Chrome / Edge)
// A small always-on-top window with the cover and controls (Document Picture-in-Picture).
var Mini = { // var: the player code above calls Mini?.update() before this line runs
  win: null,
  supported: () => 'documentPictureInPicture' in window,
  async toggle() {
    if (this.win) { this.win.close(); return; }
    try {
      const w = await documentPictureInPicture.requestWindow({ width: 340, height: 132 });
      this.win = w;
      const st = w.document.createElement('style');
      st.textContent = `*{box-sizing:border-box;margin:0}body{font:14px Inter,system-ui,sans-serif;background:#1c1c1e;color:#fff;display:flex;gap:12px;align-items:center;padding:12px;height:100vh;overflow:hidden;user-select:none}
        .art{width:96px;height:96px;border-radius:10px;flex:none;position:relative;overflow:hidden;background:#333}.art img{position:absolute;inset:0;width:100%;height:100%;object-fit:cover}
        .r{flex:1;min-width:0;display:flex;flex-direction:column;gap:6px}.t{font-weight:600;font-size:15px;white-space:nowrap;overflow:hidden;text-overflow:ellipsis}.a{color:rgba(235,235,245,.62);white-space:nowrap;overflow:hidden;text-overflow:ellipsis}
        .b{display:flex;gap:6px;align-items:center;margin-top:4px}button{background:none;border:0;color:#fff;width:38px;height:38px;border-radius:50%;display:grid;place-items:center;cursor:pointer}button:hover{background:rgba(255,255,255,.12)}
        .bar{height:3px;border-radius:2px;background:rgba(255,255,255,.2);overflow:hidden}.bar i{display:block;height:100%;background:#1ed45e;width:0}`;
      w.document.head.append(st);
      w.document.title = 'Cove';
      w.document.body.innerHTML = `<div class="art" id="m-art"></div><div class="r"><div class="t" id="m-t"></div><div class="a" id="m-a"></div><div class="bar"><i id="m-bar"></i></div>
        <div class="b"><button id="m-prev" aria-label="Previous">${IC.prev(20)}</button><button id="m-play" aria-label="Play"></button><button id="m-next" aria-label="Next">${IC.next(20)}</button></div></div>`;
      const $m = s => w.document.querySelector(s);
      $m('#m-prev').onclick = prev; $m('#m-next').onclick = () => next(); $m('#m-play').onclick = togglePlay;
      w.addEventListener('keydown', e => { if (e.code === 'Space') { e.preventDefault(); togglePlay(); } });
      w.addEventListener('pagehide', () => { this.win = null; $('#btn-mini')?.classList.remove('on'); });
      $('#btn-mini')?.classList.add('on');
      this.update();
    } catch { toast("Couldn't open the mini player"); }
  },
  update() {
    const w = this.win; if (!w) return;
    const s = current(), $m = q => w.document.querySelector(q);
    $m('#m-t').textContent = s ? s.title : 'Not Playing';
    $m('#m-a').textContent = s ? s.artist : '';
    $m('#m-art').setAttribute('style', s ? mesh(s.album) : '');
    $m('#m-art').innerHTML = s?.art ? `<img alt="" src="${new URL(artUrl(s.art), location.href).href}">` : '';
    $m('#m-play').innerHTML = audio.paused ? IC.play(24) : IC.pause(24);
    $m('#m-play').setAttribute('aria-label', audio.paused ? 'Play' : 'Pause');
  },
  progress() {
    const b = this.win?.document.querySelector('#m-bar'); if (!b) return;
    const d = audio.duration || 0; b.style.width = d ? `${audio.currentTime / d * 100}%` : '0';
  },
};

// ---------------------------------------------------------------- likes & playlists
function toggleLike(id) {
  const u = S.user;
  const was = liked(id);
  u.liked = was ? u.liked.filter(x => x !== id) : [id, ...u.liked];
  (u.likeTs ||= {})[id] = was ? -Date.now() : Date.now();
  saveUser(); updateNowPlaying(); S.mixes = recommend();
  if (location.hash.startsWith('#/liked')) render();
  $$(`.song[data-id="${CSS.escape(id)}"] .heart`).forEach(h => (h.hidden = !liked(id)));
}
function createPlaylist(name, ids = []) {
  const p = { id: 'p' + Date.now().toString(36) + Math.random().toString(36).slice(2, 6), name: name.trim() || 'My playlist', songIds: [...new Set(ids)], createdAt: Date.now(), updatedAt: Date.now() };
  S.user.playlists.push(p); saveUser(); renderSidebar(); return p;
}
function addToPlaylist(pid, id) {
  const p = S.user.playlists.find(x => x.id === pid); if (!p) return;
  if (!p.songIds.includes(id)) { p.songIds.push(id); p.updatedAt = Date.now(); }
  saveUser(); toast('Added to ' + p.name);
}

// ---------------------------------------------------------------- song lists, menus, dialogs
function songRows(list, { numbered = false, playlistId = null } = {}) {
  const key = 'l' + Math.random().toString(36).slice(2, 9);
  S.lists.set(key, list);
  if (S.lists.size > 40) S.lists.delete(S.lists.keys().next().value);
  const cur = current()?.id;
  return `<div class="songs" data-list="${key}" ${playlistId ? `data-playlist="${esc(playlistId)}"` : ''}>` + list.map((s, i) => `
    <div class="song${s.id === cur ? ' current' : ''}" data-id="${esc(s.id)}" data-i="${i}" ${playlistId ? 'draggable="true"' : ''}>
      <div class="n">${playlistId ? '<span class="handle" title="Drag to reorder">≡</span>' : numbered ? (s.track || i + 1) : i + 1}</div>
      <div class="main-col">${numbered ? '' : `<div class="thumb">${art(s.art, s.album)}</div>`}
        <div style="min-width:0"><div class="st">${esc(s.title)}<span class="heart" ${liked(s.id) ? '' : 'hidden'}>♥</span></div><div class="sa">${esc(s.artist)}</div></div></div>
      <div class="al">${esc(s.album)}</div>
      <div class="d">${s.duration ? fmt(s.duration) : ''}</div>
      <button class="icon more" title="More" aria-label="More options">⋯</button>
    </div>`).join('') + '</div>';
}

$('#main').addEventListener('click', e => {
  const row = e.target.closest('.song');
  if (row) {
    const list = S.lists.get(row.closest('.songs').dataset.list) || [];
    const song = list[+row.dataset.i];
    if (e.target.closest('.more')) return openSongMenu(song, e, row.closest('.songs').dataset.playlist);
    if (e.target.closest('.handle')) return;
    return playList(list, +row.dataset.i);
  }
  const act = e.target.closest('[data-act]');
  if (act) actions[act.dataset.act]?.(act, e);
});
$('#main').addEventListener('contextmenu', e => {
  const row = e.target.closest('.song'); if (!row) return;
  e.preventDefault();
  const list = S.lists.get(row.closest('.songs').dataset.list) || [];
  openSongMenu(list[+row.dataset.i], e, row.closest('.songs').dataset.playlist);
});

// Drag-to-reorder inside playlists
let dragFrom = null;
$('#main').addEventListener('dragstart', e => {
  const row = e.target.closest('.song[draggable]'); if (!row) return;
  dragFrom = +row.dataset.i; row.classList.add('dragging'); e.dataTransfer.effectAllowed = 'move';
  e.dataTransfer.setData('text/x-tunevault', 'song');
});
$('#main').addEventListener('dragover', e => {
  const row = e.target.closest('.song[draggable]'); if (dragFrom == null || !row) return;
  e.preventDefault();
  $$('.drop-before').forEach(r => r.classList.remove('drop-before')); row.classList.add('drop-before');
});
$('#main').addEventListener('drop', e => {
  const row = e.target.closest('.song[draggable]'); if (dragFrom == null || !row) return;
  e.preventDefault();
  const p = S.user.playlists.find(x => x.id === row.closest('.songs').dataset.playlist);
  if (p) { const [m] = p.songIds.splice(dragFrom, 1); p.songIds.splice(+row.dataset.i, 0, m); p.updatedAt = Date.now(); saveUser(); render(); }
  dragFrom = null;
});
$('#main').addEventListener('dragend', () => { dragFrom = null; $$('.dragging,.drop-before').forEach(r => r.classList.remove('dragging', 'drop-before')); });

function openMenu(items, e) {
  const m = $('#menu');
  m.innerHTML = items.map((it, i) => it === '-' ? '<hr>' : `<button data-i="${i}">${esc(it[0])}</button>`).join('');
  m.hidden = false;
  const x = Math.min(e.clientX, innerWidth - m.offsetWidth - 8), y = Math.min(e.clientY, innerHeight - m.offsetHeight - 8);
  m.style.left = x + 'px'; m.style.top = y + 'px';
  m.onclick = ev => { const b = ev.target.closest('button'); if (!b) return; m.hidden = true; items[+b.dataset.i][1](); };
  setTimeout(() => document.addEventListener('click', () => (m.hidden = true), { once: true }), 0);
}

function openSongMenu(s, e, playlistId) {
  e.stopPropagation();
  const items = [
    ['Play next', () => playNext(s)],
    ['Add to queue', () => addToQueue(s)],
    ['Play similar', () => playSimilar(s)],
    ['Add to playlist…', () => pickPlaylist(s)],
    ['Share…', () => shareSong(s, current() === s ? audio.currentTime : 0)],
    [liked(s.id) ? 'Remove from Liked songs' : 'Add to Liked songs', () => toggleLike(s.id)],
  ];
  if (playlistId) items.push(['Remove from this playlist', () => {
    const p = S.user.playlists.find(x => x.id === playlistId);
    if (p) { p.songIds = p.songIds.filter(x => x !== s.id); p.updatedAt = Date.now(); saveUser(); render(); }
  }]);
  items.push('-', ['Go to album', () => go('album/' + encodeURIComponent(s.albumKey))], ...s.artists.map(a => [s.artists.length > 1 ? `Go to ${a}` : 'Go to artist', () => go('artist/' + encodeURIComponent(a))]));
  openMenu(items, e);
}

function modal(html, onReady) {
  const m = $('#modal'); m.innerHTML = `<div class="dialog">${html}</div>`; m.hidden = false;
  m.onclick = e => { if (e.target === m || e.target.closest('[data-close]')) m.hidden = true; };
  onReady?.(m);
  $('input', m)?.focus();
}
function askName(title, initial, confirm, onOk) {
  modal(`<h3>${esc(title)}</h3><input type="text" id="nm" value="${esc(initial)}" maxlength="80">
    <div class="btns"><button class="btn ghost" data-close>Cancel</button><button class="btn primary" id="ok">${esc(confirm)}</button></div>`, m => {
    const ok = () => { m.hidden = true; onOk($('#nm', m).value); };
    $('#ok', m).onclick = ok; $('#nm', m).onkeydown = e => e.key === 'Enter' && ok();
  });
}
function pickPlaylist(s) {
  modal(`<h3>Add to playlist</h3><div class="pick-list"><button data-new>+ New playlist</button>${S.user.playlists.map(p =>
    `<button data-id="${esc(p.id)}">${esc(p.name)} <span style="color:var(--muted)">· ${p.songIds.length}</span></button>`).join('')}</div>
    <div class="btns"><button class="btn ghost" data-close>Cancel</button></div>`, m => {
    $('.pick-list', m).onclick = e => {
      const b = e.target.closest('button'); if (!b) return; m.hidden = true;
      if ('new' in b.dataset) askName('New playlist', '', 'Create', n => { createPlaylist(n, [s.id]); toast('Added to ' + (n || 'My playlist')); });
      else addToPlaylist(b.dataset.id, s.id);
    };
  });
}
$('#new-playlist').onclick = () => askName('New playlist', '', 'Create', n => go('playlist/' + createPlaylist(n).id));

// ---------------------------------------------------------------- side panel: queue & lyrics
function togglePanel(kind) {
  S.panel = S.panel === kind ? null : kind;
  $('#panel').hidden = !S.panel;
  $('#btn-queue').classList.toggle('on', S.panel === 'queue');
  $('#btn-lyrics').classList.toggle('on', S.panel === 'lyrics');
  renderPanel();
}

async function renderPanel() {
  const p = $('#panel');
  if (!S.panel) return;
  const s = current();
  if (S.panel === 'queue') {
    const item = (id, k, now) => { const x = S.byId.get(id); return x ? `<div class="qitem${now ? ' now' : ''}" data-k="${k}" ${now ? '' : 'draggable="true"'}>
      <div class="thumb">${art(x.art, x.album)}</div><div class="tx"><div>${esc(x.title)}</div><div>${esc(x.artist)}</div></div>
      ${now ? '' : '<button class="icon" data-rm title="Remove">✕</button>'}</div>` : ''; };
    const up = S.order.slice(S.pos + 1, S.pos + 101);
    p.innerHTML = `<h3>Queue</h3><div class="side-section" style="margin-left:6px">Now playing</div>${s ? item(s.id, S.pos, true) : '<div class="empty">Nothing playing</div>'}
      <div class="side-section" style="margin-left:6px">Next up${up.length > 1 ? ' · drag to reorder' : ''}</div>${up.map((qi, j) => item(S.queue[qi], S.pos + 1 + j)).join('') || '<div class="empty" style="padding:8px">Nothing queued</div>'}`;
    p.onclick = e => {
      const it = e.target.closest('.qitem'); if (!it || it.classList.contains('now')) return;
      const k = +it.dataset.k;
      if (e.target.closest('[data-rm]')) { S.order.splice(k, 1); saveSession(); return renderPanel(); }
      S.pos = k; loadCurrent(true); renderPanel();
    };
    let from = null;
    p.ondragstart = e => { const it = e.target.closest('.qitem'); from = it ? +it.dataset.k : null; };
    p.ondragover = e => { if (from != null && e.target.closest('.qitem:not(.now)')) e.preventDefault(); };
    p.ondrop = e => {
      const it = e.target.closest('.qitem:not(.now)'); if (from == null || !it) return;
      e.preventDefault(); const [m] = S.order.splice(from, 1); S.order.splice(+it.dataset.k, 0, m); from = null; saveSession(); renderPanel();
    };
    return;
  }
  // lyrics
  p.onclick = e => { const l = e.target.closest('[data-t]'); if (l) seekTo(+l.dataset.t); };
  if (!s) { p.innerHTML = '<h3>Lyrics</h3><div class="empty">Nothing playing</div>'; return; }
  if (!s.lyrics) { p.innerHTML = `<h3>Lyrics</h3><div class="empty">No lyrics for this song.</div>`; S.lyrics = null; return; }
  p.innerHTML = '<h3>Lyrics</h3><div class="empty">Loading…</div>';
  try {
    const text = await (await api(fileUrl(s.lyrics))).text();
    if (current()?.id !== s.id) return;
    S.lyrics = parseLrc(text);
    p.innerHTML = `<h3>Lyrics</h3><div class="lyrics${S.lyrics.synced ? '' : ' plain'}">${S.lyrics.lines.map(l =>
      `<p ${S.lyrics.synced ? `data-t="${l.t}"` : ''}>${esc(l.text) || '♪'}</p>`).join('')}</div>`;
    highlightLyrics();
  } catch { p.innerHTML = '<h3>Lyrics</h3><div class="empty">Couldn\'t load the lyrics.</div>'; }
}

function parseLrc(text) {
  const lines = [];
  for (const raw of text.split(/\r?\n/)) {
    const stamps = [...raw.matchAll(/\[(\d{1,3}):(\d{2})(?:[.:](\d{1,3}))?\]/g)];
    if (!stamps.length) continue;
    const words = raw.slice(stamps.at(-1).index + stamps.at(-1)[0].length).trim();
    for (const m of stamps) lines.push({ t: +m[1] * 60 + +m[2] + (m[3] ? +('0.' + m[3]) : 0), text: words });
  }
  if (lines.length) return { synced: true, lines: lines.sort((a, b) => a.t - b.t) };
  return { synced: false, lines: text.split(/\r?\n/).filter(l => !/^\[[a-z]+:.*\]$/i.test(l.trim())).map(text => ({ t: 0, text })) };
}

function highlightLyrics() {
  if (!S.lyrics?.synced) return;
  const t = audio.currentTime + 0.15; let cur = -1;
  S.lyrics.lines.forEach((l, i) => { if (l.t <= t) cur = i; });
  const ps = $$('#panel .lyrics p');
  ps.forEach((p, i) => { p.classList.toggle('now', i === cur); p.classList.toggle('past', i < cur); });
  if (cur >= 0 && cur !== highlightLyrics.last) { highlightLyrics.last = cur; ps[cur]?.scrollIntoView({ block: 'center', behavior: 'smooth' }); }
}

// ---------------------------------------------------------------- Now Playing sheet
// Rises from the player bar and goes back down the same way; tinted with the album's colours.
function fillRange(el) { if (el) el.style.setProperty('--fill', `${(el.value - el.min) / (el.max - el.min) * 100}%`); }

function openNow() {
  if (!current()) return;
  const n = $('#now'); n.hidden = false;
  n.onclick = e => {
    const link = e.target.closest('a[href^="#/"]');
    if (link) {
      e.preventDefault();
      const go = () => { location.hash = link.getAttribute('href'); };
      if (history.state?.overlay === 'now') addEventListener('popstate', () => setTimeout(go, 0), { once: true }); else setTimeout(go, 0);
      closeNow(); return;
    }
    if (e.target === n || e.target.closest('[data-close-now]')) closeNow();
  };
  renderNow();
}
function closeNow() { $('#now').hidden = true; $('#now').innerHTML = ''; }

function renderNow() {
  const s = current(), n = $('#now');
  if (!s || n.hidden) return;
  const h = hash(s.album || s.title) % 360;
  n.innerHTML = `<div class="sheet" role="dialog" aria-label="Now Playing" style="background:radial-gradient(90% 55% at 15% 8%,hsl(${(h + 25) % 360} 75% 62% / .55) 0,transparent 70%),radial-gradient(80% 50% at 95% 30%,hsl(${(h + 330) % 360} 75% 55% / .45) 0,transparent 70%),radial-gradient(100% 60% at 50% 100%,hsl(${(h + 250) % 360} 75% 42% / .55) 0,transparent 70%),hsl(${h} 45% 13%)">
    <button class="grab" data-close-now aria-label="Close Now Playing"></button>
    <div class="big-art">${art(s.art, s.album)}</div>
    <div class="info"><div class="tx"><h2>${esc(s.title)}</h2><a href="#/artist/${encodeURIComponent(s.artist)}" data-close-now>${esc(s.artist)}</a></div>
      <button class="round" id="now-share" aria-label="Share">${IC.share(18)}</button>
      <button class="round" id="now-like" aria-label="${liked(s.id) ? 'Unlike' : 'Like'}">${liked(s.id) ? IC.heart(18) : IC.heartO(18)}</button></div>
    <div class="scrub"><input type="range" id="now-seek" min="0" max="1000" value="0" aria-label="Position"><div class="times"><span id="now-pos">0:00</span><span id="now-left">-0:00</span></div></div>
    <div class="transport"><button id="now-prev" aria-label="Previous">${IC.prev(40)}</button><button id="now-play" aria-label="Play"></button><button id="now-next" aria-label="Next">${IC.next(40)}</button></div>
    <div class="toggles"><button id="now-shuffle" aria-label="Shuffle">${IC.shuffle(22)}</button><button id="now-lyrics" aria-label="Lyrics">${IC.lyrics(22)}</button>
      <button id="now-queue" aria-label="Up Next">${IC.queue(22)}</button><button id="now-sleep" aria-label="Sleep timer" class="${Listen.sleepActive() ? 'on' : ''}">${IC.moon(22)}</button><button id="now-together" aria-label="Listen together" class="${Together.code ? 'on' : ''}">${IC.together(22)}</button><button id="now-repeat" aria-label="Repeat">${S.repeat === 2 ? IC.repeat1(22) : IC.repeat(22)}</button></div>
  </div>`;
  $('#now-like').onclick = () => toggleLike(s.id);
  $('#now-share').onclick = () => shareSong(s, audio.currentTime);
  $('#now-prev').onclick = prev;
  $('#now-next').onclick = () => next();
  $('#now-play').onclick = togglePlay;
  $('#now-shuffle').onclick = () => { toggleShuffle(); renderNowControls(); };
  $('#now-repeat').onclick = () => { cycleRepeat(); renderNow(); };
  $('#now-lyrics').onclick = () => { closeNow(); if (S.panel !== 'lyrics') togglePanel('lyrics'); };
  $('#now-sleep').onclick = () => openSleep();
  $('#now-together').onclick = () => Together.open();
  $('#now-queue').onclick = () => { closeNow(); if (S.panel !== 'queue') togglePanel('queue'); };
  const seek = $('#now-seek');
  seek.oninput = () => { seek.dataset.drag = '1'; fillRange(seek); const d = audio.duration || 0; $('#now-pos').textContent = fmt(seek.value / 1000 * d); };
  seek.onchange = () => { const d = audio.duration || 0; if (d) seekTo(seek.value / 1000 * d); delete seek.dataset.drag; };
  renderNowControls(); updateNowTime();
}
function renderNowControls() {
  const p = $('#now-play'); if (!p) return;
  p.innerHTML = audio.paused ? IC.play(56) : IC.pause(56);
  p.setAttribute('aria-label', audio.paused ? 'Play' : 'Pause');
  $('#now-shuffle').classList.toggle('on', S.shuffle);
  $('#now-repeat').classList.toggle('on', S.repeat > 0);
}
function updateNowTime() {
  const seek = $('#now-seek'); if (!seek || seek.dataset.drag) return;
  const d = audio.duration || current()?.duration || 0;
  seek.value = d ? Math.round(audio.currentTime / d * 1000) : 0; fillRange(seek);
  $('#now-pos').textContent = fmt(audio.currentTime);
  $('#now-left').textContent = '-' + fmt(Math.max(0, d - audio.currentTime));
}
addEventListener('keydown', e => { if (e.key === 'Escape' && !$('#now').hidden) closeNow(); });

// ---------------------------------------------------------------- routing & pages
const go = path => { location.hash = '#/' + path; };
const actions = {
  'play-list': el => playList(S.lists.get(el.dataset.list) || [], 0, false),
  'shuffle-list': el => playList(S.lists.get(el.dataset.list) || [], 0, true),
  'go': el => go(el.dataset.to),
  'shuffle-all': () => playList(S.songs, 0, true),
  'save-list': el => askName('Save as playlist', el.dataset.name || '', 'Save', n => { const p = createPlaylist(n, (S.lists.get(el.dataset.list) || []).map(s => s.id)); go('playlist/' + p.id); toast('Saved to your playlists'); }),
  'rename-pl': el => { const p = S.user.playlists.find(x => x.id === el.dataset.id); if (p) askName('Rename playlist', p.name, 'Save', n => { p.name = n.trim() || p.name; p.updatedAt = Date.now(); saveUser(); renderSidebar(); render(); }); },
  'delete-pl': el => {
    const p = S.user.playlists.find(x => x.id === el.dataset.id); if (!p) return;
    modal(`<h3>Delete "${esc(p.name)}"?</h3><p style="color:var(--muted)">The playlist is removed from this device. Your songs aren't touched.</p>
      <div class="btns"><button class="btn ghost" data-close>Cancel</button><button class="btn primary" id="ok">Delete</button></div>`, m => {
      $('#ok', m).onclick = () => { m.hidden = true; S.user.playlists = S.user.playlists.filter(x => x !== p); (S.user.deletedPlaylists ||= {})[p.id] = Date.now(); saveUser(); renderSidebar(); go('library'); };
    });
  },
  'card-play': (el, e) => { e.stopPropagation(); const l = S.lists.get(el.dataset.list) || []; playList(l, 0, false); },
  'chip': el => { store.set(el.dataset.key, el.dataset.val); render(); },
  'pick-files': () => $('#file-input')?.click(),
  'retaste': () => showOnboarding(true),
  'install': (el, e) => { e.preventDefault(); Install.show(true); },
  'account': () => Account.open(),
  'send-request': () => sendRequest(),
  'reload-people': (el, e) => { e.preventDefault(); loadPeople(); },
  'playback': (el, e) => { e.preventDefault(); openPlaybackSettings(); },
  'offline': (el, e) => { e.preventDefault(); openOffline(); },
  'new-playlist': () => $('#new-playlist').click(),
  'nav-back': (el, e) => { e.preventDefault(); Nav.back(el.dataset.to || 'home'); },
};

// ---------------------------------------------------------------- back, and where you were on each page
// Every page visit is its own history entry (with how deep into the app it is), so the back button, the
// iPhone back swipe and Android's back gesture all return to the page you came from, at the same scroll spot.
const TABS = new Set(['', 'home', 'search', 'library', 'upload', 'manage', 'requests', 'people']);
const Nav = {
  cur: null, depth: 1, fresh: true, scroll: {},
  // Called on every page change, before drawing it.
  enter() {
    const st = history.state;
    if (st && st.page != null) { this.fresh = false; }
    else {
      history.replaceState({ page: Date.now() + Math.random(), depth: this.cur == null ? 1 : this.depth + 1 }, '');
      this.fresh = true;
    }
    this.cur = history.state.page; this.depth = history.state.depth;
  },
  restore(main) { main.scrollTop = this.fresh ? 0 : (this.scroll[this.cur] || 0); this.fresh = false; },
  back(fallback) {
    if ((history.state?.depth || 1) > 1) history.back();
    else { this.cur = null; location.replace('#/' + fallback); } // opened straight onto this page: go up instead
  },
};
$('#main').addEventListener('scroll', () => { if (Nav.cur != null) Nav.scroll[Nav.cur] = $('#main').scrollTop; }, { passive: true });

// Now Playing, dialogs and the queue/lyrics panel each add a history entry while open, so back closes them
// instead of leaving the page underneath.
const Overlays = {
  sel: { now: '#now', modal: '#modal', panel: '#panel' },
  close: { now: () => closeNow(), modal: () => { $('#modal').hidden = true; }, panel: () => S.panel && togglePanel(S.panel) },
  init() {
    for (const [name, sel] of Object.entries(this.sel)) {
      const el = $(sel); let open = !el.hidden;
      new MutationObserver(() => {
        if (open === !el.hidden) return;
        open = !el.hidden;
        if (open) history.pushState({ ...(history.state || {}), overlay: name }, '');
        // Closed by a tap: drop its entry, unless the tap also went to another page (that page's entry is on top now).
        else setTimeout(() => { if (el.hidden && history.state?.overlay === name) history.back(); }, 0);
      }).observe(el, { attributes: true, attributeFilter: ['hidden'] });
    }
    addEventListener('popstate', () => {
      const top = history.state?.overlay;
      for (const [name, sel] of Object.entries(this.sel)) if (!$(sel).hidden && name !== top) this.close[name]();
      if (top && $(this.sel[top]).hidden) history.back(); // an entry left by something already closed: skip it
    });
  },
};
Overlays.init();

function card({ title, sub, artId, seed, to, list, round = false, mix = false }) {
  const key = list ? 'c' + Math.random().toString(36).slice(2, 9) : null;
  if (key) S.lists.set(key, list);
  const fab = list ? `<button class="fab" data-act="card-play" data-list="${key}" title="Play" aria-label="Play ${esc(title)}">${IC.play(16)}</button>` : '';
  if (mix) {
    // Top Picks card: artwork, then a caption strip tinted from the same colours.
    return `<div class="pick" data-act="go" data-to="${esc(to)}" style="background:${tone(seed)}">
      <div class="art">${art(artId, seed, `<span class="tag">${esc(title)}</span>`)}</div>${fab}
      <div class="cap"><b>${esc(title)}</b><span>${esc(sub)}</span></div></div>`;
  }
  return `<div class="card${round ? ' round' : ''}" data-act="go" data-to="${esc(to)}">
    <div class="art">${art(artId, seed)}</div>${fab}
    <div class="t">${esc(title)}</div>${sub ? `<div class="s">${esc(sub)}</div>` : ''}</div>`;
}
const section = (title, body, more) => `<div class="section">${more
  ? `<a href="#/${more}"><h2>${esc(title)}</h2>${IC.chev(18)}</a>` : `<h2>${esc(title)}</h2>`}</div>${body}`;
const row = (cards, cls = '') => `<div class="row ${cls}">${cards.join('')}</div>`;
const pillBtn = (icon, label, act, extra = '') => `<button class="pill-btn" data-act="${act}" ${extra}>${icon}${esc(label)}</button>`;
const albumCard = a => card({ title: a.title, sub: a.artist, artId: a.art, seed: a.title, to: 'album/' + encodeURIComponent(a.key), list: a.songs });
const artistCard = a => card({ title: a.name, sub: '', artId: a.art, seed: a.name, to: 'artist/' + encodeURIComponent(a.name), list: a.songs, round: true });

function hero({ kind, title, meta, artId, seed, list, round = false, extra = '', liked: isLiked = false, numbered = false, playlistId = null }) {
  const key = 'h' + Math.random().toString(36).slice(2, 9); S.lists.set(key, list);
  const artHtml = isLiked ? `<div class="ph" style="background:linear-gradient(135deg,#1ed45e,#0e7a6b);color:#fff;display:grid;place-items:center">${IC.heart(84)}</div>` : art(artId, seed);
  return `<div class="hero${round ? ' round' : ''}"><div class="art">${artHtml}</div><div><div class="kind">${esc(kind)}</div>
    <h1>${esc(title)}</h1><div class="meta">${esc(meta)}</div></div></div>
    <div class="actions">${list.length ? pillBtn(IC.play(18), 'Play', 'play-list', `data-list="${key}"`) + pillBtn(IC.shuffle(18), 'Shuffle', 'shuffle-list', `data-list="${key}"`) : ''}${extra.replaceAll('{list}', key)}</div>
    ${list.length ? songRows(list, { numbered, playlistId }) : ''}`;
}

function render() {
  const [route, ...rest] = (location.hash.replace(/^#\/?/, '') || 'home').split('/');
  const arg = decodeURIComponent(rest.join('/'));
  if (Nav.cur == null || history.state?.page !== Nav.cur) Nav.enter();
  if (route === 'together') { history.replaceState(null, '', location.pathname + '#/home'); setTimeout(() => Together.open(arg), 0); return render(); }
  $$('[data-nav]').forEach(a => a.classList.toggle('active', a.dataset.nav === route));
  const main = $('#main');
  const pages = { home, search, library, album, artist, playlist, mix, liked: likedPage, added, top: topPage, upload, all: allPage, stats: statsPage, requests: requestsPage, people: peoplePage, manage: managePage };
  main.innerHTML = (pages[route] || home)(arg);
  // Pages inside the app (an album, an artist, a playlist...) get a back button if they don't have one.
  if (!TABS.has(route) && pages[route] && !main.querySelector('.back')) {
    const page = main.querySelector('.page') || main;
    page.insertAdjacentHTML('afterbegin', `<a class="back" href="#/home" data-act="nav-back" data-to="${route === 'liked' ? 'library' : 'home'}">${IC.back(20)}Back</a>`);
  }
  $$('[data-nav]').forEach(a => a.classList.toggle('active', a.dataset.nav === (route === 'liked' ? 'library' : route)));
  Nav.restore(main);
  if (route === 'search') { const i = $('#q'); i.focus(); i.setSelectionRange(i.value.length, i.value.length); }
  if (route === 'upload') bindUpload();
  if (route === 'manage') bindManage();
  if (route === 'library') Offline.summary();
}

function home() {
  if (!S.songs.length) return `<div class="page"><h1>Welcome to Cove</h1><div class="empty" style="padding:0">${S.config.canUpload
    ? 'Your library is empty. Drop a zip of songs anywhere in this window to upload it.' : 'No songs yet. Ask the library owner to upload some music.'}</div></div>`;
  const today = new Date().toLocaleDateString(undefined, { weekday: 'long', day: 'numeric', month: 'long' });
  const recent = S.user.recent.map(id => S.byId.get(id)).filter(Boolean);
  const newest = newestFirst(S.songs).slice(0, 20), top = mostPlayed(S.songs).slice(0, 20);
  const songCard = list => s => card({ title: s.title, sub: s.artist, artId: s.art, seed: s.album, to: 'album/' + encodeURIComponent(s.albumKey), list: [s, ...list.filter(x => x !== s)] });
  return `<div class="page"><div class="home-head"><div><div class="eyebrow">${esc(today)}</div><h1>Listen Now</h1></div><span class="acct-slot">${Account.badgeHtml()}</span></div>
    <div class="pills">${pillBtn(IC.shuffle(18), 'Shuffle All', 'shuffle-all')}${pillBtn(IC.heart(18), 'Liked Songs', 'go', 'data-to="liked"')}</div>
    ${S.mixes.length ? section('Top Picks for You', row(S.mixes.map(m => card({ title: m.title, sub: m.subtitle, artId: m.art, seed: m.title, to: 'mix/' + m.id, list: m.songs, mix: true })), 'picks')) : ''}
    ${recent.length ? section('Recently Played', row(recent.slice(0, 20).map(songCard(recent)))) : ''}
    ${section('Recently Added', row(newest.map(songCard(newest))), 'added')}
    ${top.length ? section('Most Played', row(top.map(songCard(top))), 'top') : ''}
    ${section('Albums', row(S.albums.slice(0, 30).map(albumCard)), 'library/albums')}
    ${section('Artists', row(S.artists.slice(0, 30).map(artistCard)), 'library/artists')}
    ${S.config.mode === 'web' ? requestCard() : ''}
    </div><div class="footnote">${S.songs.length} songs · ${S.albums.length} albums · ${S.artists.length} artists${S.config.canUpload ? ' · drop a zip anywhere to add more' : ''}</div>`;
}

function search() {
  const q = store.get('q', '');
  const t = q.trim().toLowerCase();
  const hit = x => x.toLowerCase().includes(t);
  let body;
  if (!t) body = section('Browse albums', `<div class="grid">${S.albums.map(albumCard).join('')}</div>`);
  else {
    const ar = S.artists.filter(a => hit(a.name)), al = S.albums.filter(a => hit(a.title) || hit(a.artist));
    const so = S.songs.filter(s => hit(s.title) || hit(s.artist) || hit(s.album));
    body = (ar.length ? section('Artists', row(ar.slice(0, 20).map(artistCard))) : '') + (al.length ? section('Albums', row(al.slice(0, 20).map(albumCard))) : '')
      + (so.length ? section('Songs', songRows(so.slice(0, 200))) : '') + (!ar.length && !al.length && !so.length ? `<div class="empty">Nothing matches "${esc(q)}"</div>${S.config.mode === 'web' ? requestCard() : ''}` : '');
  }
  setTimeout(() => { const i = $('#q'); if (i) i.oninput = () => { store.set('q', i.value); clearTimeout(search.t); search.t = setTimeout(render, 180); }; });
  return `<div class="page"><h1>Search</h1><input id="q" class="search-box" placeholder="Songs, albums or artists" value="${esc(q)}" autocomplete="off">${body}</div>`;
}

function chips(key, options, cur) {
  return `<div class="chips">${options.map(o => `<button class="pill${o === cur ? ' on' : ''}" data-act="chip" data-key="${key}" data-val="${esc(o)}">${esc(o)}</button>`).join('')}</div>`;
}

function library(sub = '') {
  const back = `<a class="back" href="#/library" data-act="nav-back" data-to="library">${IC.back(20)}Back</a>`;
  if (sub === 'playlists') {
    return `<div class="page">${back}<h1>Playlists</h1><div class="grid" style="margin-top:20px">${card({ title: 'Liked Songs', sub: `${S.user.liked.length} songs`, artId: null, seed: 'liked', to: 'liked' })
      .replace(/<div class="ph" style="[^"]*">/, `<div class="ph" style="background:linear-gradient(135deg,#1ed45e,#0e7a6b);color:#fff;display:grid;place-items:center">${IC.heart(56)}`)}
      ${S.user.playlists.map(p => { const f = S.byId.get(p.songIds[0]); return card({ title: p.name, sub: `${p.songIds.length} songs`, artId: f?.art, seed: p.name, to: 'playlist/' + p.id, list: p.songIds.map(id => S.byId.get(id)).filter(Boolean) }); }).join('')}</div>
      ${S.user.playlists.length ? '' : '<div class="empty" style="padding-left:0">Make one with "+ New Playlist", or use ⋯ on any song.</div>'}</div>`;
  }
  if (sub === 'albums') return `<div class="page">${back}<h1>Albums</h1><div class="grid" style="margin-top:20px">${S.albums.map(albumCard).join('')}</div></div>`;
  if (sub === 'artists') return `<div class="page">${back}<h1>Artists</h1><div class="grid" style="margin-top:20px">${S.artists.map(artistCard).join('')}</div></div>`;
  if (sub === 'songs') {
    const sort = store.get('songSort', 'A–Z');
    const list = sort === 'Recently Added' ? newestFirst(S.songs) : sort === 'Most Played' ? S.songs.slice().sort((a, b) => (S.user.plays[b.id] || 0) - (S.user.plays[a.id] || 0)) : S.songs.slice().sort((a, b) => a.title.localeCompare(b.title));
    const key = 'lib' + Date.now(); S.lists.set(key, list);
    return `<div class="page">${back}<h1>Songs</h1><div class="pills">${pillBtn(IC.play(18), 'Play', 'play-list', `data-list="${key}"`)}${pillBtn(IC.shuffle(18), 'Shuffle', 'shuffle-list', `data-list="${key}"`)}</div>
      ${chips('songSort', ['A–Z', 'Recently Added', 'Most Played'], sort)}</div>${songRows(list)}`;
  }
  const downloaded = 0;
  const rowLink = (to, icon, label, count) => `<a href="#/${to}"><span class="gi">${icon}</span><span class="gl">${esc(label)}</span>${count != null ? `<span class="gc">${count}</span>` : ''}<span class="chev">${IC.chev(14)}</span></a>`;
  const newestAlbums = S.albums.slice().sort((a, b) => Math.max(...b.songs.map(s => s.addedAt)) - Math.max(...a.songs.map(s => s.addedAt))).slice(0, 12);
  return `<div class="page"><div class="home-head"><h1>Library</h1><button class="acct signin" data-act="new-playlist" aria-label="New playlist">${IC.plus(18)}</button></div>
    <div class="group">
      ${rowLink('library/playlists', IC.list(22), 'Playlists', S.user.playlists.length)}
      ${rowLink('library/artists', IC.person(22), 'Artists', S.artists.length)}
      ${rowLink('library/albums', IC.album(22), 'Albums', S.albums.length)}
      ${rowLink('library/songs', IC.note(22), 'Songs', S.songs.length)}
      ${rowLink('liked', IC.heartO(22), 'Liked Songs', S.user.liked.length)}
    </div>
    <div class="group" style="margin-top:14px">
      ${rowLink('stats', IC.chart(22), 'Listening Stats', null)}
      <a href="#" data-act="playback"><span class="gi">${IC.eq(22)}</span><span class="gl">Playback &amp; Equalizer</span><span class="gc">${Listen.soundName() === 'Off' ? '' : esc(Listen.soundName())}</span><span class="chev">${IC.chev(14)}</span></a>
      ${Offline.available() ? `<a href="#" data-act="offline"><span class="gi">${IC.download(22)}</span><span class="gl">Songs on This Device</span><span class="gc" id="offline-sum"></span><span class="chev">${IC.chev(14)}</span></a>` : ''}
    </div>
    ${newestAlbums.length ? section('Recently Added', `<div class="grid">${newestAlbums.map(albumCard).join('')}</div>`, 'added') : ''}
    <div class="footnote" style="padding-left:0"><a href="#" data-act="retaste">Change your music taste</a>${S.config.mode === 'web' && !Install.isStandalone() ? ' · <a href="#" data-act="install">Install app</a>' : ''}</div></div>`;
}

function album(key) {
  const a = S.albums.find(x => x.key === key);
  if (!a) return '<div class="empty">This album isn\'t in your library any more.</div>';
  const years = [...new Set(a.songs.map(s => s.year).filter(Boolean))];
  return hero({ kind: 'Album', title: a.title, meta: `${a.artist}${years.length ? ' · ' + years[0] : ''} · ${a.songs.length} songs`, artId: a.art, seed: a.title, list: a.songs, numbered: true });
}
function artist(name) {
  const a = S.artists.find(x => x.name === name);
  if (!a) return '<div class="empty">This artist isn\'t in your library any more.</div>';
  const albums = S.albums.filter(al => al.songs.some(s => byArtist(s, name)));
  return hero({ kind: 'Artist', title: a.name, meta: `${a.songs.length} songs`, artId: a.art, seed: a.name, list: a.songs, round: true })
    + (albums.length ? `<div class="page">${section('Albums', row(albums.map(albumCard)))}</div>` : '');
}
function playlist(id) {
  const p = S.user.playlists.find(x => x.id === id);
  if (!p) return '<div class="empty">This playlist was deleted.</div>';
  const list = p.songIds.map(x => S.byId.get(x)).filter(Boolean);
  return hero({ kind: 'Playlist', title: p.name, meta: `${list.length} songs${list.length > 1 ? ' · drag ≡ to reorder' : ''}`, artId: list.find(s => s.art)?.art, seed: p.name, list, playlistId: p.id,
    extra: `<button class="pill" data-act="rename-pl" data-id="${esc(p.id)}">Rename</button><button class="pill" data-act="delete-pl" data-id="${esc(p.id)}">Delete</button>` })
    + (list.length ? '' : '<div class="empty">Add songs with ⋯ → Add to playlist.</div>');
}
function mix(id) {
  const m = S.mixes.find(x => x.id === id);
  if (!m) return '<div class="empty">This mix has changed. Find today\'s mixes on Home.</div>';
  return hero({ kind: 'Made for you', title: m.title, meta: m.subtitle, artId: m.art, seed: m.title, list: m.songs,
    extra: `<button class="pill" data-act="save-list" data-list="{list}" data-name="${esc(m.title)}">Save as playlist</button>` });
}
function likedPage() {
  const list = S.user.liked.map(id => S.byId.get(id)).filter(Boolean);
  return hero({ kind: 'Playlist', title: 'Liked Songs', meta: `${list.length} songs`, list, liked: true })
    + (list.length ? '' : '<div class="empty">Songs you like show up here. Tap ♡ in the player or use ⋯ on a song.</div>');
}
function added() {
  const list = newestFirst(S.songs).slice(0, 200);
  return hero({ kind: 'Collection', title: 'Recently added', meta: `Your newest ${list.length} songs`, artId: list.find(s => s.art)?.art, seed: 'added', list,
    extra: '<button class="pill" data-act="save-list" data-list="{list}" data-name="Recently added">Save as playlist</button>' });
}
function topPage() {
  const list = mostPlayed(S.songs).slice(0, 100);
  return hero({ kind: 'Collection', title: 'Most played', meta: `Your top ${list.length} songs`, artId: list.find(s => s.art)?.art, seed: 'top', list,
    extra: list.length ? '<button class="pill" data-act="save-list" data-list="{list}" data-name="Most played">Save as playlist</button>' : '' })
    + (list.length ? '' : '<div class="empty">Play some music and your favourites show up here.</div>');
}
function allPage() { return hero({ kind: 'Collection', title: 'All songs', meta: `${S.songs.length} songs`, seed: 'all', list: S.songs }); }

// ---------------------------------------------------------------- manage songs (desktop app only)
// Filter the library, tick songs, delete them. The owner's desktop app removes them from the index and
// moves the files to the Drive bin.
const Manage = { q: '', artist: '', album: '', genre: '', lang: '', added: '', dupes: false, sort: 'Artist', sel: new Set(), last: -1, list: [], busy: false };
const MG_LIMIT = 800;
const MG_AGES = { 'Last 24 hours': 86400, 'Last 7 days': 7 * 86400, 'Last 30 days': 30 * 86400, 'Older than a year': -365 * 86400 };
const mgNorm = t => t.toLowerCase().replace(/\(.*?\)|\[.*?\]/g, ' ').replace(/\b(feat|ft)\.?\s.*$/, '').replace(/[^\p{L}\p{N}]+/gu, ' ').trim();
const mgKey = s => mgNorm(s.artist) + '|' + mgNorm(s.title);

function manageFiltered() {
  const M = Manage, t = M.q.trim().toLowerCase(), now = Date.now() / 1000, age = MG_AGES[M.added];
  let list = S.songs.filter(s => (!t || s.title.toLowerCase().includes(t) || s.artist.toLowerCase().includes(t) || s.album.toLowerCase().includes(t))
    && (!M.artist || byArtist(s, M.artist)) && (!M.album || s.albumKey === M.album) && (!M.genre || (s.genre || 'No genre') === M.genre)
    && (!M.lang || s.lang === M.lang)
    && (!age || (s.addedAt > 1e9 && (age > 0 ? now - s.addedAt < age : now - s.addedAt > -age))));
  if (M.dupes) {
    const count = new Map();
    for (const s of S.songs) count.set(mgKey(s), (count.get(mgKey(s)) || 0) + 1);
    list = list.filter(s => count.get(mgKey(s)) > 1).sort((a, b) => mgKey(a).localeCompare(mgKey(b)) || a.addedAt - b.addedAt);
  } else if (M.sort === 'Recently Added') list.sort((a, b) => b.addedAt - a.addedAt);
  else if (M.sort === 'Title') list.sort((a, b) => a.title.localeCompare(b.title));
  else list.sort((a, b) => a.artist.localeCompare(b.artist) || a.album.localeCompare(b.album) || inAlbumOrder(a, b));
  return list;
}

function managePage() {
  if (!S.config.canUpload) return '<div class="empty">Managing songs works in the Cove desktop app.</div>';
  const M = Manage;
  const opts = (key, label, values) => `<select class="mg-sel" data-f="${key}" aria-label="${esc(label)}"><option value="">${esc(label)}</option>${values.map(([v, l]) =>
    `<option value="${esc(v)}"${v === M[key] ? ' selected' : ''}>${esc(l)}</option>`).join('')}</select>`;
  const uniq = arr => [...new Set(arr)].sort((a, b) => a.localeCompare(b));
  const albums = S.albums.filter(a => !M.artist || a.songs.some(s => byArtist(s, M.artist)));
  const active = M.q || M.artist || M.album || M.genre || M.lang || M.added || M.dupes;
  return `<div class="page mg"><h1>Manage Songs</h1>
    <p class="mg-lead">Filter, tick the songs you don't want, and delete them for everyone.</p>
    <div class="mg-filters">
      <input id="mg-q" class="search-box" placeholder="Filter by title, artist or album" value="${esc(M.q)}" autocomplete="off">
      <div class="mg-row-f">
        ${opts('artist', 'All artists', S.artists.map(a => [a.name, a.name]))}
        ${opts('album', 'All albums', albums.map(a => [a.key, a.title]))}
        ${opts('genre', 'All genres', uniq(S.songs.map(s => s.genre || 'No genre')).map(g => [g, g]))}
        ${opts('lang', 'All languages', uniq(S.songs.map(s => s.lang)).map(l => [l, l]))}
        ${opts('added', 'Added any time', Object.keys(MG_AGES).map(k => [k, k]))}
      </div>
      <div class="mg-row-f">
        <button class="pill${M.dupes ? ' on' : ''}" id="mg-dupes" aria-pressed="${M.dupes}">Possible duplicates</button>
        ${M.dupes ? '' : chips('mgSort', ['Artist', 'Title', 'Recently Added'], M.sort).replace('class="chips"', 'class="chips mg-sort"')}
        ${active ? '<button class="btn ghost mg-reset" id="mg-reset">Clear filters</button>' : ''}
      </div>
    </div>
    <div class="mg-bar" id="mg-bar"></div>
    <div id="mg-list"></div></div>`;
}

function renderManageList() {
  const M = Manage, box = $('#mg-list'); if (!box) return;
  M.list = manageFiltered();
  const shown = M.list.slice(0, MG_LIMIT);
  const day = t => t > 1e9 ? new Date(t * 1000).toLocaleDateString(undefined, { day: 'numeric', month: 'short', year: 'numeric' }) : '';
  box.innerHTML = shown.length ? `<div class="mg-list">${shown.map((s, i) => `
    <div class="mg-item${M.sel.has(s.id) ? ' on' : ''}" data-i="${i}" role="checkbox" tabindex="0" aria-checked="${M.sel.has(s.id)}">
      <span class="mg-box" aria-hidden="true"></span>
      <div class="thumb">${art(s.art, s.album)}</div>
      <div class="mg-tx"><div class="st">${esc(s.title)}</div><div class="sa">${esc(s.artist)} · ${esc(s.album)}</div></div>
      <div class="mg-meta">${esc(day(s.addedAt))}</div>
      <div class="mg-meta d">${s.duration ? fmt(s.duration) : ''}</div>
    </div>`).join('')}</div>${M.list.length > MG_LIMIT ? `<div class="footnote" style="padding-left:0">Showing ${MG_LIMIT} of ${M.list.length}. Narrow the filter to see the rest. "Select all" still picks all ${M.list.length}.</div>` : ''}`
    : `<div class="empty" style="padding-left:0">${M.dupes ? 'No possible duplicates here.' : 'No songs match these filters.'}</div>`;
  renderManageBar();
}

function renderManageBar() {
  const M = Manage, bar = $('#mg-bar'); if (!bar) return;
  for (const id of M.sel) if (!S.byId.has(id)) M.sel.delete(id);
  const n = M.sel.size, inView = M.list.filter(s => M.sel.has(s.id)).length;
  const all = M.list.length > 0 && inView === M.list.length;
  const mb = [...M.sel].reduce((t, id) => t + (S.byId.get(id)?.size || 0), 0) / 1e6;
  bar.innerHTML = `<label class="mg-all"><input type="checkbox" id="mg-all"${all ? ' checked' : ''}${M.list.length ? '' : ' disabled'}>
      <span>${n ? `<b>${n}</b> selected${n > inView ? ` (${n - inView} hidden by filters)` : ''}${mb >= 1 ? ` · ${mb.toFixed(0)} MB` : ''}` : `Select all ${M.list.length}`}</span></label>
    <span class="mg-gap"></span>
    ${n ? '<button class="btn ghost" id="mg-none">Deselect</button>' : ''}
    <button class="btn danger" id="mg-del"${n && !M.busy ? '' : ' disabled'}>${M.busy ? 'Deleting…' : n ? `Delete ${n} song${n > 1 ? 's' : ''}` : 'Delete'}</button>`;
  const cb = $('#mg-all'); if (cb) cb.indeterminate = inView > 0 && !all;
}

function bindManage() {
  const M = Manage, page = $('.mg'); if (!page) return;
  renderManageList();
  const q = $('#mg-q');
  q.oninput = () => { M.q = q.value; clearTimeout(bindManage.t); bindManage.t = setTimeout(renderManageList, 150); };
  page.onchange = e => {
    const f = e.target.dataset.f;
    if (f) { M[f] = e.target.value; if (f === 'artist') M.album = ''; return render(); }
    if (e.target.id === 'mg-all') { for (const s of M.list) e.target.checked ? M.sel.add(s.id) : M.sel.delete(s.id); return renderManageList(); }
  };
  page.onkeydown = e => { if ((e.key === ' ' || e.key === 'Enter') && e.target.classList.contains('mg-item')) { e.preventDefault(); e.target.click(); } };
  page.onclick = e => {
    const item = e.target.closest('.mg-item');
    if (item) {
      const i = +item.dataset.i, s = M.list[i], on = !M.sel.has(s.id);
      const [a, b] = e.shiftKey && M.last >= 0 ? [Math.min(M.last, i), Math.max(M.last, i)] : [i, i];
      for (let k = a; k <= b; k++) {
        const x = M.list[k]; on ? M.sel.add(x.id) : M.sel.delete(x.id);
        const el = $(`.mg-item[data-i="${k}"]`, page);
        if (el) { el.classList.toggle('on', on); el.setAttribute('aria-checked', on); }
      }
      M.last = i;
      return renderManageBar();
    }
    const id = e.target.closest('button')?.id;
    if (id === 'mg-dupes') { M.dupes = !M.dupes; return render(); }
    if (id === 'mg-reset') { Object.assign(M, { q: '', artist: '', album: '', genre: '', lang: '', added: '', dupes: false }); return render(); }
    if (id === 'mg-none') { M.sel.clear(); return renderManageList(); }
    if (id === 'mg-del') return confirmDelete();
    const chip = e.target.closest('[data-act="chip"]');
    if (chip && chip.dataset.key === 'mgSort') { e.stopPropagation(); M.sort = chip.dataset.val; return render(); }
  };
}

function confirmDelete() {
  const M = Manage, ids = [...M.sel], n = ids.length; if (!n || M.busy) return;
  const names = ids.slice(0, 3).map(id => S.byId.get(id)).filter(Boolean).map(s => `<li>${esc(s.title)} <span>· ${esc(s.artist)}</span></li>`).join('');
  modal(`<h3>Delete ${n} song${n > 1 ? 's' : ''}?</h3>
    <ul class="mg-confirm">${names}${n > 3 ? `<li><span>and ${n - 3} more</span></li>` : ''}</ul>
    <p class="mg-warn">They'll disappear from Cove on every device, including from everyone's playlists. The files go to the bin in your Google Drive. To bring a song back, upload it again.</p>
    <div class="btns"><button class="btn ghost" data-close>Cancel</button><button class="btn danger" id="ok">Delete ${n} song${n > 1 ? 's' : ''}</button></div>`, m => {
    $('#ok', m).onclick = async () => { m.hidden = true; await deleteSongs(ids); };
  });
}

async function deleteSongs(ids) {
  const M = Manage;
  M.busy = true; renderManageBar();
  try {
    const r = await fetch('api/songs/delete', { method: 'POST', headers: { 'content-type': 'application/json' }, body: JSON.stringify({ ids }) });
    const res = await r.json().catch(() => ({}));
    if (!r.ok) throw new Error(res.error || 'Couldn\'t delete the songs. Try again.');
    await loadLibrary();
    ids.forEach(id => M.sel.delete(id));
    toast(`Deleted ${res.removed} song${res.removed === 1 ? '' : 's'}` + (res.binFailed ? ` (${res.binFailed} file${res.binFailed > 1 ? 's' : ''} couldn't be moved to the Drive bin)` : ''));
  } catch (ex) {
    toast(ex.message);
  } finally {
    M.busy = false;
    if (location.hash.startsWith('#/manage')) render(); else renderSidebar();
  }
}

// ---------------------------------------------------------------- sidebar
function renderSidebar() {
  $('#side-playlists').innerHTML = S.user.playlists.map(p => `<a href="#/playlist/${esc(p.id)}">${esc(p.name)}</a>`).join('');
  $$('.desktop-only').forEach(el => (el.hidden = !S.config.canUpload));
}

// ---------------------------------------------------------------- uploads (desktop app only)
function upload() {
  const jobs = S.jobs.slice().reverse();
  return `<div class="page"><h1>Upload music</h1>
    <div class="dropzone" id="dropzone" data-act="pick-files"><strong>Drop zips or songs here</strong>or click to choose files.
      Songs are shrunk to save space, and anything already in your library is skipped.</div>
    <input type="file" id="file-input" multiple accept=".zip,audio/*,.flac,.opus,.m4a,.lrc" hidden>
    <div id="jobs">${jobs.map(jobHtml).join('')}</div></div>`;
}
function jobHtml(j) {
  const pct = j.status === 'sending' ? j.sent : j.total_new ? j.done / j.total_new : j.status === 'done' ? 1 : 0;
  const line = {
    sending: `Sending to the uploader… ${Math.round((j.sent || 0) * 100)}%`,
    queued: 'Waiting…', checking: 'Checking for songs you already have…',
    details: `Adding covers, albums & lyrics ${j.details_done || 0} of ${j.details_total || 0}…`,
    uploading: `Uploading ${j.done} of ${j.total_new} new songs (${j.duplicates} already in your library)`,
    done: j.uploaded ? `Done: ${j.uploaded} new songs added${j.duplicates ? `, ${j.duplicates} duplicates skipped` : ''}. ${Math.round(j.before_mb)} MB → ${Math.round(j.after_mb)} MB`
      : `Nothing new: all ${j.duplicates} songs were already in your library.`,
    error: 'Failed: ' + (j.error || 'unknown error'),
  }[j.status] || j.status;
  const skippedBad = j.failed && j.status !== 'error' ? ` ${j.failed} song${j.failed > 1 ? 's' : ''} couldn't be read and ${j.failed > 1 ? 'were' : 'was'} skipped.` : '';
  return `<div class="job"><div class="jt"><span>${esc(j.name)}</span><span style="color:var(--muted)">${j.status === 'done' ? '✓' : ''}</span></div>
    <div class="js">${esc(line + skippedBad)}</div>${j.status === 'done' || j.status === 'error' ? '' : `<div class="bar"><i style="width:${Math.round(pct * 100)}%"></i></div>`}</div>`;
}
function renderJobs() { const el = $('#jobs'); if (el) el.innerHTML = S.jobs.slice().reverse().map(jobHtml).join(''); }

function bindUpload() {
  const input = $('#file-input');
  if (input) input.onchange = () => { sendFiles([...input.files]); input.value = ''; };
}

function sendFile(file, params, job) {
  return new Promise((resolve, reject) => {
    const x = new XMLHttpRequest();
    x.open('POST', 'api/upload?' + new URLSearchParams({ name: file.name, ...params }));
    x.upload.onprogress = e => { if (job && e.lengthComputable) { job.sent = e.loaded / e.total; renderJobs(); } };
    x.onload = () => (x.status < 300 ? resolve(JSON.parse(x.responseText || '{}')) : reject(new Error(x.responseText || x.status)));
    x.onerror = () => reject(new Error('connection lost'));
    x.send(file);
  });
}

async function sendFiles(files) {
  if (!S.config.canUpload || !files.length) return;
  if (!location.hash.startsWith('#/upload')) go('upload');
  const zips = files.filter(f => /\.zip$/i.test(f.name));
  const loose = files.filter(f => !/\.zip$/i.test(f.name));
  for (const f of zips) {
    const job = { name: f.name, status: 'sending', sent: 0 }; S.jobs.push(job); renderJobs();
    try { await sendFile(f, {}, job); S.jobs.splice(S.jobs.indexOf(job), 1); } catch (e) { job.status = 'error'; job.error = e.message; }
    renderJobs(); pollJobs();
  }
  if (loose.length) {
    const batch = 'b' + Date.now();
    const job = { name: `${loose.length} songs`, status: 'sending', sent: 0 }; S.jobs.push(job); renderJobs();
    try {
      for (let i = 0; i < loose.length; i++) { await sendFile(loose[i], { batch }); job.sent = (i + 1) / loose.length; renderJobs(); }
      await api('api/upload/commit?' + new URLSearchParams({ batch, label: job.name }), { method: 'POST' });
      S.jobs.splice(S.jobs.indexOf(job), 1);
    } catch (e) { job.status = 'error'; job.error = e.message; }
    renderJobs(); pollJobs();
  }
}

async function pollJobs() {
  clearTimeout(pollJobs.t);
  try {
    const server = await (await api('api/jobs')).json();
    const local = S.jobs.filter(j => j.status === 'sending' || (j.status === 'error' && !j.id));
    const wasBusy = S.jobs.some(j => j.id && !['done', 'error'].includes(j.status));
    S.jobs = [...server, ...local];
    renderJobs();
    const busy = server.some(j => !['done', 'error'].includes(j.status));
    if (wasBusy && !busy) { await loadLibrary(); renderSidebar(); if (!location.hash.startsWith('#/upload')) render(); toast('Library updated'); }
    if (busy || local.length) pollJobs.t = setTimeout(pollJobs, 1000);
  } catch { pollJobs.t = setTimeout(pollJobs, 3000); }
}

// Drop anywhere in the window (desktop app)
let dragDepth = 0;
const hasFiles = e => [...(e.dataTransfer?.types || [])].includes('Files');
addEventListener('dragenter', e => { if (S.config.canUpload && hasFiles(e)) { dragDepth++; $('#drop-overlay').hidden = false; } });
addEventListener('dragleave', e => { if (hasFiles(e) && --dragDepth <= 0) { dragDepth = 0; $('#drop-overlay').hidden = true; } });
addEventListener('dragover', e => { if (hasFiles(e)) e.preventDefault(); });
addEventListener('drop', e => {
  if (!hasFiles(e)) return;
  e.preventDefault(); dragDepth = 0; $('#drop-overlay').hidden = true;
  if (S.config.canUpload) sendFiles([...e.dataTransfer.files]);
});

// ---------------------------------------------------------------- onboarding
function showOnboarding(again = false) {
  const count = (list, key) => Object.entries(list.reduce((m, s) => (s[key] && (m[s[key]] = (m[s[key]] || 0) + 1), m), {})).sort((a, b) => b[1] - a[1]);
  const languages = count(S.songs, 'lang');
  const pickedL = new Set(again ? S.user.favLanguages : []);
  const pickedG = new Set(again ? S.user.favGenres : []), pickedA = new Set(again ? S.user.favArtists : []);
  const inLang = () => S.songs.filter(s => !pickedL.size || pickedL.has(s.lang));
  const steps = [...(languages.length > 1 ? ['lang'] : []), ...(S.songs.some(s => s.genre) ? ['genre'] : []), 'artist'];
  let si = 0;
  const el = document.createElement('div'); el.className = 'onboard'; document.body.append(el);
  const bar = document.createElement('div'); bar.className = 'onboard-bar'; document.body.append(bar);
  const finish = () => {
    Object.assign(S.user, { onboarded: true, favLanguages: [...pickedL], favGenres: [...pickedG], favArtists: [...pickedA], tasteAt: Date.now() }); saveUser();
    S.mixes = recommend(); el.remove(); bar.remove(); render();
    setTimeout(() => Install.show(), 1500);
  };
  const draw = () => {
    const step = steps[si], head = `<div style="color:var(--muted);font-weight:700">Step ${si + 1} of ${steps.length}</div>`;
    const back = si > 0 ? '<button class="btn ghost" data-back>Back</button>' : '';
    if (step === 'lang') {
      el.innerHTML = `${head}<h1>Which languages do you listen to?</h1><p>Your mixes and suggestions will stick to these. Pick none to hear everything.</p>
        <div class="genre-grid">${languages.map(([l, n]) => `<button class="${pickedL.has(l) ? 'on' : ''}" data-l="${esc(l)}">${esc(l)} · ${n}</button>`).join('')}</div>`;
      bar.innerHTML = `<span>${back}<button class="btn ghost" data-skip>Skip</button></span><button class="btn primary" data-next>Next${pickedL.size ? ` (${pickedL.size})` : ''}</button>`;
    } else if (step === 'genre') {
      const genres = count(inLang(), 'genre').map(([g]) => g);
      el.innerHTML = `${head}<h1>What do you like to listen to?</h1><p>Pick a few genres. Cove uses them to build your first mixes.</p>
        <div class="genre-grid">${genres.map(g => `<button class="${pickedG.has(g) ? 'on' : ''}" data-g="${esc(g)}">${esc(g)}</button>`).join('')}</div>`;
      bar.innerHTML = `<span>${back}<button class="btn ghost" data-skip>Skip</button></span><button class="btn primary" data-next>Next${pickedG.size ? ` (${pickedG.size})` : ''}</button>`;
    } else {
      const order = S.artists.filter(a => !pickedL.size || a.songs.some(s => pickedL.has(s.lang)))
        .sort((a, b) => b.songs.filter(s => pickedG.has(s.genre)).length - a.songs.filter(s => pickedG.has(s.genre)).length || b.songs.length - a.songs.length);
      el.innerHTML = `${head}<h1>Choose artists you like</h1><p>Pick 3 or more.</p>
        <div class="artist-grid">${order.map(a => `<button class="${pickedA.has(a.name) ? 'on' : ''}" data-a="${esc(a.name)}"><div class="art">${art(a.art, a.name)}</div><div class="nm">${esc(a.name)}</div></button>`).join('')}</div>`;
      const n = pickedA.size;
      bar.innerHTML = `<span>${back}<button class="btn ghost" data-skip>Skip</button></span><button class="btn primary" data-done ${n && n < 3 ? 'disabled' : ''}>${!n ? 'Done' : n < 3 ? `Pick ${3 - n} more` : `Done (${n})`}</button>`;
    }
  };
  el.onclick = e => {
    const l = e.target.closest('[data-l]'), g = e.target.closest('[data-g]'), a = e.target.closest('[data-a]');
    if (l) { pickedL.has(l.dataset.l) ? pickedL.delete(l.dataset.l) : pickedL.add(l.dataset.l); }
    else if (g) { pickedG.has(g.dataset.g) ? pickedG.delete(g.dataset.g) : pickedG.add(g.dataset.g); }
    else if (a) { pickedA.has(a.dataset.a) ? pickedA.delete(a.dataset.a) : pickedA.add(a.dataset.a); }
    else return;
    const y = el.scrollTop; draw(); el.scrollTop = y;
  };
  bar.onclick = e => {
    if (e.target.closest('[data-skip]') || e.target.closest('[data-done]')) finish();
    else if (e.target.closest('[data-next]')) { si++; draw(); el.scrollTop = 0; }
    else if (e.target.closest('[data-back]')) { si--; draw(); el.scrollTop = 0; }
  };
  draw();
}

// ---------------------------------------------------------------- "Add to Home Screen" prompt (phones, web app only)
const Install = {
  deferred: null, // Android/Chrome's install event, saved for our own button
  isStandalone: () => matchMedia('(display-mode: standalone)').matches || navigator.standalone === true,
  isIOS: () => /iphone|ipad|ipod/i.test(navigator.userAgent) || (navigator.platform === 'MacIntel' && navigator.maxTouchPoints > 1),
  isIOSSafari() {
    const ua = navigator.userAgent;
    return this.isIOS() && /safari/i.test(ua) && !/crios|fxios|edgios|opios|gsa\/|fban|fbav|instagram|line\/|whatsapp|snapchat|twitter/i.test(ua);
  },
  isPhone: () => matchMedia('(max-width: 760px)').matches || /android|iphone|ipod/i.test(navigator.userAgent),
  snoozed: () => Date.now() < store.get('installSnooze', 0),

  show(force = false) {
    if (S.config.mode !== 'web' || this.isStandalone()) return;
    if (!force && (!this.isPhone() || this.snoozed())) return;
    const b = $('#install');
    let body;
    if (this.deferred) {
      body = `<div class="ins-text"><strong>Install Cove</strong><span>Get it on your home screen, full screen, like a real app.</span></div>
        <button class="btn primary" data-ins="go">Install</button>`;
    } else if (this.isIOSSafari()) {
      body = `<div class="ins-text"><strong>Add Cove to your Home Screen</strong>
        <span>1. Tap <b class="ins-share" aria-label="Share">⬆︎</b> <b>Share</b> (on newer iPhones it's under <b>•••</b>)<br>2. Choose <b>Add to Home Screen</b></span></div>`;
    } else if (this.isIOS()) {
      body = `<div class="ins-text"><strong>Open in Safari to install</strong><span>Only Safari can add Cove to your Home Screen. Use "Open in Safari" (or copy the link into Safari).</span></div>`;
    } else if (/android/i.test(navigator.userAgent)) {
      body = `<div class="ins-text"><strong>Install Cove</strong><span>Open your browser's ⋮ menu and choose <b>Add to Home screen</b> or <b>Install app</b>.</span></div>`;
    } else if (force) {
      body = `<div class="ins-text"><strong>Install Cove</strong><span>Use your browser's menu: <b>Install Cove</b> or <b>Apps → Install this site as an app</b>.</span></div>`;
    } else return;
    b.innerHTML = `<div class="ins-icon"><img src="icon-192.png" alt=""></div>${body}<button class="icon ins-x" data-ins="close" aria-label="Not now" title="Not now">✕</button>`;
    b.hidden = false;
    b.onclick = async e => {
      const a = e.target.closest('[data-ins]')?.dataset.ins;
      if (a === 'close') { b.hidden = true; store.set('installSnooze', Date.now() + 7 * 86400000); }
      if (a === 'go' && this.deferred) {
        this.deferred.prompt();
        const choice = await this.deferred.userChoice.catch(() => null);
        this.deferred = null; b.hidden = true;
        if (choice?.outcome === 'accepted') toast('Cove is on your home screen');
      }
    };
  },
};
addEventListener('beforeinstallprompt', e => { e.preventDefault(); Install.deferred = e; Install.show(); });
addEventListener('appinstalled', () => { $('#install').hidden = true; });

// ---------------------------------------------------------------- sign-in screen (web version)
// Listening needs a Google sign-in. Shown before anything else loads.
function showGate() {
  const g = $('#gate'); if (!g.hidden) return;
  document.body.classList.add('gated');
  g.hidden = false;
  // A slowly drifting wall of album covers behind the sign-in panel. Colour meshes until real covers arrive.
  const ROWS = 5, PER = 12;
  const rows = [...Array(ROWS)].map((_, r) => {
    const tiles = [...Array(PER)].map((_, i) => `<div class="wt" style="${mesh('w' + r + '-' + i)}"></div>`).join('');
    return `<div class="wall-row${r % 2 ? ' rev' : ''}" style="animation-duration:${70 + r * 12}s">${tiles}${tiles}</div>`;
  }).join('');
  g.innerHTML = `<div class="gate-bg" aria-hidden="true"><div class="gate-wall">${rows}</div><div class="gate-shade"></div></div>
    <section class="gate-panel" aria-labelledby="gate-title">
      <div class="gate-brand"><img src="icon.svg" alt=""><span>cove</span></div>
      <h1 id="gate-title">Your music.<br><span>No ads. Ever.</span></h1>
      <div id="gate-btn" class="gate-btn"></div>
      <div id="gate-err" class="gate-err" role="alert"></div>
      <p class="gate-fine">Shares your name, email and photo. The library owner can see what you play.</p>
    </section>`;
  loadShowcase();
  if (!S.config.googleClientId) { $('#gate-err').textContent = 'Sign-in isn\'t available right now. Try again later.'; return; }
  const dark = !matchMedia('(prefers-color-scheme: light)').matches;
  Account.renderButton($('#gate-btn'), { theme: dark ? 'outline' : 'filled_black', width: 320 });
}
/** Fills the cover wall with random album covers from the library (images only). */
async function loadShowcase() {
  try {
    const { covers = [] } = await (await fetch('api/showcase?n=24')).json();
    if (!covers.length) return;
    $$('#gate .wall-row').forEach((row, r) => {
      const tiles = $$('.wt', row), half = tiles.length / 2;
      tiles.forEach((t, i) => {
        const id = covers[(r * 5 + (i % half) * 2) % covers.length]; // same cover in both copies of a row, so the loop is seamless
        const img = new Image();
        img.alt = ''; img.decoding = 'async'; img.loading = 'lazy';
        img.onload = () => img.classList.add('in');
        img.src = 'api/cover/' + encodeURIComponent(id);
        t.append(img);
      });
    });
  } catch { /* keep the colour placeholders */ }
}
/** Tell the owner this device opened the app without signing in (device type and rough location only). */
function hello() {
  const ua = navigator.userAgent;
  const platform = /iPhone|iPad|iPod/.test(ua) ? 'iPhone/iPad' : /Android/.test(ua) ? 'Android' : /Windows/.test(ua) ? 'Windows' : /Mac/.test(ua) ? 'Mac' : /Linux/.test(ua) ? 'Linux' : 'Other';
  const browser = /Edg\//.test(ua) ? 'Edge' : /CriOS|Chrome\//.test(ua) ? 'Chrome' : /FxiOS|Firefox\//.test(ua) ? 'Firefox' : /Safari\//.test(ua) ? 'Safari' : 'Browser';
  fetch('api/hello', { method: 'POST', headers: { 'content-type': 'application/json' },
    body: JSON.stringify({ device: deviceId(), platform: `${platform} · ${browser}`, app: Install.isStandalone() ? 'installed web app' : 'web' }) }).catch(() => {});
}

// ---------------------------------------------------------------- accounts: Sign in with Google + sync
// Likes, playlists, play history and taste follow a signed-in person across web, desktop and Android.
// The server merges devices: newest like/unlike and playlist edit win, play counts add up per device.
const Account = {
  token: store.get('authToken', ''),
  user: store.get('authUser', null),
  lastSync: 0,
  syncing: false,
  get enabled() { return Boolean(S.config.googleClientId); },

  headers() { return { authorization: `Bearer ${this.token}`, 'content-type': 'application/json' }; },

  toSync() {
    const u = S.user, now = Date.now();
    u.likeTs ||= {};
    u.liked.forEach((id, i) => { if (!(u.likeTs[id] > 0)) u.likeTs[id] = now - i; }); // likes made before signing in
    if (!u.playsDev) u.playsDev = { [deviceId()]: { ...u.plays } };                    // plays counted before signing in
    const playlists = {};
    for (const p of u.playlists) playlists[p.id] = { name: p.name, songIds: p.songIds, createdAt: p.createdAt || 0, updatedAt: p.updatedAt || p.createdAt || 1 };
    for (const [id, t] of Object.entries(u.deletedPlaylists || {})) if (!playlists[id]) playlists[id] = { deleted: true, updatedAt: t };
    return {
      likes: u.likeTs, playlists, plays: u.playsDev,
      history: u.history.map(e => ({ id: e.id, at: e.at, d: e.d || deviceId() })),
      taste: { onboarded: u.onboarded, favArtists: u.favArtists, favGenres: u.favGenres, favLanguages: u.favLanguages, updatedAt: u.tasteAt || 0 },
    };
  },

  fromSync(d) {
    const u = S.user;
    u.likeTs = d.likes || {};
    u.liked = Object.entries(u.likeTs).filter(([, t]) => t > 0).sort((a, b) => b[1] - a[1]).map(([id]) => id);
    const pls = Object.entries(d.playlists || {});
    u.playlists = pls.filter(([, p]) => !p.deleted)
      .map(([id, p]) => ({ id, name: p.name, songIds: p.songIds || [], createdAt: p.createdAt || 0, updatedAt: p.updatedAt || 0 }))
      .sort((a, b) => a.createdAt - b.createdAt);
    u.deletedPlaylists = Object.fromEntries(pls.filter(([, p]) => p.deleted).map(([id, p]) => [id, p.updatedAt]));
    u.playsDev = d.plays || {};
    u.plays = {};
    for (const counts of Object.values(u.playsDev)) for (const [id, n] of Object.entries(counts)) u.plays[id] = (u.plays[id] || 0) + n;
    u.history = d.history || [];
    const seen = new Set(); u.recent = [];
    for (let i = u.history.length - 1; i >= 0 && u.recent.length < 50; i--) {
      const id = u.history[i].id; if (!seen.has(id)) { seen.add(id); u.recent.push(id); }
    }
    const t = d.taste;
    if (t && t.updatedAt && t.updatedAt >= (u.tasteAt || 0)) {
      Object.assign(u, { onboarded: Boolean(t.onboarded), favArtists: t.favArtists || [], favGenres: t.favGenres || [], favLanguages: t.favLanguages || [], tasteAt: t.updatedAt });
    }
    store.set('user', u); // not saveUser(): that would start another sync
  },

  async sync() {
    if (!this.token || this.syncing) return;
    this.syncing = true;
    try {
      const r = await fetch('api/sync', { method: 'PUT', headers: this.headers(), body: JSON.stringify({ data: this.toSync() }) });
      if (r.status === 401) return this.forget();
      if (!r.ok) return;
      this.fromSync((await r.json()).data || {});
      this.lastSync = Date.now();
      S.mixes = recommend(); renderSidebar(); updateNowPlaying();
      if (!/^#\/(search|upload)/.test(location.hash) && !$('.onboard')) render();
    } catch { /* offline: try again later */ } finally { this.syncing = false; }
  },

  schedule() {
    if (!this.token) return;
    clearTimeout(this.t); this.t = setTimeout(() => this.sync(), 3000);
  },

  forget() {
    this.token = ''; this.user = null; store.set('authToken', ''); store.set('authUser', null); this.renderBadge();
  },

  async signedIn(credential) {
    try {
      const r = await fetch('api/auth/google', { method: 'POST', headers: { 'content-type': 'application/json' }, body: JSON.stringify({ credential, device: deviceId() }) });
      const j = await r.json();
      if (!r.ok) return toast(j.error || 'Sign-in failed');
      this.token = j.token; this.user = j.user;
      store.set('authToken', j.token); store.set('authUser', j.user);
      $('#modal').hidden = true;
      if (!$('#gate').hidden) { await this.sync(); location.reload(); return; }
      toast(`Signed in as ${j.user.name}`);
      this.renderBadge();
      await this.sync();
    } catch { toast('Sign-in failed. Check your connection.'); }
  },

  async signOut() {
    try { await fetch('api/auth/me', { method: 'DELETE', headers: this.headers() }); } catch { /* still sign out here */ }
    this.forget();
    if (S.config.signInRequired) { location.reload(); return; }
    toast('Signed out. Your library stays on this device.');
  },

  loadGis() {
    return this.gis ||= new Promise((resolve, reject) => {
      const s = document.createElement('script');
      s.src = 'https://accounts.google.com/gsi/client'; s.async = true;
      s.onload = () => resolve(); s.onerror = () => reject(new Error('Google sign-in could not load.'));
      document.head.append(s);
    });
  },

  async renderButton(el, { theme = 'filled_black', width = 280 } = {}) {
    try {
      await this.loadGis();
      google.accounts.id.initialize({ client_id: S.config.googleClientId, callback: r => this.signedIn(r.credential), ux_mode: 'popup', auto_select: false });
      google.accounts.id.renderButton(el, { theme, size: 'large', shape: 'pill', text: 'continue_with', width });
    } catch (e) { el.textContent = e.message; }
  },

  initial(u) { return esc((u?.name || '?').trim().charAt(0).toUpperCase()); },

  badgeHtml() {
    if (!this.enabled) return '';
    const u = this.user;
    return u
      ? `<button class="acct" data-act="account" aria-label="Account: ${esc(u.name)}">${u.picture ? `<img src="${esc(u.picture)}" alt="" referrerpolicy="no-referrer">` : this.initial(u)}</button>`
      : '<button class="acct signin" data-act="account">Sign in</button>';
  },

  renderBadge() {
    const side = $('#side-account');
    if (side) side.innerHTML = !this.enabled ? '' : this.user
      ? `<button class="side-acct" data-act="account">${this.user.picture ? `<img src="${esc(this.user.picture)}" alt="" referrerpolicy="no-referrer">` : `<span>${this.initial(this.user)}</span>`}<span class="nm">${esc(this.user.name)}</span></button>`
      : '<button class="side-acct" data-act="account"><span>↪</span><span class="nm">Sign in to sync</span></button>';
    $$('.acct-slot').forEach(s => (s.innerHTML = this.badgeHtml()));
  },

  open() {
    const u = this.user;
    if (!u) {
      modal(`<h3>Sync your music</h3><p style="color:var(--muted);margin:0 0 18px">Sign in with Google to keep your likes, playlists and mixes the same on your phone, computer and the web.</p>
        <div id="gsi-btn" style="min-height:44px;display:flex;justify-content:center"></div>
        <p style="color:var(--faint);font-size:12px;margin:16px 0 0">Cove only gets your name, email address and profile picture. The library's owner can see who has signed in and what they play, to keep the music relevant.</p>
        <div class="btns"><button class="btn ghost" data-close>Not now</button></div>`, m => this.renderButton($('#gsi-btn', m)));
      return;
    }
    const ago = this.lastSync ? `Synced ${Math.max(1, Math.round((Date.now() - this.lastSync) / 60000))} min ago` : 'Not synced yet';
    modal(`<div style="display:flex;gap:14px;align-items:center">${u.picture ? `<img src="${esc(u.picture)}" alt="" referrerpolicy="no-referrer" style="width:56px;height:56px;border-radius:50%">` : ''}
      <div><h3 style="margin:0">${esc(u.name)}</h3><div style="color:var(--muted)">${esc(u.email)}</div></div></div>
      <p style="color:var(--muted);margin:18px 0 0">Your likes, playlists and mixes sync to every device you sign in on. ${esc(ago)}.</p>
      <p style="color:var(--faint);font-size:12px;margin:10px 0 0">The library's owner can see your name and what you play.</p>
      <div class="btns"><button class="btn ghost" id="signout">Sign out</button><button class="btn primary" id="syncnow">Sync now</button></div>`, m => {
      $('#signout', m).onclick = () => { m.hidden = true; this.signOut(); };
      $('#syncnow', m).onclick = async () => { await this.sync(); m.hidden = true; toast('Synced'); };
    });
  },

  start() {
    this.renderBadge();
    if (!this.enabled) return;
    if (this.token) this.sync();
    document.addEventListener('visibilitychange', () => { if (document.visibilityState === 'visible') this.sync(); });
  },
};

// ---------------------------------------------------------------- share a song, from a moment in it
// The link opens Cove (web or the Android app) and plays the song from that point, then similar songs.
const momentLink = (s, at) => `${location.origin}${location.pathname.replace(/[^/]*$/, '')}moment?s=${encodeURIComponent(s.id)}${at >= 1 ? `&t=${Math.floor(at)}` : ''}`;
function shareSong(s, at = 0) {
  at = Math.max(0, Math.floor(at || 0));
  modal(`<h3>Share</h3><div class="share-song">${art(s.art, s.album)}<div><b>${esc(s.title)}</b><span>${esc(s.artist)}</span></div></div>
    <label class="share-at"><input type="checkbox" id="sh-at" ${at >= 5 ? 'checked' : ''}> Start at <input type="text" id="sh-time" value="${fmt(at)}" inputmode="numeric" aria-label="Start time"></label>
    <p class="set-note" style="margin:6px 0 0">Friends need to be signed in to Cove to play it.</p>
    <div class="btns"><button class="btn ghost" data-close>Cancel</button>${navigator.share ? '<button class="btn ghost" id="sh-copy">Copy link</button><button class="btn primary" id="sh-go">Share</button>' : '<button class="btn primary" id="sh-copy">Copy link</button>'}</div>`, m => {
    const time = $('#sh-time', m), box = $('#sh-at', m);
    time.oninput = () => (box.checked = true);
    const link = () => {
      const [a, b] = time.value.split(':').map(Number);
      const t = b === undefined ? a : a * 60 + b;
      return momentLink(s, box.checked && isFinite(t) ? t : 0);
    };
    $('#sh-copy', m).onclick = async () => {
      try { await navigator.clipboard.writeText(link()); m.hidden = true; toast('Link copied'); } catch { toast(link()); }
    };
    const go = $('#sh-go', m);
    if (go) go.onclick = async () => {
      try { await navigator.share({ title: `${s.title} · ${s.artist}`, text: `Listen to ${s.title} by ${s.artist} on Cove`, url: link() }); m.hidden = true; } catch { /* cancelled */ }
    };
  });
}
// Opened from a shared link: /moment?s=<song id>&t=<seconds>
function openMoment() {
  if (!/\/moment$/.test(location.pathname)) return;
  const q = new URLSearchParams(location.search), s = S.byId.get(q.get('s') || ''), at = Math.max(0, +q.get('t') || 0);
  history.replaceState(null, '', location.pathname.replace(/moment$/, '') + '#/home');
  if (!s) return toast("That song isn't in the library anymore");
  const play = () => {
    const list = radio(s);
    playList([s, ...list.filter(x => x !== s)]);
    if (at) audio.addEventListener('loadedmetadata', () => { audio.currentTime = at; }, { once: true });
  };
  modal(`<h3>Shared with you</h3><div class="share-song">${art(s.art, s.album)}<div><b>${esc(s.title)}</b><span>${esc(s.artist)}${at ? ` · from ${fmt(at)}` : ''}</span></div></div>
    <div class="btns"><button class="btn ghost" data-close>Not now</button><button class="btn primary" id="mo-play">Play</button></div>`, m => {
    $('#mo-play', m).onclick = () => { m.hidden = true; play(); };
  });
}

// ---------------------------------------------------------------- listen together
// Everyone in a session hears the same song at the same moment. The server keeps one shared record (the queue,
// which song, playing or paused, and where in the song at what time); every device checks in every few seconds,
// follows changes, and nudges its speed slightly to stay in step. Anyone in the session can play, pause, skip,
// seek or add songs.
const Together = {
  code: '', v: 0, room: null, people: [], offset: 0, rtt: Infinity,
  sig: '', kind: 'user', userSeek: 0, pending: null, pushT: 0, pushing: false, localAt: 0, timer: 0, blocked: false,
  get available() { return S.config.mode === 'web' && Boolean(Account.token); },
  serverNow() { return Date.now() + this.offset; },

  async call(method, body, query = '') {
    const t0 = Date.now();
    const r = await fetch('api/together' + query, { method, headers: Account.headers(), body: body ? JSON.stringify(body) : undefined });
    const t1 = Date.now(), j = await r.json().catch(() => ({}));
    // The server's clock, estimated from the quickest round trip (slowly forgetting old ones).
    this.rtt += 20;
    if (j.now && t1 - t0 <= this.rtt) { this.rtt = t1 - t0; this.offset = j.now - (t0 + t1) / 2; }
    return { status: r.status, t0, ...j };
  },

  state() {
    const order = S.order.map(i => S.queue[i]);
    const from = Math.max(0, S.pos - 20);
    return { queue: order.slice(from, from + 500), pos: Math.max(0, S.pos - from), playing: !audio.paused, at: audio.currentTime || 0, repeat: S.repeat };
  },
  sigOf() { return `${hash(S.order.map(i => S.queue[i]).join())}|${S.pos}|${!audio.paused}|${S.repeat}`; },

  // Something changed on this device (song, queue, play/pause, repeat): tell the others.
  changed(kind) {
    if (!this.code || this.applying) return;
    if (kind !== 'seek' && this.sigOf() === this.sig) return;
    kind = kind || this.kind; this.kind = 'user';
    this.pending = this.pending === 'user' || kind === 'user' || kind === 'seek' ? 'user' : 'auto';
    this.localAt = Date.now();
    clearTimeout(this.pushT); this.pushT = setTimeout(() => this.push(), 150);
  },
  seeked() {
    if (this.code && !this.applying && Date.now() - this.userSeek < 1500) { this.userSeek = 0; this.changed('seek'); }
  },
  async push(retry = true) {
    if (this.pushing) { this.pushT = setTimeout(() => this.push(retry), 200); return; }
    const kind = this.pending || 'user'; this.pending = null; this.pushT = 0;
    if (!this.code) return;
    this.pushing = true;
    try {
      this.sig = this.sigOf();
      const r = await this.call('POST', { op: 'set', code: this.code, base: this.v, state: { ...this.state(), auto: kind === 'auto' } });
      if (r.status === 404) return this.end(true);
      if (!r.room) return;
      this.v = r.v;
      if (r.status === 409) {
        // Someone else changed it first. A song ending by itself here just follows theirs; a tap of yours wins.
        if (kind === 'auto' || !retry) this.adopt(r.room);
        else { this.pending = 'user'; this.pushing = false; return this.push(false); }
      } else { this.room = r.room; }
    } catch { /* offline: the next check-in sorts it out */ } finally { this.pushing = false; }
  },

  async poll() {
    if (!this.code) return;
    try {
      const r = await this.call('GET', null, `?code=${this.code}&have=${this.v}`);
      if (r.status === 404) return this.end(true);
      if (r.people) this.setPeople(r.people);
      // Skip news that left before a change of ours: ours is on its way.
      const busy = this.pushing || this.pending || r.t0 < this.localAt;
      if (r.room && r.v > this.v && !busy) { this.v = r.v; this.adopt(r.room); } else if (!busy) this.align();
    } catch { /* offline */ }
  },
  loop() {
    clearTimeout(this.timer);
    if (!this.code) return;
    this.timer = setTimeout(() => this.poll().finally(() => this.loop()), document.visibilityState === 'visible' ? 3000 : 6000);
  },

  expected(room = this.room) { return room ? (room.playing ? room.at + (this.serverNow() - room.ts) / 1000 : room.at) : 0; },
  // Keep in step: small gaps close by playing up to 5% faster or slower, big ones jump.
  align() {
    const room = this.room, s = current();
    if (!room || !s || s.id !== room.queue[room.pos] || audio.readyState < 1) return;
    const want = this.expected(), gap = want - audio.currentTime;
    if (isFinite(audio.duration) && want > audio.duration - 0.3) return; // about to move on anyway
    if (!room.playing || audio.paused || Math.abs(gap) > 1.5) {
      audio.playbackRate = 1;
      if (Math.abs(gap) > (room.playing ? 0.4 : 0.15)) audio.currentTime = Math.max(0, want);
    } else {
      audio.playbackRate = Math.abs(gap) < 0.05 ? 1 : 1 + Math.max(-0.05, Math.min(0.05, gap / 4));
    }
  },

  // Follow the session's state.
  adopt(room) {
    const prevRoom = this.room; this.room = room;
    const want = room.queue[room.pos];
    const loaded = Boolean(want) && audio.src.endsWith(fileUrl(want));
    this.applying = true;
    try {
      // The song changed while ours is in its last seconds: overlap like a normal crossfade instead of cutting it off.
      const nextId = S.queue[S.order[S.pos + 1]];
      const nearEnd = !audio.paused && isFinite(audio.duration) && audio.duration - audio.currentTime < Listen.prefs.fade + 2;
      let crossed = false;
      if (!loaded && want && nearEnd && Listen.prefs.fade > 0 && nextId === want) { Listen.crossfade(); crossed = true; }
      S.queue = room.queue.slice(); S.order = S.queue.map((_, i) => i); S.pos = room.queue.length ? room.pos : -1; S.shuffle = false;
      $('#btn-shuffle').classList.toggle('on', false);
      if (S.repeat !== room.repeat) { S.repeat = (room.repeat + 2) % 3; cycleRepeat(); }
      if (want && !loaded && !crossed) {
        Listen.autoStarted = room.auto;
        loadCurrent(false);
        audio.addEventListener('loadedmetadata', () => this.align(), { once: true });
        if (prevRoom && !room.auto && room.byId !== this.me()) toast(`${room.by || 'Someone'} played ${current()?.title || 'a song'}`);
      } else if (!want) { audio.pause(); }
      if (want) {
        if (room.playing && audio.paused) {
          if (!loaded && !crossed) recordPlay(want);
          audio.play().then(() => (this.blocked = false)).catch(() => { this.blocked = true; toast('Tap play to join in'); });
        }
        if (!room.playing && !audio.paused) audio.pause();
        this.align();
      }
      updateNowPlaying(); updatePlayButton();
      if (S.panel === 'queue') renderPanel();
      this.sig = this.sigOf();
    } finally { this.applying = false; this.kind = 'user'; }
  },
  me() { return this.people.find(p => p.me)?.id; },

  setPeople(list) {
    const before = new Map(this.people.map(p => [p.id, p]));
    if (this.people.length) {
      for (const p of list) if (!before.has(p.id) && !p.me) toast(`${p.name.split(' ')[0]} joined`);
      for (const p of this.people) if (!list.some(x => x.id === p.id) && !p.me) toast(`${p.name.split(' ')[0]} left`);
    }
    this.people = list;
    this.badge();
    if ($('#tg-people')) $('#tg-people').innerHTML = this.peopleHtml();
  },
  badge() {
    const b = $('#btn-together'), on = Boolean(this.code);
    b.classList.toggle('on', on); b.classList.toggle('dim', !on);
    b.title = on ? `Listening together (${this.people.length})` : 'Listen together';
    b.dataset.count = on && this.people.length > 1 ? this.people.length : '';
    $('#now-together')?.classList.toggle('on', on);
  },
  peopleHtml() {
    return this.people.map(p => `<div class="tg-person">${p.picture ? `<img src="${esc(p.picture)}" alt="" referrerpolicy="no-referrer">` : `<span>${esc(p.name[0] || '?')}</span>`}<b>${esc(p.name)}${p.me ? ' (you)' : ''}</b></div>`).join('');
  },
  link() { return `${location.origin}${location.pathname}#/together/${this.code}`; },

  begin(code, r) {
    clearTimeout(this.pushT); this.pending = null; // nothing from before joining gets sent
    this.code = code; store.set('together', code);
    this.v = r.v; this.people = []; this.setPeople(r.people || []);
    this.loop();
  },
  async create() {
    try {
      const r = await this.call('POST', { op: 'create', state: this.state() });
      if (!r.code) return toast("Couldn't start a session, try again");
      this.begin(r.code, r); this.room = r.room; this.sig = this.sigOf();
      this.open();
    } catch { toast("Couldn't start a session, try again"); }
  },
  async join(code, quiet = false) {
    code = String(code || '').trim().toUpperCase().replace(/[^A-Z0-9]/g, '');
    if (!code) return;
    let joined = false;
    if (audio.src && audio.paused) audio.play().then(() => { if (!joined) audio.pause(); }).catch(() => {}); // lets later play() calls work on iPhone
    try {
      const r = await this.call('GET', null, `?code=${code}&have=0`);
      if (r.status === 404 || r.status === 400) { if (quiet) this.end(); return toast(quiet ? 'Your listening session ended' : "That session has ended, or the code isn't right"); }
      if (!r.room) return quiet || toast("Couldn't join, try again");
      if (this.code && this.code !== code) await this.leave(true);
      joined = true;
      this.begin(code, r);
      this.adopt(r.room);
      if (!quiet) { $('#modal').hidden = true; toast(`Joined · ${this.people.length} listening`); }
    } catch { if (!quiet) toast("Couldn't join, try again"); }
  },
  async leave(silent = false) {
    const code = this.code;
    this.end();
    if (code) this.call('POST', { op: 'leave', code }).catch(() => {});
    if (!silent) toast('Left the session. The music carries on here.');
  },
  end(gone = false) {
    this.code = ''; store.set('together', ''); this.room = null; this.people = []; this.v = 0;
    clearTimeout(this.timer); clearTimeout(this.pushT); this.pending = null;
    audio.playbackRate = 1;
    this.badge();
    if (gone) toast('The listening session ended');
  },
  // Back in the session after a reload. Until it has joined, nothing here is sent (this device's old state would win).
  start() { const code = store.get('together', ''); this.badge(); if (code && this.available) this.join(code, true); else store.set('together', ''); },

  open(code = '') {
    if (S.config.mode !== 'web') return modal(`<h3>Listen together</h3><p style="color:var(--muted)">Open Cove on the web to listen together with friends.</p><div class="btns"><button class="btn primary" data-close>OK</button></div>`);
    if (!Account.token) {
      return modal(`<h3>Listen together</h3><p style="color:var(--muted)">Sign in first, so the people you're listening with can see who's here.</p>
        <div class="btns"><button class="btn ghost" data-close>Not now</button><button class="btn primary" id="tg-signin">Sign in</button></div>`, m => {
        $('#tg-signin', m).onclick = () => { m.hidden = true; Account.open(); };
      });
    }
    if (this.code && !code) {
      return modal(`<h3>Listening together</h3><p style="color:var(--muted);margin:0 0 14px">Everyone hears the same song at the same moment. Anyone here can play, pause, skip or add songs.</p>
        <div class="tg-code">${esc(this.code)}</div>
        <div id="tg-people" class="tg-people">${this.peopleHtml()}</div>
        <div class="btns"><button class="btn ghost" id="tg-leave">Leave</button><button class="btn primary" id="tg-share">Invite</button></div>`, m => {
        $('#tg-leave', m).onclick = () => { m.hidden = true; this.leave(); };
        $('#tg-share', m).onclick = async () => {
          const url = this.link();
          try { if (navigator.share) return await navigator.share({ title: 'Listen with me on Cove', url }); } catch { return; }
          try { await navigator.clipboard.writeText(url); toast('Invite link copied'); } catch { toast(url); }
        };
      });
    }
    modal(`<h3>Listen together</h3><p style="color:var(--muted);margin:0 0 16px">Play the same songs at the same moment as your friends, wherever they are. Anyone in the session can play, pause, skip or add songs.</p>
      <button class="btn primary tg-wide" id="tg-start">Start a session</button>
      <div class="tg-or">or join one</div>
      <div class="tg-join"><input type="text" id="tg-code" placeholder="Code" maxlength="6" autocapitalize="characters" autocomplete="off" spellcheck="false" value="${esc(code)}"><button class="btn ghost" id="tg-go">Join</button></div>
      <div class="btns"><button class="btn ghost" data-close>Close</button></div>`, m => {
      $('#tg-start', m).onclick = () => { m.hidden = true; this.create(); };
      const go = () => this.join($('#tg-code', m).value);
      $('#tg-go', m).onclick = go;
      $('#tg-code', m).onkeydown = e => e.key === 'Enter' && go();
    });
  },
};

// ---------------------------------------------------------------- start
async function start() {
  try { S.config = await (await api('api/config')).json(); } catch (e) { if (e.message === 'locked') return; }
  if (S.config.signInRequired) {
    // A saved sign-in is checked (and the streaming cookie refreshed) before anything loads.
    let ok = false;
    if (Account.token) {
      try { const r = await fetch('api/auth/me', { headers: Account.headers() }); ok = r.ok && Boolean((await r.json()).user); if (r.ok && !ok) Account.forget(); }
      catch { ok = true; } // offline: let the cached app open
    }
    if (!ok) { hello(); showGate(); return; }
  }
  renderSidebar();
  try { await loadLibrary(); } catch (e) {
    if (e.message === 'locked') return;
    $('#main').innerHTML = `<div class="page"><h1>Can't reach your music</h1><div class="empty" style="padding:0">${esc(e.message)}</div></div>`; return;
  }
  renderSidebar();
  addEventListener('hashchange', render);
  render();
  restoreSession();
  openMoment();
  if (new URLSearchParams(location.search).has('onboarded')) S.user.onboarded = true; // used for screenshots/tests
  if (!S.user.onboarded && S.songs.length) showOnboarding();
  if (S.config.canUpload) pollJobs();
  Account.start();
  Together.start();
  setTimeout(() => { if (!$('.onboard')) Install.show(); }, 4000);
  if (S.config.mode === 'web' && 'serviceWorker' in navigator) navigator.serviceWorker.register('sw.js').catch(() => {});
  // Desktop app: tell the helper the window is still open (it shuts down when the window closes).
  if (S.config.mode === 'desktop') setInterval(() => fetch('api/ping').catch(() => {}), 5000);
  const doAction = new URLSearchParams(location.search).get('do');
  if (doAction === 'shuffle' && S.songs.length) { playList(S.songs, 0, true); if (audio.paused) toast('Tap play to start'); }
  if (doAction === 'resume' && current()) { audio.play().catch(() => toast('Tap play to carry on')); }
  if (doAction) history.replaceState(null, '', location.pathname + location.hash);
  if (S.config.mode === 'desktop') { requestBadge(); setInterval(requestBadge, 5 * 60 * 1000); }
}
start();
