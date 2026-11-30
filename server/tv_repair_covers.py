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
