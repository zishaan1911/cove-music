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

