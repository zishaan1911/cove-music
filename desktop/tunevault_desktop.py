"""
TuneVault for Windows.

Opens the TuneVault player in its own window (Microsoft Edge app mode), streams your songs from the
TuneVault folder in Google Drive, and uploads zips you drop on the window: shrinking them to Opus and
skipping songs you already have. Closes itself when you close the window (after any upload finishes).

    pythonw tunevault_desktop.py            normal use (no console window)
    python  tunevault_desktop.py --demo     made-up test songs, no Google account needed
"""
from __future__ import annotations

import argparse
import json
import mimetypes
import os
import queue
import shutil
import socket
import subprocess
import sys
import tempfile
import threading
import random
import time
import zipfile
import uuid
from http.server import BaseHTTPRequestHandler, ThreadingHTTPServer
from pathlib import Path
from urllib.parse import parse_qs, unquote, urlparse

if os.name == "nt":
    # The app runs without a console, so Windows would flash a console window for every helper it starts
    # (ffmpeg for each song, Sunnify and its downloads). Start all of them hidden. GUI apps like Edge are unaffected.
    _popen_init = subprocess.Popen.__init__

    def _hidden_popen_init(self, *args, **kwargs):
        kwargs["creationflags"] = (kwargs.get("creationflags") or 0) | subprocess.CREATE_NO_WINDOW
        _popen_init(self, *args, **kwargs)

    subprocess.Popen.__init__ = _hidden_popen_init

HERE = Path(__file__).resolve().parent
ROOT = HERE.parent
WEB = ROOT / "web"
HOME = Path.home() / ".tunevault"
sys.path.insert(0, str(ROOT / "server"))

API = "https://www.googleapis.com/drive/v3/files"
# Sign-in and sync live on the TuneVault web server; the desktop app passes those requests through.
SYNC_SERVER = os.environ.get("TUNEVAULT_SERVER", "https://cove-music.vercel.app")
# Public "Sign in with Google" client id (not a secret). Google only allows it on this exact port.
GOOGLE_WEB_CLIENT_ID = "929642697090-vn8tj13ugrh4u4qtj0qbld7uj51hmhcg.apps.googleusercontent.com"
DEFAULT_PORT = 47900
mimetypes.add_type("application/manifest+json", ".json")
mimetypes.add_type("text/javascript", ".js")


# ---------------------------------------------------------------- music sources

class DriveSource:
    """Your real library: the TuneVault folder in Google Drive, read with the uploader's sign-in."""

    def __init__(self):
        import tv_drive_upload as up
        from google.auth.transport.requests import AuthorizedSession
        from google.oauth2.credentials import Credentials
        self.up = up
        up.drive_service()  # signs in (browser) the first time and saves the token
        creds = Credentials.from_authorized_user_file(str(up.TOKEN_FILE), up.SCOPES)
        self.session = AuthorizedSession(creds)
        self.small: dict[str, tuple[bytes, str]] = {}
        self.lock = threading.Lock()
        self._index = None
        self._index_at = 0.0
