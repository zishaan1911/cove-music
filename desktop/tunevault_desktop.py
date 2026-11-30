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

    def library(self, force: bool = False) -> bytes:
        with self.lock:
            if force or self._index is None or time.time() - self._index_at > 30:
                iid = self.up.load_state().get("index_id")
                if not iid:
                    self._index = b'{"songs": []}'
                else:
                    r = self.session.get(f"{API}/{iid}?alt=media", timeout=60)
                    r.raise_for_status()
                    self._index = r.content
                self._index_at = time.time()
            return self._index

    def open(self, file_id: str, range_header: str | None):
        headers = {"Range": range_header} if range_header else {}
        return self.session.get(f"{API}/{file_id}?alt=media", headers=headers, stream=True, timeout=60)

    def upload(self, sources: list[Path], emit) -> dict:
        return self.up.upload_sources(sources, emit=emit)

    def delete(self, ids: list[str]) -> dict:
        """Removes songs from the library index, then moves their files to the Drive bin.
        Covers still used by other songs are kept. Returns counts only."""
        from googleapiclient.errors import HttpError
        up = self.up
        svc = up.drive_service()
        state = up.load_state()
        folder_id = up.ensure_folder(svc, state)
        index = up.load_index(svc, state)
        want = set(ids)
        gone = [s for s in index["songs"] if s.get("id") in want]
        if not gone:
            return {"removed": 0, "binFailed": 0}
        index["songs"] = [s for s in index["songs"] if s.get("id") not in want]
        still_used = {s.get("art") for s in index["songs"]}
        unused_covers = {s["art"] for s in gone if s.get("art") and s["art"] not in still_used}
        # Forget unused covers too, so uploading the song again brings its cover back.
        index["covers"] = {d: c for d, c in index.get("covers", {}).items() if c not in unused_covers}
        up.save_index(svc, state, folder_id, index)  # first, so the songs leave Cove even if the bin step fails
        files = [s["id"] for s in gone] + [s["lyrics"] for s in gone if s.get("lyrics")] + sorted(unused_covers)
        failed = 0
        for fid in files:
            try:
                svc.files().update(fileId=fid, body={"trashed": True}).execute(num_retries=5)
            except HttpError as e:
                if e.resp.status != 404:
                    failed += 1
        self.library(force=True)
        return {"removed": len(gone), "binFailed": failed}


class DemoSource:
    """Made-up songs (generated tones), for trying the app without a Google account."""

    GENRES = ["Electronic", "Lo-fi", "Rock", "Jazz"]

    def __init__(self):
        self.dir = HOME / "demo"
        self.dir.mkdir(parents=True, exist_ok=True)
        from tv_drive_upload import find_ffmpeg
        ff = find_ffmpeg()
        songs = []
        n = 0
        for a in range(6):
            artist = f"Demo Artist {chr(65 + a)}"
            for b in range(2):
                album = f"Test Album {a * 2 + b + 1}"
                cover = f"cover{a}{b}"
                hue = (a * 60 + b * 25) % 360
                if not (self.dir / cover).exists():
                    subprocess.run([ff, "-nostdin", "-loglevel", "error", "-y", "-f", "lavfi", "-i",
                                    f"gradients=s=400x400:c0=0x{_hsl(hue, .55, .55)}:c1=0x{_hsl(hue + 40, .6, .25)}:d=1",
                                    "-frames:v", "1", "-f", "mjpeg", str(self.dir / cover)], check=True)
                for t in range(4):
                    n += 1
                    sid = f"song{n}"
                    if not (self.dir / sid).exists():
                        freq = 220 + n * 23
                        subprocess.run([ff, "-nostdin", "-loglevel", "error", "-y", "-f", "lavfi", "-i",
                                        f"sine=frequency={freq}:duration=20", "-c:a", "libopus", "-b:a", "48k",
                                        "-f", "ogg", str(self.dir / sid)], check=True)
                    songs.append({"id": sid, "title": f"Test Song {n}", "artist": artist, "album": album,
                                  "track": t + 1, "duration": 20, "art": cover, "genre": self.GENRES[a % 4],
                                  "year": 2020 + a, "added": int(time.time()) - n * 3600, "lang": ["English", "Hindi", "Punjabi"][a % 3],
                                  "lyrics": "lyr1" if n == 1 else None})
        (self.dir / "lyr1").write_text("\n".join(f"[00:{i * 2:02d}.00]Demo lyric line {i + 1}" for i in range(10)), encoding="utf-8")
        self.index = json.dumps({"songs": songs}).encode()

    def library(self, force: bool = False) -> bytes:
        return self.index

    def delete(self, ids: list[str]) -> dict:
        """Demo only: drops the songs from the in-memory list (they come back next launch)."""
        data = json.loads(self.index)
        before = len(data["songs"])
        data["songs"] = [s for s in data["songs"] if s["id"] not in set(ids)]
        self.index = json.dumps(data).encode()
        time.sleep(0.6)
        return {"removed": before - len(data["songs"]), "binFailed": 0}

    def open(self, file_id: str, range_header: str | None):
        return _LocalFile(self.dir / Path(file_id).name, range_header)

    def upload(self, sources, emit):
        emit({"type": "status", "text": "demo", "library": 0})
        for s in sources:
            emit({"type": "plan", "name": Path(s).name, "total": 3, "new": 2, "duplicates": 1, "report": False, "lines": []})
            for i in range(2):
                time.sleep(1)
                emit({"type": "progress", "name": Path(s).name, "done": i + 1, "total": 2})
            emit({"type": "zip_done", "name": Path(s).name, "uploaded": 2, "before_mb": 16, "after_mb": 7})
        return {}


def _hsl(h, s, l) -> str:
    import colorsys
    r, g, b = colorsys.hls_to_rgb((h % 360) / 360, l, s)
    return f"{int(r * 255):02x}{int(g * 255):02x}{int(b * 255):02x}"


class _LocalFile:
    """Mimics the bits of a requests.Response the server uses, for demo files on disk."""

    def __init__(self, path: Path, range_header: str | None):
        self.path = path
        size = path.stat().st_size if path.exists() else 0
        self.status_code = 200 if path.exists() else 404
        start, end = 0, size - 1
        if range_header and range_header.startswith("bytes=") and size:
            a, _, b = range_header[6:].partition("-")
            start = int(a) if a else max(0, size - int(b))
            end = int(b) if a and b else size - 1
            self.status_code = 206
        self.start, self.end, self.size = start, end, size
        kind = "image/jpeg" if path.name.startswith("cover") else "text/plain" if path.name.startswith("lyr") else "audio/ogg"
        self.headers = {"Content-Type": kind, "Content-Length": str(max(0, end - start + 1)), "Accept-Ranges": "bytes"}
        if self.status_code == 206:
            self.headers["Content-Range"] = f"bytes {start}-{end}/{size}"

    def iter_content(self, chunk_size):
        with open(self.path, "rb") as f:
            f.seek(self.start)
            left = self.end - self.start + 1
            while left > 0:
                b = f.read(min(chunk_size, left))
                if not b:
                    break
                left -= len(b)
                yield b

    def close(self):
        pass


# ---------------------------------------------------------------- upload jobs

def friendly_error(ex: Exception) -> str:
    """A short message for the window, with no file paths or song names in it."""
    import socket
    text = str(ex)
    if isinstance(ex, (TimeoutError, socket.timeout)) or "timed out" in text.lower():
        return "Google Drive didn't answer in time. Check your internet and drop the zip again."
    if isinstance(ex, (ConnectionError, OSError)) and ("connect" in text.lower() or "network" in text.lower() or "resolve" in text.lower()):
        return "Couldn't reach Google Drive. Check your internet and drop the zip again."
    if isinstance(ex, zipfile.BadZipFile):
        return "This zip file is damaged or incomplete. Download it again and retry."
    if isinstance(ex, SystemExit):
        return text[:200] or "Upload setup failed."
    return f"Upload failed ({type(ex).__name__}). Try dropping the zip again."


class Jobs:
    """Uploads run one at a time in the background; the window polls their progress."""

    def __init__(self, source):
        self.source = source
        self.items: list[dict] = []
        self.q: queue.Queue = queue.Queue()
        self.index_lock = threading.Lock()  # uploads and deletes both rewrite the library index
        self.incoming = HOME / "incoming"
        self.incoming.mkdir(parents=True, exist_ok=True)
        # Zips left over from last time (the app was closed or got stuck) are picked up again, not thrown away.
        for batch in sorted(self.incoming.iterdir(), key=lambda d: d.stat().st_mtime):
            items = list(batch.iterdir()) if batch.is_dir() else []
            if not items:
                shutil.rmtree(batch, ignore_errors=True) if batch.is_dir() else batch.unlink(missing_ok=True)
                continue
            if all(i.suffix.lower() == ".zip" for i in items):
                for item in items:
                    self.add(item, item.name)
            else:  # a batch of loose song files
                self.add(batch, "Songs")
        threading.Thread(target=self._worker, daemon=True).start()

    @property
    def busy(self) -> bool:
        return any(j["status"] not in ("done", "error") for j in self.items)

    def add(self, path: Path, name: str, on_done=None) -> dict:
        job = {"id": uuid.uuid4().hex[:8], "name": name, "status": "queued", "total": 0, "total_new": 0,
               "duplicates": 0, "done": 0, "uploaded": 0, "before_mb": 0, "after_mb": 0, "path": str(path), "on_done": on_done}
        self.items.append(job)
        self.q.put(job)
        return job

    def public(self) -> list[dict]:
        return [{k: v for k, v in j.items() if k not in ("path", "on_done")} for j in self.items[-20:]]

    def _worker(self):
        while True:
            job = self.q.get()
            job["status"] = "checking"

            def emit(e, job=job):
                t = e["type"]
                if t == "plan":
                    job.update(total=e["total"], total_new=e["new"], duplicates=e["duplicates"],
                               status="uploading" if e["new"] else "checking")
                elif t == "details":
                    job.update(status="details", details_done=e["done"], details_total=e["total"])
                elif t == "progress":
                    job.update(done=e["done"], status="uploading")
                elif t == "song_failed":
                    job.update(failed=e.get("failed", 0))
                elif t == "zip_done":
                    job.update(uploaded=e.get("uploaded", 0), before_mb=e.get("before_mb", 0), after_mb=e.get("after_mb", 0),
                               failed=e.get("failed", 0))
            try:
                with self.index_lock:
                    self.source.upload([Path(job["path"])], emit)
                job["status"] = "done"
                if hasattr(self.source, "library"):
                    self.source.library(force=True)
            except Exception as ex:  # shown in the window; never includes file paths or song names
                job.update(status="error", error=friendly_error(ex))
            finally:
                if job.get("on_done"):
                    try:
                        job["on_done"](job)
                    except Exception:
                        pass
                p = Path(job["path"])
                shutil.rmtree(p, ignore_errors=True) if p.is_dir() else p.unlink(missing_ok=True)
                # Remove the now-empty batch folder too.
                try:
                    if p.parent != self.incoming and not any(p.parent.iterdir()):
                        p.parent.rmdir()
                except OSError:
                    pass


# ---------------------------------------------------------------- song requests -> library

SPOTIFY_URL = __import__("re").compile(r"^https://(open\.spotify\.com/(intl-[a-z-]+/)?(track|album|playlist|artist)/[A-Za-z0-9]{10,40}|spotify\.link/[A-Za-z0-9]{4,40})")


class FetchProblem(Exception):
    """A message that's safe to show as is."""


class Cancelled(Exception):
    """The request was removed or stopped while it was being worked on."""


class YouTubeBlocked(Exception):
    """YouTube asked to confirm we're not a bot; wait a few hours before downloading again."""


def _kill_tree(p: subprocess.Popen):
    """Sunnify is a bundled exe that starts a second copy of itself; stop both."""
    try:
        if os.name == "nt":
            subprocess.run(["taskkill", "/T", "/F", "/PID", str(p.pid)], capture_output=True, timeout=15)
        else:
            p.kill()
    except Exception:
        try:
            p.kill()
        except Exception:
            pass


SUNNIFY_LOG = Path(os.environ.get("LOCALAPPDATA", str(Path.home()))) / "Sunnify" / "logs" / "sunnify.log"
BLOCK_PAUSE = 3 * 3600
YT_COOKIES = HOME / "youtube-cookies.txt"


def find_sunnify() -> str | None:
    for p in (os.environ.get("SUNNIFY"), str(HOME / "bin" / "sunnify.exe"), shutil.which("sunnify"),
              str(Path.home() / "Downloads" / "Sunnify-Windows-CLI.exe")):
        if p and Path(p).is_file():
            return p
    return None


def _sunnify_temp_dirs() -> set:
    tmp = Path(tempfile.gettempdir())
    try:
        return {d for d in tmp.glob("_MEI*") if d.is_dir()}
    except OSError:
        return set()


def owner_requests(method: str, body: dict | None = None) -> dict:
    """Calls the Cove server's requests list with the owner key from ~/.tunevault."""
    import urllib.request
    key_file = HOME / "requests_admin_key.txt"
    if not key_file.exists():
        raise FetchProblem("This computer doesn't have the requests key.")
    req = urllib.request.Request(SYNC_SERVER + "/api/requests", method=method,
                                 data=json.dumps(body).encode() if body is not None else None,
                                 headers={"x-tv-admin": key_file.read_text(encoding="utf-8").strip(), "content-type": "application/json"})
    with urllib.request.urlopen(req, timeout=30) as r:
        return json.loads(r.read() or b"{}")


class Fetcher:
    """Song request -> sunnify download -> genre, lyrics, covers -> upload -> request marked as added.
    One request at a time. Status for the window holds counts only, never song names."""

    AUTO_EVERY = 10 * 60

    def __init__(self, jobs: Jobs, demo: bool):
        self.jobs, self.demo = jobs, demo
        self.items: dict[str, dict] = {}
        self.paused_until = 0.0
        self.cancelled: set[str] = set()
        self.proc: subprocess.Popen | None = None  # the running Sunnify download, so it can be stopped
        self.current = ""
        self.q: queue.Queue = queue.Queue()
        self.dir = HOME / "fetch"
        self.dir.mkdir(parents=True, exist_ok=True)
        self.settings_file = HOME / ("demo" if demo else "") / "desktop_settings.json"  # demo never touches real settings
        try:
            self.settings = json.loads(self.settings_file.read_text(encoding="utf-8"))
        except (OSError, ValueError):
            self.settings = {}
        self.settings.setdefault("autoFetch", False)
        self.settings.setdefault("fetchFailed", {})  # request id -> [attempts, last attempt time]
        threading.Thread(target=self._worker, daemon=True).start()
        threading.Thread(target=self._auto, daemon=True).start()

    def _save(self):
        try:
            self.settings_file.write_text(json.dumps(self.settings), encoding="utf-8")
        except OSError:
            pass

    def set_auto(self, on: bool):
        self.settings["autoFetch"] = bool(on)
        self._save()

    def public(self) -> dict:
        return {"available": self.demo or bool(find_sunnify()), "auto": self.settings["autoFetch"],
                "items": list(self.items.values())}

    def cancel(self, rid: str) -> bool:
        """Stops a request: drops it from the queue, or stops its download and deletes what it fetched.
        (Once its upload has started it's left to finish; the songs can be removed in Manage Songs.)"""
        item = self.items.get(rid)
        if not item or item["status"] in ("done", "error"):
            self.items.pop(rid, None)
            return False
        if item["status"] == "uploading":
            return False
        self.cancelled.add(rid)
        self.items.pop(rid, None)
        if self.current == rid and self.proc and self.proc.poll() is None:
            _kill_tree(self.proc)
        return True

    def drop_removed(self, open_ids: set[str]):
        """Stops work on requests that were deleted (from this app, the web app or another device)."""
        for rid, item in list(self.items.items()):
            if rid not in open_ids and item["status"] not in ("done", "error"):
                self.cancel(rid)

    def add(self, rid: str, url: str, title: str = "") -> bool:
        self.cancelled.discard(rid)
        cur = self.items.get(rid)
        if cur and cur["status"] not in ("done", "error"):
            return False
        self.items[rid] = {"id": rid, "status": "queued", "found": 0, "enriched": 0, "total": 0,
                           "added": 0, "already": 0, "missing": 0, "error": ""}
        self.q.put((self.items[rid], url, title))
        return True

    # -- the pipeline
    def _worker(self):
        while True:
            item, url, title = self.q.get()
            if item["id"] in self.cancelled:
                self._cleanup(item["id"])
                continue
            if not self.demo:  # skip requests deleted while they waited in the queue
                try:
                    open_ids = {r["id"] for r in owner_requests("GET").get("requests", []) if not r.get("done")}
                    if item["id"] not in open_ids:
                        self.cancel(item["id"])
                        self._cleanup(item["id"])
                        continue
                except Exception:
                    pass
            wait = self.paused_until - time.time()
            if wait > 0:
                item.update(status="waiting", error=self._pause_note())
                time.sleep(wait)
            item.update(status="queued", error="")
            self.current = item["id"]
            try:
                self._run(item, url, title)
                if item.pop("blocked", False):
                    raise YouTubeBlocked()
            except Cancelled:
                self._cleanup(item["id"])
            except YouTubeBlocked:
                self.paused_until = time.time() + BLOCK_PAUSE
                item.update(status="waiting", error=self._pause_note())
                self.q.put((item, url, title))  # try again after the pause; not counted as a failure
            except FetchProblem as ex:
                self._fail(item, str(ex))
            except Exception as ex:
                if item["id"] in self.cancelled:
                    self._cleanup(item["id"])
                else:
                    self._fail(item, f"Something went wrong ({type(ex).__name__}). Try again.")
            finally:
                self.current = ""

    def _check(self, item: dict):
        if item["id"] in self.cancelled:
            raise Cancelled()

    def _cleanup(self, rid: str):
        shutil.rmtree(self.dir / rid, ignore_errors=True)
        self.items.pop(rid, None)

    def _pause_note(self) -> str:
        return ("YouTube asked to confirm this computer isn't a bot. Downloads resume at "
                + time.strftime("%H:%M", time.localtime(self.paused_until)) + ".")

    def _fail(self, item: dict, msg: str):
        item.update(status="error", error=msg)
        a = self.settings["fetchFailed"].get(item["id"], [0, 0])
        self.settings["fetchFailed"][item["id"]] = [a[0] + 1, time.time()]
        self._save()
        shutil.rmtree(self.dir / item["id"], ignore_errors=True)

    def _run(self, item: dict, url: str, title: str):
        out = self.dir / item["id"]
        item["status"] = "downloading"
        if self.demo:
            for i in range(3):
                time.sleep(0.8)
                item["found"] = i + 1
            item.update(status="details", total=3)
            for i in range(3):
                time.sleep(0.5)
                item["enriched"] = i + 1
            out.mkdir(parents=True, exist_ok=True)
        else:
            url = self._resolve(url)
            if "/artist/" in url:
                raise FetchProblem("Artist links can't be downloaded. Ask for a song, album or playlist.")
            summary = self._download(url, out, item)
            self._check(item)
            songs = [p for p in out.rglob("*") if p.is_file() and p.suffix.lower() in (".opus", ".mp3", ".m4a", ".ogg", ".flac")]
            if summary.get("blocked"):
                item["blocked"] = True
            if not songs and summary.get("blocked"):
                raise YouTubeBlocked()
            if not songs:
                raise FetchProblem(summary.get("problem") or "None of these songs could be found to download.")
            item.update(status="details", total=len(songs), missing=summary.get("failed", 0))
            import tv_drive_upload as up
            from tv_enrich import enrich_folder, tag_from_spotify
            tag_from_spotify(out)  # Sunnify's Opus files have no tags; take them from Spotify
            def progress(e):
                self._check(item)  # stops here if the request is removed meanwhile
                item.update(enriched=e["done"])
            enrich_folder(out, up.find_ffmpeg(), emit=progress)
        self._check(item)
        item["status"] = "uploading"
        done = threading.Event()
        self.jobs.add(out, title or "Request", on_done=lambda job: (self._uploaded(item, job), done.set()))
        done.wait()  # one request at a time keeps Drive and the index calm

    def _resolve(self, url: str) -> str:
        if "spotify.link/" not in url:
            return url
        import urllib.request
        try:
            req = urllib.request.Request(url, headers={"User-Agent": "Mozilla/5.0"})
            with urllib.request.urlopen(req, timeout=15) as r:
                final = r.geturl()
        except Exception:
            raise FetchProblem("Couldn't open that spotify.link short link.") from None
        if "open.spotify.com/" not in final:
            raise FetchProblem("That short link doesn't lead to a Spotify song, album or playlist.")
        return final.split("?")[0]

    def _download(self, url: str, out: Path, item: dict) -> dict:
        exe = find_sunnify()
        if not exe:
            raise FetchProblem("Sunnify isn't installed. Put Sunnify-Windows-CLI.exe in your Downloads folder.")
        out.mkdir(parents=True, exist_ok=True)
        cmd = [exe, "download", url, "--json", "-o", str(out), "-f", "opus", "-q", "128",
               "--no-track-numbers", "--artist-first", "--no-title-only"]
        if YT_COOKIES.is_file():  # signed-in YouTube cookies get past the "confirm you're not a bot" check
            cmd += ["--cookies", str(YT_COOKIES)]
        flags = getattr(subprocess, "CREATE_NO_WINDOW", 0)
        p = subprocess.Popen(cmd, stdout=subprocess.PIPE, stderr=subprocess.DEVNULL, stdin=subprocess.DEVNULL,
                             text=True, encoding="utf-8", errors="replace", creationflags=flags,
                             env={**os.environ, "PYTHONIOENCODING": "utf-8", "PYTHONUTF8": "1"})
        self.proc = p
        summary: dict = {}
        before = _sunnify_temp_dirs()
        try:
            log_start = SUNNIFY_LOG.stat().st_size
        except OSError:
            log_start = None
        started = time.time()
        for line in p.stdout:
            try:
                e = json.loads(line)
            except ValueError:
                continue
            kind = e.get("event")
            if kind in ("track_done", "track_skipped"):
                item["found"] += 1
            elif kind == "run_summary":
                summary["failed"] = int(e.get("failed") or 0)
            elif kind == "error":
                summary["problem"] = {
                    "invalid_url": "Sunnify couldn't read that link.",
                    "metadata_fetch_failed": "Couldn't get the song list from Spotify. Try again later.",
                    "ffmpeg_missing": "Sunnify can't find ffmpeg. Run \"sunnify doctor\".",
                    "folder_locked": "Another download is using this folder. Try again in a minute.",
                }.get(e.get("code"), "The download failed. Try again later.")
            if time.time() - started > 3 * 3600 or item["id"] in self.cancelled:
                _kill_tree(p)
                break
        p.wait()
        self.proc = None
        # Sunnify unpacks itself into a temp folder each run; remove any it left behind.
        for d in _sunnify_temp_dirs() - before:
            shutil.rmtree(d, ignore_errors=True)
        # Sunnify only logs the reason a song failed; look for YouTube's bot check in what this run added.
        if log_start is not None:
            try:
                with open(SUNNIFY_LOG, "rb") as f:
                    f.seek(log_start if SUNNIFY_LOG.stat().st_size >= log_start else 0)
                    added = f.read().decode("utf-8", errors="replace")
                summary["blocked"] = "confirm you" in added and "bot" in added
            except OSError:
                pass
        return summary

    def _uploaded(self, item: dict, job: dict):
        if job.get("status") == "error":
            item.update(status="error", error=job.get("error") or "The upload failed.")
            return
        added, already = int(job.get("uploaded", 0)), int(job.get("duplicates", 0))
        if item.get("blocked"):  # only part of it downloaded; the rest comes after the pause
            item.update(added=item.get("added", 0) + added)
            return
        item.update(status="done", added=added, already=already, missing=item.get("missing", 0) + int(job.get("failed", 0) or 0))
        self.settings["fetchFailed"].pop(item["id"], None)
        self._save()
        if not self.demo:
            try:
                owner_requests("PATCH", {"id": item["id"], "done": True, "added": added})
            except Exception:
                item["note"] = "Added, but couldn't mark the request as done. Tick it yourself."

    # -- automatic mode: pick up new requests every few minutes
    def _auto(self):
        time.sleep(20)
        while True:
            if self.settings.get("autoFetch") and not self.demo:
                try:
                    self.add_pending()
                except Exception:
                    pass
            time.sleep(self.AUTO_EVERY)

    def add_pending(self, manual: bool = False) -> int:
        """Queues every request that isn't added yet (failed ones retry after a day, at most 3 times)."""
        reqs = owner_requests("GET").get("requests", [])
        self.drop_removed({r["id"] for r in reqs if not r.get("done")})
        n = 0
        for r in reversed(reqs):  # oldest first
            if r.get("done") or r.get("kind") == "artist" or not SPOTIFY_URL.match(r.get("url", "")):
                continue
            tries, last = self.settings["fetchFailed"].get(r["id"], [0, 0])
            if r["id"] in self.items and self.items[r["id"]]["status"] not in ("done", "error"):
                continue
            if not manual and (tries >= 3 or (tries and time.time() - last < 86400)):
                continue
            n += self.add(r["id"], r["url"], r.get("title", ""))
        return n


# ---------------------------------------------------------------- HTTP server

def make_handler(source, jobs: Jobs, state: dict, as_web: bool = False, fetcher: Fetcher | None = None):
    class Handler(BaseHTTPRequestHandler):
        protocol_version = "HTTP/1.1"

        def log_message(self, *a):  # keep quiet
            pass

        def _send(self, code: int, body: bytes = b"", ctype: str = "application/json", extra: dict | None = None):
            self.send_response(code)
            self.send_header("Content-Type", ctype)
            self.send_header("Content-Length", str(len(body)))
            for k, v in (extra or {}).items():
                self.send_header(k, v)
            self.end_headers()
            if self.command != "HEAD":
                self.wfile.write(body)

        def _json(self, obj, code=200):
            self._send(code, json.dumps(obj).encode())

        def do_GET(self):
            url = urlparse(self.path)
            path = unquote(url.path)
            state["last_ping"] = time.time()
            if path == "/api/config":
                cfg = {"mode": "web", "canUpload": False} if as_web else {"mode": "desktop", "canUpload": True}
                # Google only accepts sign-in from the approved port.
                cfg["googleClientId"] = GOOGLE_WEB_CLIENT_ID if self.server.server_address[1] == DEFAULT_PORT else ""
                return self._json(cfg)
            if path.startswith("/api/auth/") or path == "/api/sync":
                return self._relay()
            if path == "/api/requests":
                return self._requests()
            if path == "/api/admin":
                return self._admin()
            if path == "/api/showcase":
                covers = self._covers()
                n = max(1, min(24, int((parse_qs(url.query).get("n") or ["5"])[0] or 5)))
                return self._json({"covers": random.sample(covers, min(n, len(covers)))})
            if path.startswith("/api/cover/"):
                cid = path[len("/api/cover/"):]
                return self._file(cid) if cid in self._covers() else self._send(404, b"")
            if path == "/api/ping":
                return self._json({"ok": True})
            if path == "/api/library":
                try:
                    return self._send(200, source.library(), extra={"Cache-Control": "no-store"})
                except Exception as ex:
                    return self._json({"error": str(ex)}, 502)
            if path == "/api/jobs":
                return self._json(jobs.public())
            if path == "/api/fetch":
                return self._json(fetcher.public() if fetcher else {"available": False, "items": []})
            if path.startswith("/api/file/"):
                return self._file(path[len("/api/file/"):])
            return self._static(path)

        do_HEAD = do_GET

        def _file(self, file_id: str):
            try:
                r = source.open(file_id, self.headers.get("Range"))
            except Exception as ex:
                return self._json({"error": str(ex)}, 502)
            try:
                if r.status_code not in (200, 206):
                    return self._send(r.status_code if r.status_code < 600 else 502, b"")
                self.send_response(r.status_code)
                for h in ("Content-Type", "Content-Length", "Content-Range", "Accept-Ranges"):
                    if r.headers.get(h):
                        self.send_header(h, r.headers[h])
                if not r.headers.get("Accept-Ranges"):
                    self.send_header("Accept-Ranges", "bytes")
                self.send_header("Cache-Control", "private, max-age=86400")  # file ids never change
                self.end_headers()
                if self.command == "HEAD":
                    return
                for chunk in r.iter_content(64 * 1024):
                    self.wfile.write(chunk)
            except (BrokenPipeError, ConnectionResetError, ConnectionAbortedError):
                pass  # the player skipped ahead or the window closed
            finally:
                r.close()

        def _static(self, path: str):
            rel = "index.html" if path in ("/", "") else path.lstrip("/")
            f = (WEB / rel).resolve()
            if WEB.resolve() not in f.parents or not f.is_file():
                return self._send(404, b"not found", "text/plain")
            ctype = mimetypes.guess_type(f.name)[0] or "application/octet-stream"
            self._send(200, f.read_bytes(), ctype, {"Cache-Control": "no-cache"})

        def _requests(self):
            """Song requests. The owner's desktop app reads them with the key in ~/.tunevault (never sent to the page)."""
            if isinstance(source, DemoSource) and self.command == "GET":
                now = int(time.time() * 1000)
                demo = [
                    {"id": "d1", "url": "https://open.spotify.com/track/0000000000000000000001", "kind": "track", "title": "Example Song", "thumb": "", "name": "Sam", "signedIn": True, "at": now - 3_600_000, "done": False},
                    {"id": "d2", "url": "https://open.spotify.com/playlist/0000000000000000000002", "kind": "playlist", "title": "Road Trip Mix", "thumb": "", "name": "Alex", "signedIn": False, "at": now - 86_400_000, "done": True},
                ]
                return self._json({"requests": demo})
            if self.command == "DELETE" and fetcher:
                rid = parse_qs(urlparse(self.path).query).get("id", [""])[0]
                if rid:
                    fetcher.cancel(rid)
            extra = {}
            key_file = HOME / "requests_admin_key.txt"
            if not as_web and self.command != "POST" and key_file.exists():
                extra["x-tv-admin"] = key_file.read_text(encoding="utf-8").strip()
            return self._relay(extra)

        def _covers(self) -> list:
            """Album-cover ids in the library (for the sign-in screen when testing the web app here)."""
            try:
                data = json.loads(source.library())
                return sorted({x["art"] for x in data.get("songs", []) if x.get("art")})
            except Exception:
                return []

        def _admin(self):
            """People & Stats for the owner. Only the owner's desktop app has the key; the web app never does."""
            if isinstance(source, DemoSource) and self.command == "DELETE":
                return self._json({"ok": True})
            if isinstance(source, DemoSource):
                now = int(time.time())
                ids = [f"song{i}" for i in range(1, 10)]
                def hist(n, step):
                    return [[ids[(i * 5) % len(ids)], now - i * step] for i in range(n)]
                people = [
                    {"name": "Sam Example", "email": "sam@example.com", "picture": "", "joined": (now - 40 * 86400) * 1000,
                     "lastActive": (now - 3600) * 1000, "plays": 412, "playsThisWeek": 38, "liked": 27, "playlists": 3, "recent": hist(60, 4000)},
                    {"name": "Alex Example", "email": "alex@example.com", "picture": "", "joined": (now - 12 * 86400) * 1000,
                     "lastActive": (now - 3 * 86400) * 1000, "plays": 96, "playsThisWeek": 4, "liked": 9, "playlists": 1, "recent": hist(30, 20000)},
                    {"name": "Kim Example", "email": "kim@example.com", "picture": "", "joined": (now - 60 * 86400) * 1000,
                     "lastActive": (now - 45 * 86400) * 1000, "plays": 33, "playsThisWeek": 0, "liked": 2, "playlists": 0, "recent": []},
                ]
                daily = {time.strftime("%Y-%m-%d", time.gmtime(now - d * 86400)): (d * 7) % 23 + 2 for d in range(30)}
                anon = [
                    {"device": "w1demo01", "platform": "iPhone/iPad · Safari", "app": "web", "country": "IN", "city": "Example City",
                     "first": (now - 2 * 86400) * 1000, "last": (now - 600) * 1000, "visits": 3},
                    {"device": "a1demo02", "platform": "Android", "app": "Android app", "country": "GB", "city": "",
                     "first": (now - 9 * 86400) * 1000, "last": (now - 5 * 86400) * 1000, "visits": 1},
                ]
                return self._json({"totals": {"users": 3, "notSignedIn": 2, "active7": 2, "active30": 2, "plays": 541},
                                   "users": people, "anonymous": anon, "songPlays": {i: (n * 13) % 40 + 1 for n, i in enumerate(ids)}, "daily": daily})
            key_file = HOME / "requests_admin_key.txt"
            if as_web or not key_file.exists():
                return self._json({"error": "owner only"}, 403)
            return self._relay({"x-tv-admin": key_file.read_text(encoding="utf-8").strip()})

        def _fetch(self):
            """Owner only: download requested songs with Sunnify and add them to the library.
            Body: {"items": [{id, url, title}]} | {"pending": true} | {"auto": true/false}"""
            length = int(self.headers.get("Content-Length", 0) or 0)
            body = self.rfile.read(length) if length else b""
            if not fetcher:
                return self._json({"error": "owner only"}, 403)
            try:
                data = json.loads(body or b"{}")
            except ValueError:
                return self._json({"error": "bad request"}, 400)
            if "auto" in data:
                fetcher.set_auto(bool(data["auto"]))
            if data.get("cancel"):
                fetcher.cancel(str(data["cancel"])[:40])
            queued = 0
            if data.get("pending"):
                try:
                    queued += fetcher.add_pending(manual=True) if not isinstance(source, DemoSource) else 0
                except FetchProblem as ex:
                    return self._json({"error": str(ex)}, 400)
                except Exception:
                    return self._json({"error": "Can't reach the Cove server. Check your connection."}, 502)
            for it in (data.get("items") or [])[:50]:
                url_ = str(it.get("url", ""))
                if SPOTIFY_URL.match(url_) or isinstance(source, DemoSource):
                    queued += fetcher.add(str(it.get("id", ""))[:40] or uuid.uuid4().hex[:16], url_, str(it.get("title", ""))[:120])
            return self._json({**fetcher.public(), "queued": queued})

        def _delete_songs(self):
            """Owner only (the desktop app, never the web mode): delete songs from the library."""
            length = int(self.headers.get("Content-Length", 0) or 0)
            body = self.rfile.read(length) if length else b""
            if as_web:
                return self._json({"error": "owner only"}, 403)
            if jobs.busy:
                return self._json({"error": "Wait for the upload to finish, then try again."}, 409)
            try:
                ids = [str(i) for i in json.loads(body or b"{}").get("ids", [])][:5000]
            except (ValueError, AttributeError):
                return self._json({"error": "bad request"}, 400)
            if not ids:
                return self._json({"removed": 0, "binFailed": 0})
            with jobs.index_lock:
                try:
                    return self._json(source.delete(ids))
                except Exception as ex:  # counts and friendly text only, never song names
                    return self._json({"error": friendly_error(ex)}, 502)

        def _relay(self, extra_headers=None):
            """Passes sign-in and sync requests through to the TuneVault web server."""
            import urllib.error
            import urllib.request
            length = int(self.headers.get("Content-Length", 0) or 0)
            body = self.rfile.read(length) if length else None
            headers = {k: v for k, v in self.headers.items() if k.lower() in ("authorization", "content-type")}
            headers.update(extra_headers or {})
            req = urllib.request.Request(SYNC_SERVER + self.path, data=body, method=self.command, headers=headers)
            try:
                with urllib.request.urlopen(req, timeout=30) as r:
                    return self._send(r.status, r.read(), r.headers.get("Content-Type", "application/json"))
            except urllib.error.HTTPError as e:
                return self._send(e.code, e.read(), e.headers.get("Content-Type", "application/json"))
            except Exception:
                return self._json({"error": "Can't reach the Cove server. Check your connection."}, 502)

        def do_PATCH(self):
            if urlparse(self.path).path == "/api/requests":
                return self._requests()
            self._send(404, b"")

        def do_PUT(self):
            if urlparse(self.path).path == "/api/sync":
                return self._relay()
            self._send(404, b"")

        def do_DELETE(self):
            if urlparse(self.path).path.startswith("/api/auth/"):
                return self._relay()
            if urlparse(self.path).path == "/api/requests":
                return self._requests()
            if urlparse(self.path).path == "/api/admin":
                return self._admin()
            self._send(404, b"")

        def do_POST(self):
            url = urlparse(self.path)
            if url.path.startswith("/api/auth/"):
                return self._relay()
            if url.path == "/api/requests":
                return self._requests()
            if url.path == "/api/songs/delete":
                return self._delete_songs()
            if url.path == "/api/fetch":
                return self._fetch()
            q = {k: v[0] for k, v in parse_qs(url.query).items()}
            if url.path == "/api/upload":
                name = Path(q.get("name", "upload.zip")).name  # never trust paths from the page
                length = int(self.headers.get("Content-Length", 0))
                target_dir = jobs.incoming / (Path(q["batch"]).name if q.get("batch") else uuid.uuid4().hex[:8])
                target_dir.mkdir(parents=True, exist_ok=True)
                target = target_dir / name
                with open(target, "wb") as out:
                    left = length
                    while left > 0:
                        b = self.rfile.read(min(1 << 20, left))
                        if not b:
                            break
                        out.write(b)
                        left -= len(b)
                if not q.get("batch"):
                    jobs.add(target, name)
                return self._json({"ok": True})
            if url.path == "/api/upload/commit":
                d = jobs.incoming / Path(q.get("batch", "")).name
                if not d.is_dir():
                    return self._json({"error": "nothing received"}, 400)
                jobs.add(d, q.get("label", "Songs"))
                return self._json({"ok": True})
            self._send(404, b"")

    return Handler


# ---------------------------------------------------------------- window

def find_edge() -> str | None:
    for base in (os.environ.get("ProgramFiles(x86)"), os.environ.get("ProgramFiles"), os.environ.get("LOCALAPPDATA")):
        if base:
            p = Path(base) / "Microsoft" / "Edge" / "Application" / "msedge.exe"
            if p.exists():
                return str(p)
    return shutil.which("msedge")


def main() -> None:
    ap = argparse.ArgumentParser(description="Cove for Windows")
    ap.add_argument("--demo", action="store_true", help="use made-up test songs")
    ap.add_argument("--port", type=int, default=DEFAULT_PORT)
    ap.add_argument("--no-window", action="store_true", help="only run the local server (for testing)")
    ap.add_argument("--as-web", action="store_true", help="pretend to be the web version (for testing)")
    args = ap.parse_args()

    source = DemoSource() if args.demo else DriveSource()
    jobs = Jobs(source)
    fetcher = None if args.as_web else Fetcher(jobs, demo=args.demo)
    state = {"last_ping": time.time()}
    handler = make_handler(source, jobs, state, args.as_web, fetcher)
    try:
        server = ThreadingHTTPServer(("127.0.0.1", args.port), handler)
    except OSError:
        # Port taken (e.g. TuneVault already open): fall back to any port; sign-in is then unavailable in this window.
        server = ThreadingHTTPServer(("127.0.0.1", 0), handler)
    server.daemon_threads = True
    port = server.server_address[1]
    threading.Thread(target=server.serve_forever, daemon=True).start()
    url = f"http://127.0.0.1:{port}/"
    print(f"Cove running at {url}", flush=True)

    if args.no_window:
        try:
            while True:
                time.sleep(3600)
        except KeyboardInterrupt:
            return

    edge = find_edge()
    profile = HOME / ("edge-demo" if args.demo else "edge-profile")
    if edge:
        subprocess.Popen([edge, f"--app={url}", f"--user-data-dir={profile}", "--window-size=1280,820",
                          "--no-first-run", "--disable-features=msEdgeSidebar"])
    else:
        import webbrowser
        webbrowser.open(url)

    # Stay alive while the window pings us, and until any upload has finished.
    while True:
        time.sleep(5)
        if time.time() - state["last_ping"] > 30 and not jobs.busy:
            break
    server.shutdown()


if __name__ == "__main__":
    main()
