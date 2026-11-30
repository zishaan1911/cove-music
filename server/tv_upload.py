"""
TuneVault uploader: sends the songs in a zip (or folder) to your Navidrome server,
skipping any song the server already has.

    python tv_upload.py "D:\\Downloads\\new songs.zip"            upload
    python tv_upload.py "D:\\Downloads\\new songs.zip" --dry-run  only show what would happen
    python tv_upload.py --setup                                   change server / sign-in

A song counts as a duplicate when its artist and title match a song on the server
(ignoring case, accents, "(feat. ...)", "- Remastered" and similar) and its length is
within 3 seconds. Duplicates inside the zip itself are also removed, keeping the
better-quality copy.
"""
from __future__ import annotations

import argparse
import getpass
import hashlib
import json
import os
import re
import secrets
import shutil
import subprocess
import sys
import tempfile
import unicodedata
import urllib.parse
import urllib.request
import zipfile
from dataclasses import dataclass
from pathlib import Path

try:
    import mutagen
except ImportError:
    sys.exit("Missing the 'mutagen' package. Install it with:  python -m pip install --user mutagen")

AUDIO_EXT = {".mp3", ".m4a", ".aac", ".flac", ".ogg", ".oga", ".opus", ".wav", ".wma", ".alac", ".aiff", ".aif"}
LOSSLESS = {".flac", ".wav", ".alac", ".aiff", ".aif"}
DURATION_TOLERANCE = 3.0  # seconds
CONFIG = Path.home() / ".tunevault" / "upload.json"
REMOTE_ROOT = "/srv/music"


# ---------------------------------------------------------------- matching

_FEAT = re.compile(r"[\(\[]\s*(feat\.?|ft\.?|featuring|with)\s[^\)\]]*[\)\]]", re.I)
_FEAT_TAIL = re.compile(r"\s(feat\.?|ft\.?|featuring)\s.*$", re.I)
_EXTRA = re.compile(
    r"[\(\[][^\)\]]*(remaster|version|edit|mono|stereo|explicit|clean|bonus|deluxe|live at|album)[^\)\]]*[\)\]]"
    r"|\s-\s.*(remaster|version|edit|mono|stereo|explicit).*$",
    re.I,
)


def normalize(text: str) -> str:
    """Lowercase, strip accents, featured artists, remaster/version notes and punctuation."""
    t = unicodedata.normalize("NFKD", text or "")
    t = "".join(c for c in t if not unicodedata.combining(c))
    t = _FEAT.sub(" ", t)
    t = _FEAT_TAIL.sub(" ", t)
    t = _EXTRA.sub(" ", t)
    t = t.lower().replace("&", " and ")
    t = re.sub(r"[^\w\s]", " ", t)
    return re.sub(r"\s+", " ", t).strip()


def primary_artist(artist: str) -> str:
    """'A, B & C' / 'A feat. B' -> 'a'. Good enough to match across tagging styles."""
    a = _FEAT_TAIL.sub("", artist or "")
    a = re.split(r"\s*(?:,|;|/| x | & | and )\s*", a, maxsplit=1, flags=re.I)[0]
    return normalize(a)


def song_key(artist: str, title: str) -> str:
    return f"{primary_artist(artist)}|{normalize(title)}"


@dataclass
class Track:
    source: str          # path inside the zip / folder
    artist: str
    title: str
    album: str
    duration: float      # seconds, 0 if unknown
    bitrate: int         # bits per second, 0 if unknown
    size: int
    ext: str

    @property
    def key(self) -> str:
        return song_key(self.artist, self.title)

    @property
    def quality(self) -> tuple:
        return (self.ext in LOSSLESS, self.bitrate, self.size)


def same_length(a: float, b: float) -> bool:
    return a <= 0 or b <= 0 or abs(a - b) <= DURATION_TOLERANCE


# ---------------------------------------------------------------- reading files

def _first(tags, *names) -> str:
    if not tags:
        return ""
    for n in names:
        v = tags.get(n)
        if v:
            return str(v[0] if isinstance(v, list) else v).strip()
    return ""


def read_track(path: Path, source: str) -> Track:
    artist = title = album = ""
    duration = 0.0
    bitrate = 0
    try:
        f = mutagen.File(path, easy=True)
        if f is not None:
            artist = _first(f.tags, "artist", "albumartist")
            title = _first(f.tags, "title")
            album = _first(f.tags, "album")
            if f.info is not None:
                duration = float(getattr(f.info, "length", 0) or 0)
                bitrate = int(getattr(f.info, "bitrate", 0) or 0)
    except Exception:
        pass
    if not title:
        # Fall back to "Artist - Title" / "01 - Title" file names.
        stem = re.sub(r"^\d{1,3}\s*[-._)]?\s*", "", Path(source).stem).replace("_", " ")
        if " - " in stem:
            a, t = stem.split(" - ", 1)
            artist = artist or a
            title = t
        else:
            title = stem
    if not artist:
        parent = Path(source).parent.name
        artist = parent or "Unknown artist"
    return Track(source, artist, title, album, duration, bitrate, path.stat().st_size, path.suffix.lower())


# ---------------------------------------------------------------- server
