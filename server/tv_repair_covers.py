"""
Fixes songs already in the library, in place (no re-upload of audio).

  - songs from a Sunnify download (matched through its saved manifests, --manifests DIR) get their exact
    title, artists, album, year and cover from Spotify
  - other songs with no cover or album get them from their best iTunes match
  - songs whose cover is shared with songs from other albums (usually a zip's folder picture used for
    everything in it) get their own album's artwork, but only when the iTunes album name matches too
  - with --lyrics, songs without lyrics get synced lyrics from LRCLIB

Prints counts only, never song names.   python tv_repair_covers.py [--apply] [--manifests DIR] [--lyrics]
Without --apply it only reports what it would change. A backup of the library list is saved first.
"""
from __future__ import annotations

import argparse
import collections
import hashlib
import json
import re
import sys
import tempfile
import time
import urllib.request
from pathlib import Path

sys.path.insert(0, str(Path(__file__).resolve().parent))
import tv_drive_upload as up  # noqa: E402
from tv_enrich import UA, _norm, _spotify_embed, itunes_match, lrclib_lyrics  # noqa: E402
from tv_upload import song_key  # noqa: E402


def album_matches(a: str, b: str) -> bool:
    a, b = _norm(a or ""), _norm(b or "")
    return bool(a and b) and (a == b or a.startswith(b) or b.startswith(a))


def artist_title_from_file(name: str) -> tuple[str, str]:
    """Same fallback the uploader uses for untagged files named "Artist - Title"."""
    stem = re.sub(r"^\d{1,3}\s*[-._)]?\s*", "", Path(name).stem).replace("_", " ")
    if " - " in stem:
        a, t = stem.split(" - ", 1)
        return a, t
    return "", stem


def load_manifests(folder: str | None) -> dict[str, str]:
    """song key -> Spotify track id, from saved .sunnify-manifest.jsonl files."""
    out = {}
    for m in Path(folder).glob("*.jsonl") if folder else []:
        for line in m.read_text(encoding="utf-8", errors="replace").splitlines():
            try:
                row = json.loads(line)
                a, t = artist_title_from_file(Path(row["file"]).name)
                if a and t:
                    out[song_key(a, t)] = row["id"]
            except (ValueError, KeyError):
                continue
    return out


def main() -> None:
    ap = argparse.ArgumentParser()
    ap.add_argument("--apply", action="store_true", help="actually change the library")
    ap.add_argument("--manifests", help="folder of saved Sunnify manifests")
    ap.add_argument("--lyrics", action="store_true", help="also add lyrics to songs without them")
    args = ap.parse_args()

    svc = up.drive_service()
    state = up.load_state()
    folder_id = up.ensure_folder(svc, state)
    index = up.load_index(svc, state)
    songs = index["songs"]
    spotify_ids = load_manifests(args.manifests)

    albums_per_cover = collections.defaultdict(set)
    for s in songs:
        if s.get("art"):
            albums_per_cover[s["art"]].add((s.get("albumArtist") or s.get("artist"), s.get("album")))
    no_album = lambda s: not s.get("album") or s.get("album") == "Unknown album"
    from_spotify = [s for s in songs if song_key(s.get("artist", ""), s.get("title", "")) in spotify_ids]
    missing = [s for s in songs if (not s.get("art") or no_album(s)) and s not in from_spotify]
    shared = [s for s in songs if s.get("art") and len(albums_per_cover[s["art"]]) > 1 and s not in missing and s not in from_spotify]
    print(f"{len(songs)} songs: {len(from_spotify)} from Sunnify downloads, {len(missing)} without a cover or album, "
          f"{len(shared)} with a cover shared across albums", flush=True)
    if args.apply:  # keep a copy of the library list so this can be undone
        b = up.HOME / "backups"
        b.mkdir(parents=True, exist_ok=True)
        (b / f"library-{time.strftime('%Y%m%d-%H%M%S')}.json").write_text(json.dumps(index, ensure_ascii=False), encoding="utf-8")

    stats = collections.Counter()
    art_for_url: dict[str, str] = {}
    spotify_albums: dict[str, dict] = {}

    def cover_id(url: str, tmp: Path) -> str | None:
        if url in art_for_url:
            return art_for_url[url]
        try:
            with urllib.request.urlopen(urllib.request.Request(url, headers={"User-Agent": "Mozilla/5.0"}), timeout=20) as r:
                data = r.read()
        except Exception:
            stats["cover download failed"] += 1
            return None
        digest = hashlib.sha1(data).hexdigest()
        art_id = index["covers"].get(digest)
        if not art_id:
            f = tmp / "cover.jpg"
            f.write_bytes(data)
            art_id = up.upload_file(svc, folder_id, f, f"cover-{digest[:12]}.jpg", "image/jpeg")
            index["covers"][digest] = art_id
        art_for_url[url] = art_id
        return art_id

    with tempfile.TemporaryDirectory(prefix="tv-covers-") as tmp:
        tmp = Path(tmp)
        total = len(from_spotify) + len(missing) + len(shared)

        # 1. Exact details from Spotify for songs that came from Sunnify.
        for n, s in enumerate(from_spotify, 1):
            try:
                e = _spotify_embed("track", spotify_ids[song_key(s.get("artist", ""), s.get("title", ""))])
                time.sleep(0.3)
            except Exception:
                e = {}
            if not e:
                stats["spotify lookup failed"] += 1
                missing.append(s)
                continue
            artists = [a["name"] for a in e.get("artists", []) if a.get("name")]
            rel = e.get("relatedEntityUri") or ""
            al = {}
            if rel.startswith("spotify:album:"):
                aid = rel.split(":")[-1]
                if aid not in spotify_albums:
                    try:
                        spotify_albums[aid] = _spotify_embed("album", aid)
                        time.sleep(0.3)
                    except Exception:
                        spotify_albums[aid] = {}
                al = spotify_albums[aid]
            images = sorted((e.get("visualIdentity") or {}).get("image") or [], key=lambda i: i.get("maxWidth") or 0)
            if args.apply:
                s["title"] = e.get("name") or s["title"]
                if artists:
                    s["artist"] = ", ".join(artists)
                year = (e.get("releaseDate") or {}).get("isoString", "")[:4]
                if year.isdigit():
                    s["year"] = int(year)
                if al.get("name"):
                    s["album"] = al["name"]
                    al_artists = [a["name"] for a in (al.get("artists") or []) if a.get("name")]
                    s["albumArtist"] = al_artists[0] if al_artists else (artists[0] if artists else "")
                if images:
                    big = [i for i in images if (i.get("maxWidth") or 0) >= 300] or images
                    art = cover_id(big[-1]["url"], tmp)
                    if art:
                        s["art"] = art
            stats["fixed from Spotify"] += 1
            if no_album(s) and not al.get("name"):
                missing.append(s)  # iTunes may still know the album
            if n % 10 == 0:
                print(f"  checked {n}/{total}", flush=True)

        # 2. iTunes for everything else.
        for n, s in enumerate(missing + shared, 1):
            is_missing = not s.get("art") or no_album(s)
            m = itunes_match(s.get("artist", ""), s.get("title", ""), float(s.get("duration") or 0),
                             "" if no_album(s) else s.get("album", ""))
            if not m or not m.get("artworkUrl100"):
                stats["no match"] += 1
                continue
            if args.apply and not s.get("genre") and m.get("primaryGenreName"):
                s["genre"] = m["primaryGenreName"]
            if no_album(s) and m.get("collectionName"):
                if args.apply:
                    s["album"] = re.sub(r"\s+-\s+(Single|EP)$", "", m["collectionName"]).strip()
                    s["albumArtist"] = s.get("albumArtist") or m.get("collectionArtistName") or m.get("artistName") or ""
                    if not s.get("year") and m.get("releaseDate"):
                        s["year"] = int(m["releaseDate"][:4])
                stats["album filled"] += 1
            if s.get("art") and not album_matches(m.get("collectionName", ""), s.get("album", "")):
                stats["kept (album didn't match)"] += 1
                continue
            if args.apply:
                art = cover_id(m["artworkUrl100"].replace("100x100bb", "600x600bb"), tmp)
                if not art:
                    continue
                s["art"] = art
            stats["fixed (was missing)" if is_missing else "fixed (was shared)"] += 1
            if n % 10 == 0:
                print(f"  checked {len(from_spotify) + n}/{total}", flush=True)

    # 3. Lyrics.
    if args.lyrics:
        need = [s for s in songs if not s.get("lyrics")]
        print(f"  looking up lyrics for {len(need)} songs", flush=True)
        for n, s in enumerate(need, 1):
            text = lrclib_lyrics(s.get("artist", ""), s.get("title", ""), "" if no_album(s) else s.get("album", ""),
                                 float(s.get("duration") or 0))
            if text:
                if args.apply:
                    s["lyrics"] = up.upload_lyrics(svc, folder_id, text, s["id"])
                    s["lyricsLang"] = up.lyrics_language(text)
                stats["lyrics added"] += 1
            if n % 25 == 0:
                print(f"  lyrics {n}/{len(need)}", flush=True)
                if args.apply:  # don't lose progress on a long run
                    up.save_index(svc, state, folder_id, index)

    for k, v in sorted(stats.items()):
        print(f"{k}: {v}")
    if args.apply and any(stats.values()):
        up.save_index(svc, state, folder_id, index)
        print("Library updated.")
    elif not args.apply:
        print("Dry run: nothing changed. Run with --apply to fix.")


if __name__ == "__main__":
    main()
