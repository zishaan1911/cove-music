"""
TuneVault Google Drive uploader.

Converts the songs in a zip (or folder) to Opus, skips songs already in your library,
and uploads the rest to the "TuneVault" folder in your music Google account.

    python tv_drive_upload.py "D:\\Downloads\\songs.zip"                 upload
    python tv_drive_upload.py "D:\\Downloads\\songs.zip" --dry-run       report only
    python tv_drive_upload.py "...zip" --summary-only                    counts only; names go to a report file
    python tv_drive_upload.py "...zip" --bitrate 96                      smaller files (default 128 kbps)

Files it uses (all in %USERPROFILE%\\.tunevault):
    google_client.json      OAuth client for this tool (from Google Cloud console)
    service_account.json    the app's read-only robot account (only its email is read here)
    google_token.json       your sign-in, created on first run
"""
from __future__ import annotations

import argparse
import hashlib
import io
import json
import re
import shutil
import subprocess
import sys
import tempfile
import time
import zipfile
from pathlib import Path

sys.path.insert(0, str(Path(__file__).resolve().parent))  # load tv_upload.py from this folder, even under python -P
from tv_upload import AUDIO_EXT, Track, collect, plan, read_track, song_key  # shared, tested matching logic
from tv_language import label_all, lyrics_language  # noqa: E402

try:
    from google.auth.transport.requests import Request
    from google.oauth2.credentials import Credentials
    from google_auth_oauthlib.flow import InstalledAppFlow
    from googleapiclient.discovery import build
    from googleapiclient.errors import HttpError
    from googleapiclient.http import MediaFileUpload, MediaIoBaseDownload, MediaIoBaseUpload
except ImportError:
    sys.exit("Missing Google libraries. Install with:\n  python -m pip install --user google-api-python-client google-auth-oauthlib")

HOME = Path.home() / ".tunevault"
CLIENT_FILE = HOME / "google_client.json"
TOKEN_FILE = HOME / "google_token.json"
ROBOT_FILE = HOME / "service_account.json"
STATE_FILE = HOME / "drive.json"
SCOPES = ["https://www.googleapis.com/auth/drive.file"]
FOLDER_NAME = "TuneVault"
INDEX_NAME = "library.json"
KEEP_AS_IS = {".opus", ".ogg", ".mp3", ".m4a", ".aac"}  # lossy files already this small aren't re-encoded


# ---------------------------------------------------------------- ffmpeg

def find_ffmpeg() -> str:
    for name in ("ffmpeg",):
        p = shutil.which(name)
        if p and "Python" not in p:  # skip pip shims that aren't real ffmpeg
            return p
    winget = Path.home() / "AppData/Local/Microsoft/WinGet/Packages"
    hits = sorted(winget.glob("Gyan.FFmpeg*/*/bin/ffmpeg.exe"))
    if hits:
        return str(hits[-1])
    sys.exit("ffmpeg not found. Install it with:  winget install Gyan.FFmpeg")


FFMPEG = None


class SongFailed(Exception):
    """One song couldn't be processed. The message never contains file or song names."""


def convert(src: Path, dst: Path, bitrate: int) -> None:
    try:
        r = subprocess.run(
            [FFMPEG, "-nostdin", "-loglevel", "error", "-y", "-i", str(src),
             "-map", "0:a:0", "-c:a", "libopus", "-b:a", f"{bitrate}k", "-vbr", "on",
             "-map_metadata", "0", str(dst)],
            capture_output=True, timeout=600,
        )
    except subprocess.TimeoutExpired:
        raise SongFailed("conversion took too long") from None
    if r.returncode != 0 or not dst.exists() or dst.stat().st_size == 0:
        raise SongFailed("the audio file couldn't be read (it may be damaged or not really audio)")


def extract_cover(src: Path, dst: Path) -> bool:
    r = subprocess.run(
        [FFMPEG, "-nostdin", "-loglevel", "error", "-y", "-i", str(src), "-an", "-map", "0:v:0?",
         "-frames:v", "1", "-vf", "scale='min(600,iw)':-2", str(dst)],
        capture_output=True,
    )
    return r.returncode == 0 and dst.exists() and dst.stat().st_size > 0


def song_cover(src: Path) -> Path | None:
    """A picture with the same name as the song ("Song.jpg" next to "Song.opus")."""
    for ext in (".jpg", ".jpeg", ".png", ".webp"):
        p = src.with_suffix(ext)
        if p.exists():
            return p
    return None


def folder_cover(src: Path) -> Path | None:
    for name in ("cover", "folder", "front", "album", "artwork"):
        for ext in (".jpg", ".jpeg", ".png", ".webp"):
            p = src.parent / f"{name}{ext}"
            if p.exists():
                return p
    return None


# ---------------------------------------------------------------- Drive

def drive_service():
    if not CLIENT_FILE.exists():
        sys.exit(f"Missing {CLIENT_FILE}. Download the Desktop OAuth client JSON from Google Cloud console.")
    creds = None
    if TOKEN_FILE.exists():
        creds = Credentials.from_authorized_user_file(str(TOKEN_FILE), SCOPES)
    if not creds or not creds.valid:
        if creds and creds.expired and creds.refresh_token:
            try:
                creds.refresh(Request())
            except Exception:
                creds = None
        if not creds or not creds.valid:
            print("A browser window will open: sign in with your MUSIC Google account and click Allow.")
            flow = InstalledAppFlow.from_client_secrets_file(str(CLIENT_FILE), SCOPES)
            creds = flow.run_local_server(port=0, open_browser=True)
        TOKEN_FILE.write_text(creds.to_json())
    # Every Drive call gets a time limit: on a bad connection a request used to hang forever and freeze uploads.
    import google_auth_httplib2
    import httplib2
    http = google_auth_httplib2.AuthorizedHttp(creds, http=httplib2.Http(timeout=90))
    return build("drive", "v3", http=http, cache_discovery=False)

