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

