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


def lrclib_lyrics(artist: str, title: str, album: str, duration: float) -> str:
    """Synced lyrics if LRCLIB has them, else plain lyrics, else ''."""
    a = _first_artist(artist)
    params = {"artist_name": a, "track_name": title}
    if album:
        params["album_name"] = album
    if duration:
        params["duration"] = str(round(duration))
    try:
        j = _get_json("https://lrclib.net/api/get?" + urllib.parse.urlencode(params))
        if not j.get("instrumental"):
            return (j.get("syncedLyrics") or j.get("plainLyrics") or "").strip()
        return ""
    except Exception:
        pass
    try:  # looser search, closest length wins
        hits = _get_json("https://lrclib.net/api/search?" + urllib.parse.urlencode({"track_name": _norm(title), "artist_name": a}))
        hits = [h for h in hits if not h.get("instrumental") and (h.get("syncedLyrics") or h.get("plainLyrics"))
                and (not duration or abs((h.get("duration") or 0) - duration) <= 4)]
        hits.sort(key=lambda h: (not h.get("syncedLyrics"), abs((h.get("duration") or 0) - duration)))
        if hits:
            return (hits[0].get("syncedLyrics") or hits[0].get("plainLyrics") or "").strip()
    except Exception:
        pass
    return ""


def _has_picture(path: Path, ffmpeg: str) -> bool:
    r = subprocess.run([ffmpeg, "-nostdin", "-loglevel", "error", "-i", str(path), "-an", "-map", "0:v:0?",
                        "-frames:v", "1", "-f", "null", "-"], capture_output=True, timeout=60)
    # with no picture stream ffmpeg reports "Output file does not contain any stream"
    return r.returncode == 0 and b"does not contain any stream" not in r.stderr


def _spotify_embed(kind: str, sid: str) -> dict:
    """Public metadata from Spotify's embed page (no account needed)."""
    req = urllib.request.Request(f"https://open.spotify.com/embed/{kind}/{sid}", headers={"User-Agent": "Mozilla/5.0"})
    with urllib.request.urlopen(req, timeout=20) as r:
        html = r.read().decode("utf-8", errors="replace")
    m = re.search(r'<script id="__NEXT_DATA__" type="application/json">(.*?)</script>', html, re.S)
    return json.loads(m.group(1))["props"]["pageProps"]["state"]["data"]["entity"] if m else {}


def tag_from_spotify(folder: Path) -> int:
    """Sunnify's Opus files carry no tags. Its manifest maps each file to its Spotify track id, so write
    title, artists, album, year and track number from Spotify, and save Spotify's cover as "<song>.jpg"."""
    import mutagen
    tagged = 0
    albums: dict[str, dict] = {}
    for manifest in Path(folder).rglob(".sunnify-manifest.jsonl"):
        for line in manifest.read_text(encoding="utf-8", errors="replace").splitlines():
            try:
                row = json.loads(line)
                p = Path(row["file"])
                p = p if p.is_absolute() else manifest.parent / p
                if not p.exists():
                    continue
                f = mutagen.File(p, easy=True)
                if f is None:
                    continue
                if f.tags is None:
                    f.add_tags()
                if f.tags.get("title") and f.tags.get("album") and p.with_suffix(".jpg").exists():
                    continue
                e = _spotify_embed("track", row["id"])
                if not e:
                    continue
                time.sleep(0.3)
                artists = [a["name"] for a in e.get("artists", []) if a.get("name")]
                f.tags["title"] = e.get("name") or e.get("title") or ""
                if artists:
                    f.tags["artist"] = ", ".join(artists)
                year = (e.get("releaseDate") or {}).get("isoString", "")[:4]
                if year.isdigit():
                    f.tags["date"] = year
                rel = e.get("relatedEntityUri") or ""
                if rel.startswith("spotify:album:"):
                    aid = rel.split(":")[-1]
                    if aid not in albums:
                        try:
                            albums[aid] = _spotify_embed("album", aid)
                            time.sleep(0.3)
                        except Exception:
                            albums[aid] = {}
                    al = albums[aid]
                    if al.get("name"):
                        f.tags["album"] = al["name"]
                    al_artists = [a["name"] for a in (al.get("artists") or []) if a.get("name")]
                    if al_artists:
                        f.tags["albumartist"] = al_artists[0]
                    for i, t in enumerate((al.get("trackList") or []), 1):
                        if str(t.get("uri", "")).endswith(row["id"]):
                            f.tags["tracknumber"] = str(i)
                f.save()
                images = sorted((e.get("visualIdentity") or {}).get("image") or [], key=lambda i: i.get("maxWidth") or 0)
                if images and not p.with_suffix(".jpg").exists():
                    big = [i for i in images if (i.get("maxWidth") or 0) >= 300] or images
                    req = urllib.request.Request(big[-1]["url"], headers={"User-Agent": "Mozilla/5.0"})
                    with urllib.request.urlopen(req, timeout=20) as r:
                        p.with_suffix(".jpg").write_bytes(r.read())
                tagged += 1
            except Exception:
                continue
    return tagged


def enrich_folder(folder: Path, ffmpeg: str, emit=None) -> dict:
    files = sorted(p for p in Path(folder).rglob("*") if p.is_file() and p.suffix.lower() in AUDIO)
    return enrich_files(files, ffmpeg, emit)


def enrich_files(files: list[Path], ffmpeg: str, emit=None) -> dict:
    import mutagen
    stats = {"songs": len(files), "genre": 0, "lyrics": 0, "cover": 0}
    for n, p in enumerate(files, 1):
        if emit:
            emit({"type": "enrich", "done": n - 1, "total": len(files)})
        try:
            f = mutagen.File(p, easy=True)
            if f is None:
                continue
            if f.tags is None:
                f.add_tags()
            tags = f.tags
            get = lambda k: str(tags.get(k, [""])[0]) if tags.get(k) else ""
            artist, title, album = get("artist"), get("title"), get("album")
            duration = float(getattr(f.info, "length", 0) or 0)
            if not (artist and title):
                continue

            has_pic = _has_picture(p, ffmpeg)
            match = None
            has_pic = has_pic or p.with_suffix(".jpg").exists()
            if not album or not get("genre") or not get("albumartist") or not has_pic:
                match = itunes_match(artist, title, duration, album)
            if match:
                changed = False
                if not album and match.get("collectionName"):
                    tags["album"] = re.sub(r"\s+-\s+(Single|EP)$", "", match["collectionName"]).strip(); changed = True
                if not get("genre") and match.get("primaryGenreName"):
                    tags["genre"] = match["primaryGenreName"]; stats["genre"] += 1; changed = True
                if not get("albumartist"):
                    tags["albumartist"] = match.get("collectionArtistName") or match.get("artistName") or _first_artist(artist)
                    changed = True
                if not get("date") and match.get("releaseDate"):
                    tags["date"] = match["releaseDate"][:4]; changed = True
                if changed:
                    f.save()
                if not has_pic and not p.with_suffix(".jpg").exists() and match.get("artworkUrl100"):
                    art = match["artworkUrl100"].replace("100x100bb", "600x600bb")
                    try:
                        req = urllib.request.Request(art, headers=UA)
                        with urllib.request.urlopen(req, timeout=20) as r:
                            p.with_suffix(".jpg").write_bytes(r.read())
                        stats["cover"] += 1
                    except Exception:
                        pass

            lrc = p.with_suffix(".lrc")
            if not lrc.exists():
                text = lrclib_lyrics(artist, title, album, duration)
                if text:
                    lrc.write_text(text + "\n", encoding="utf-8")
                    stats["lyrics"] += 1
        except Exception:
            continue  # a song we can't enrich still gets uploaded as it is
    if emit:
        emit({"type": "enrich", "done": len(files), "total": len(files)})
    return stats
