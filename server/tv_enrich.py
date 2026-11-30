"""
Fills in what downloaded songs are missing before they're uploaded:

  genre, album artist   from Apple's public iTunes catalogue (only when title, artist and length all match)
  lyrics                synced (or plain) lyrics from LRCLIB, saved as "<song>.lrc" next to the song
  cover art             if the file has no picture, the iTunes artwork, saved as "<song>.jpg" next to it

The uploader then picks up the tags, the .lrc and the .jpg like any other upload.
Never prints song names: callers get counts only.
"""
from __future__ import annotations

import json
import re
import subprocess
import time
import urllib.parse
import urllib.request
from pathlib import Path

AUDIO = {".opus", ".ogg", ".mp3", ".m4a", ".flac", ".aac", ".wav"}
UA = {"User-Agent": "Cove-music-uploader/1.0"}
_last_itunes = 0.0


def _get_json(url: str, timeout: int = 15):
    req = urllib.request.Request(url, headers=UA)
    with urllib.request.urlopen(req, timeout=timeout) as r:
        return json.loads(r.read().decode("utf-8"))


def _norm(t: str) -> str:
    t = t.lower()
    t = re.sub(r"\(.*?\)|\[.*?\]", " ", t)
    t = re.sub(r"\s-\s.*$", "", t)  # "Song - Remastered 2011"
    t = re.sub(r"\b(feat|ft)\.?\s.*$", "", t)
    return re.sub(r"[^\w]+", " ", t).strip()


def _first_artist(a: str) -> str:
    return re.split(r",|&| x | feat\.? | ft\.? |;|/", a, maxsplit=1)[0].strip()


def itunes_match(artist: str, title: str, duration: float, album: str = "") -> dict | None:
    """Best catalogue match, or None when nothing matches closely enough."""
    global _last_itunes
    term = f"{_first_artist(artist)} {_norm(title)}"
    for country in ("IN", "US"):
        wait = 1.2 - (time.time() - _last_itunes)  # stay well under Apple's ~20 calls/minute
        if wait > 0:
            time.sleep(wait)
        _last_itunes = time.time()
        q = urllib.parse.urlencode({"term": term, "entity": "song", "limit": 10, "country": country})
        try:
            results = _get_json(f"https://itunes.apple.com/search?{q}").get("results", [])
        except Exception:
            time.sleep(3)
            continue
        want_t, want_a = _norm(title), _norm(_first_artist(artist))
        best = None
        for r in results:
            rt, ra = _norm(r.get("trackName", "")), _norm(r.get("artistName", ""))
            if not rt or (rt != want_t and not (rt.startswith(want_t) or want_t.startswith(rt))):
                continue
            if want_a not in ra and ra not in want_a:
                continue
            secs = (r.get("trackTimeMillis") or 0) / 1000
            if duration and secs and abs(secs - duration) > 6:
                continue
            coll = r.get("collectionName", "")
            score = (rt == want_t) * 2 + (abs(secs - duration) < 2 if duration and secs else 0)
            single = bool(re.search(r"-\s+(Single|EP)$", coll))
            ca = (r.get("collectionArtistName") or "").lower()
            compilation = "various" in ca or (ca and _norm(ca) != ra) or bool(re.search(r"(hits|best|greatest|collection|relax|essentials|party|workout|chill)", coll.lower()))
            score += -4 if compilation else 0 if single else 1.5  # prefer the original album, then the single
            if album and _norm(coll) and (_norm(coll) == _norm(album) or _norm(coll).startswith(_norm(album))):
                score += 3
            when = r.get("releaseDate") or "9999"
            if best is None or (score, -int(when[:4] if when[:4].isdigit() else 9999)) > (best[0], -int((best[1].get("releaseDate") or "9999")[:4])):
                best = (score, r)
        if best:
            return best[1]
    return None

