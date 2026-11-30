import { drive } from './_lib.js';

// The library index (library.json in Drive), cached for a minute per server instance.
let cached = null, cachedAt = 0, coverSet = new Set();

export async function libraryText() {
  if (!cached || Date.now() - cachedAt > 60_000) {
    const q = encodeURIComponent("name = 'library.json' and trashed = false");
    const list = await (await drive(`/files?q=${q}&orderBy=modifiedTime%20desc&pageSize=1&fields=files(id)`)).json();
    const id = list.files?.[0]?.id;
    cached = id ? await (await drive(`/files/${id}?alt=media`)).text() : '{"songs":[]}';
    cachedAt = Date.now();
    try { coverSet = new Set((JSON.parse(cached).songs || []).map(s => s.art).filter(Boolean)); } catch { coverSet = new Set(); }
  }
  return cached;
}

/** Ids of album-cover images (never songs or lyrics). */
export async function coverIds() {
  await libraryText();
  return coverSet;
}
