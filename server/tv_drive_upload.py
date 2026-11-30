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


def load_state() -> dict:
    return json.loads(STATE_FILE.read_text()) if STATE_FILE.exists() else {}


def save_state(state: dict) -> None:
    STATE_FILE.write_text(json.dumps(state, indent=2))


def ensure_folder(svc, state: dict) -> str:
    fid = state.get("folder_id")
    if fid:
        try:
            f = svc.files().get(fileId=fid, fields="id,trashed").execute(num_retries=5)
            if not f.get("trashed"):
                return fid
        except HttpError:
            pass
    f = svc.files().create(
        body={"name": FOLDER_NAME, "mimeType": "application/vnd.google-apps.folder"}, fields="id"
    ).execute(num_retries=5)
    state["folder_id"] = f["id"]
    state.pop("index_id", None)
    save_state(state)
    print(f"Created the '{FOLDER_NAME}' folder in your Drive.")
    return f["id"]


def share_with_robot(svc, folder_id: str, state: dict) -> None:
    robot = json.loads(ROBOT_FILE.read_text())["client_email"] if ROBOT_FILE.exists() else None
    if not robot or state.get("shared_with") == robot:
        return
    svc.permissions().create(
        fileId=folder_id, sendNotificationEmail=False,
        body={"type": "user", "role": "reader", "emailAddress": robot},
    ).execute(num_retries=5)
    state["shared_with"] = robot
    save_state(state)
    print("Gave the app read-only access to the TuneVault folder.")


def load_index(svc, state: dict) -> dict:
    iid = state.get("index_id")
    if iid:
        try:
            buf = io.BytesIO()
            dl = MediaIoBaseDownload(buf, svc.files().get_media(fileId=iid))
            done = False
            while not done:
                _, done = dl.next_chunk()
            return json.loads(buf.getvalue().decode("utf-8"))
        except HttpError:
            state.pop("index_id", None)
    return {"version": 1, "songs": [], "covers": {}}


def save_index(svc, state: dict, folder_id: str, index: dict) -> None:
    label_all(index["songs"])  # languages use the whole library as context, so recompute on every save
    index["updated"] = int(time.time())
    data = MediaIoBaseUpload(io.BytesIO(json.dumps(index, ensure_ascii=False).encode("utf-8")),
                             mimetype="application/json", resumable=False)
    iid = state.get("index_id")
    if iid:
        svc.files().update(fileId=iid, media_body=data).execute(num_retries=5)
    else:
        f = svc.files().create(body={"name": INDEX_NAME, "parents": [folder_id]}, media_body=data, fields="id").execute(num_retries=5)
        state["index_id"] = f["id"]
        save_state(state)


def upload_file(svc, folder_id: str, path: Path, name: str, mime: str) -> str:
    media = MediaFileUpload(str(path), mimetype=mime, resumable=True, chunksize=8 * 1024 * 1024)
    for attempt in range(4):
        try:
            f = svc.files().create(body={"name": name, "parents": [folder_id]}, media_body=media, fields="id").execute(num_retries=5)
            return f["id"]
        except HttpError as e:
            if attempt == 3 or e.resp.status not in (429, 500, 502, 503, 504):
                raise
            time.sleep(2 ** attempt * 3)
    raise RuntimeError("upload failed")

