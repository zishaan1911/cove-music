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
from tv_silence import measure as measure_silence  # noqa: E402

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


def safe_name(text: str) -> str:
    return re.sub(r'[\\/:*?"<>|]+', "_", text).strip()[:150] or "song"


# ---------------------------------------------------------------- main

def _print_event(e: dict) -> None:
    """Default progress output for the command line."""
    kind = e["type"]
    if kind == "status":
        print(e["text"])
    elif kind == "plan":
        if e.get("report"):
            print(f"== {e['total']} songs: {e['new']} new, {e['duplicates']} duplicates (details in the report file)")
        else:
            print(f"== {e['name']}: {e['total']} songs, {e['new']} new, {e['duplicates']} duplicates")
            print("\n".join(e["lines"]))
    elif kind == "backfill":
        print(f"   updated details (genre, year, lyrics...) for {e['count']} songs already in your library")
    elif kind == "progress":
        print(f"\r   uploaded {e['done']}/{e['total']}", end="", flush=True)
    elif kind == "zip_done":
        if e.get("uploaded"):
            print(f"\n   done: {e['before_mb']:.0f} MB of songs uploaded as {e['after_mb']:.0f} MB\n")
        else:
            print()


def upload_sources(sources: list[Path], *, dry_run: bool = False, summary_only: bool = False,
                   bitrate: int = 128, emit=_print_event) -> dict:
    """
    Uploads every zip/folder in `sources`. Progress goes to `emit` as small dicts
    (used by the command line and by the desktop app). Returns overall totals.
    """
    global FFMPEG
    FFMPEG = FFMPEG or find_ffmpeg()
    svc = drive_service()
    state = load_state()
    folder_id = ensure_folder(svc, state)
    share_with_robot(svc, folder_id, state)
    index = load_index(svc, state)
    totals = {"songs": 0, "new": 0, "duplicates": 0, "uploaded": 0, "before_mb": 0.0, "after_mb": 0.0}

    # Same shape the duplicate checker expects: key -> [(duration, label)]
    library: dict[str, list[tuple[float, str]]] = {}
    for s in index["songs"]:
        library.setdefault(song_key(s["artist"], s["title"]), []).append(
            (s.get("duration", 0), f"{s['artist']} - {s['title']} ({s.get('album', '')})"))
    emit({"type": "status", "text": f"Your Drive library has {len(index['songs'])} songs.\n", "library": len(index["songs"])})

    for source in sources:
        source = Path(source)
        with tempfile.TemporaryDirectory(prefix="tv-") as tmp:
            tmp = Path(tmp)
            files = collect(source, tmp / "in")
            tracks = [read_track(p, rel) for p, rel in files]
            by_source = {rel: p for p, rel in files}
            new, skipped = plan(tracks, library)

            lines = [f"   skip  {t.source}\n         {why}" for t, why in skipped]
            lines += [f"   new   {t.source}   [{t.artist} - {t.title}]" for t in new]
            if summary_only:
                report = source.with_name(source.stem + " - TuneVault report.txt")
                report.write_text("\n".join(lines) + "\n", encoding="utf-8")
            emit({"type": "plan", "name": source.name, "total": len(tracks), "new": len(new),
                  "duplicates": len(skipped), "report": summary_only, "lines": [] if summary_only else lines})
            totals["songs"] += len(tracks)
            totals["new"] += len(new)
            totals["duplicates"] += len(skipped)
            if not dry_run and skipped:
                n = backfill(svc, folder_id, source, [t for t, why in skipped if why.startswith("already")], by_source, index)
                if n:
                    save_index(svc, state, folder_id, index)
                    emit({"type": "backfill", "count": n})
            if dry_run or not new:
                emit({"type": "zip_done", "name": source.name, "uploaded": 0})
                continue

            # Fill in what the files are missing (album, genre, cover, lyrics), then re-read their tags.
            try:
                from tv_enrich import enrich_files
                enrich_files([by_source[t.source] for t in new], FFMPEG,
                             emit=lambda e: emit({"type": "details", "name": source.name, "done": e["done"], "total": e["total"]}))
                new = [read_track(by_source[t.source], t.source) for t in new]
            except Exception:
                pass  # songs still upload with what they have

            before = after = 0
            failed = 0
            for n, t in enumerate(new, 1):
              try:
                src = by_source[t.source]
                meta = _album_meta(src)

                # Cover art: embedded picture, else a cover image next to the song. Deduplicated by content.
                art_id = None
                cover = tmp / "cover.jpg"
                if cover.exists():
                    cover.unlink()
                if extract_cover(src, cover) or (song_cover(src) and shutil.copy(song_cover(src), cover)) \
                        or (folder_cover(src) and shutil.copy(folder_cover(src), cover)):
                    digest = hashlib.sha1(cover.read_bytes()).hexdigest()
                    art_id = index["covers"].get(digest)
                    if not art_id:
                        art_id = upload_file(svc, folder_id, cover, f"cover-{digest[:12]}.jpg", "image/jpeg")
                        index["covers"][digest] = art_id

                # Audio: convert unless it's already a small lossy file.
                small_lossy = t.ext in KEEP_AS_IS and 0 < t.bitrate <= (bitrate + 32) * 1000
                if small_lossy:
                    out, mime = src, {".mp3": "audio/mpeg", ".m4a": "audio/mp4", ".aac": "audio/aac"}.get(t.ext, "audio/ogg")
                else:
                    out, mime = tmp / f"song{n}.opus", "audio/ogg"
                    convert(src, out, bitrate)
                before += src.stat().st_size
                after += out.stat().st_size

                ext = ".opus" if out.suffix == ".opus" else t.ext
                fid = upload_file(svc, folder_id, out, safe_name(f"{t.artist} - {t.title}") + ext, mime)
                lyrics_text = find_lyrics(source, t.source, src)
                try:  # silence at the ends, skipped by the players so songs follow on with no break
                    lead, trail = measure_silence(FFMPEG, str(out), t.duration)
                except Exception:
                    lead = trail = 0.0
                index["songs"].append({
                    "id": fid, "title": t.title, "artist": t.artist, "album": t.album or "Unknown album",
                    "albumArtist": meta.get("albumartist", ""), "track": meta.get("track", 0), "disc": meta.get("disc", 0),
                    "duration": round(t.duration, 1), "size": out.stat().st_size, "art": art_id, "mime": mime,
                    "genre": meta.get("genre", ""), "year": meta.get("year", 0), "added": int(time.time()),
                    "langTag": meta.get("language", ""),
                    "lyrics": upload_lyrics(svc, folder_id, lyrics_text, fid) if lyrics_text else None,
                    "lyricsLang": lyrics_language(lyrics_text),
                    "lead": lead, "trail": trail,
                })
                library.setdefault(t.key, []).append((t.duration, "just uploaded"))
                if out != src:
                    out.unlink()
              except SongFailed as ex:
                failed += 1
                emit({"type": "song_failed", "name": source.name, "reason": str(ex), "failed": failed})
              except (OSError, subprocess.SubprocessError) as ex:
                failed += 1
                emit({"type": "song_failed", "name": source.name, "reason": type(ex).__name__, "failed": failed})
              emit({"type": "progress", "name": source.name, "done": n, "total": len(new)})
              if n % 20 == 0:  # save progress so an interrupted run doesn't lose the index
                save_index(svc, state, folder_id, index)
            save_index(svc, state, folder_id, index)
            totals["uploaded"] += len(new) - failed
            totals["failed"] = totals.get("failed", 0) + failed
            totals["before_mb"] += before / 1e6
            totals["after_mb"] += after / 1e6
            emit({"type": "zip_done", "name": source.name, "uploaded": len(new) - failed, "failed": failed,
                  "before_mb": before / 1e6, "after_mb": after / 1e6})
    return totals


def main() -> None:
    ap = argparse.ArgumentParser(description="Upload new songs to TuneVault on Google Drive, skipping duplicates.")
    ap.add_argument("sources", nargs="*", type=Path, help="zip files or folders")
    ap.add_argument("--relabel", action="store_true", help="re-detect song languages in the library (counts only)")
    ap.add_argument("--fix-language", nargs=2, metavar=("FROM", "TO"),
                    help='relabel every song currently detected as FROM to TO, and lock it (e.g. --fix-language Hindi English)')
    ap.add_argument("--silence", action="store_true", help="measure the silence at both ends of songs that haven't been measured")
    ap.add_argument("--dry-run", action="store_true", help="report only, upload nothing")
    ap.add_argument("--summary-only", action="store_true", help="print counts only; song names go to a report file")
    ap.add_argument("--bitrate", type=int, default=128, help="Opus bitrate in kbps (default 128)")
    args = ap.parse_args()
    if args.silence:
        return measure_library()
    if args.relabel or args.fix_language:
        svc = drive_service(); state = load_state(); folder_id = ensure_folder(svc, state)
        index = load_index(svc, state)
        if args.fix_language:
            src_lang, dst_lang = args.fix_language
            fixed = 0
            for s in index["songs"]:
                if (s.get("lang") or "Other").lower() == src_lang.lower():
                    s["lang"] = "" if dst_lang.lower() == "other" else dst_lang.title()
                    s["langManual"] = True  # never auto-relabelled again
                    fixed += 1
            print(f"Changed {fixed} songs from {src_lang} to {dst_lang}.")
        else:  # read the lyrics of songs that have them but haven't been checked yet
            todo = [x for x in index["songs"] if x.get("lyrics") and "lyricsLang" not in x]
            print(f"Reading lyrics of {len(todo)} songs...", flush=True)
            for x in todo:
                try:
                    x["lyricsLang"] = lyrics_language(svc.files().get_media(fileId=x["lyrics"]).execute().decode("utf-8", "replace"))
                except Exception:
                    pass
        save_index(svc, state, folder_id, index)
        counts: dict[str, int] = {}
        for s in index["songs"]:
            counts[s.get("lang") or "Other"] = counts.get(s.get("lang") or "Other", 0) + 1
        print("Languages in your library:", ", ".join(f"{k} {v}" for k, v in sorted(counts.items(), key=lambda x: -x[1])))
        return
    if not args.sources:
        ap.error("give at least one zip or folder")
    upload_sources(args.sources, dry_run=args.dry_run, summary_only=args.summary_only, bitrate=args.bitrate)


def measure_library() -> None:
    """Measures every song not measured yet, reading only the ends of each file from Drive. Results are kept in
    silence.json as it goes (safe to stop and run again), then written into the library in one quick save."""
    import threading
    from concurrent.futures import ThreadPoolExecutor
    global FFMPEG
    FFMPEG = FFMPEG or find_ffmpeg()
    svc = drive_service(); state = load_state()
    creds = svc._http.credentials
    lock = threading.Lock()
    cache_file = HOME / "silence.json"
    done = json.loads(cache_file.read_text()) if cache_file.exists() else {}
    index = load_index(svc, state)
    todo = [s for s in index["songs"] if "trail" not in s and s["id"] not in done and s.get("duration")]
    print(f"Measuring {len(todo)} songs ({len(done)} already measured)...", flush=True)
    failed = 0

    def token() -> str:
        with lock:
            if not creds.valid:
                creds.refresh(Request())
            return creds.token

    def one(s: dict) -> None:
        nonlocal failed
        url = f"https://www.googleapis.com/drive/v3/files/{s['id']}?alt=media"
        try:
            r = measure_silence(FFMPEG, url, float(s["duration"]), headers=f"Authorization: Bearer {token()}\r\n")
        except Exception:
            with lock:
                failed += 1
            return
        with lock:
            done[s["id"]] = r
            if len(done) % 25 == 0:
                cache_file.write_text(json.dumps(done))
                print(f"  {len(done)} measured", flush=True)

    with ThreadPoolExecutor(6) as pool:
        list(pool.map(one, todo))
    cache_file.write_text(json.dumps(done))
    # Re-read the library just before saving, so songs added meanwhile aren't lost.
    svc = drive_service(); index = load_index(svc, state)
    n = 0
    for s in index["songs"]:
        if s["id"] in done and "trail" not in s:
            s["lead"], s["trail"] = done[s["id"]]; n += 1
    save_index(svc, state, ensure_folder(svc, state), index)
    songs = index["songs"]
    trimmed = sum(1 for s in songs if s.get("lead") or s.get("trail"))
    secs = sum((s.get("lead") or 0) + (s.get("trail") or 0) for s in songs)
    print(f"Saved {n} songs. {trimmed} of {len(songs)} have silence to skip ({secs / 60:.0f} minutes in all). Couldn't read: {failed}.")


def _album_meta(path: Path) -> dict:
    """Album artist, track/disc numbers, genre and year from tags."""
    import mutagen
    out = {}
    try:
        f = mutagen.File(path, easy=True)
        tags = f.tags if f is not None else None
        if tags:
            def first(k):
                v = tags.get(k)
                return str(v[0]) if v else ""
            out["albumartist"] = first("albumartist")
            for k, name in (("tracknumber", "track"), ("discnumber", "disc")):
                m = re.match(r"\d+", first(k))
                out[name] = int(m.group()) if m else 0
            out["genre"] = first("genre").split(";")[0].split("/")[0].strip()
            out["language"] = first("language")
            m = re.search(r"\d{4}", first("date") or first("originaldate"))
            out["year"] = int(m.group()) if m else 0
    except Exception:
        pass
    return out


def embedded_lyrics(path: Path) -> str:
    """Lyrics stored inside the audio file (MP3 USLT/SYLT, FLAC/Ogg LYRICS, M4A ©lyr)."""
    import mutagen
    try:
        f = mutagen.File(path)
        if f is None or not f.tags:
            return ""
        tags = f.tags
        if hasattr(tags, "getall"):  # ID3 (MP3)
            for frame in tags.getall("SYLT"):
                lines = [f"[{ms // 60000:02d}:{ms // 1000 % 60:02d}.{ms % 1000 // 10:02d}]{text}" for text, ms in frame.text]
                if lines:
                    return "\n".join(lines)
            for frame in tags.getall("USLT"):
                if str(frame.text).strip():
                    return str(frame.text)
            return ""
        for key in ("lyrics", "LYRICS", "unsyncedlyrics", "UNSYNCEDLYRICS", "\xa9lyr"):
            v = tags.get(key)
            if v:
                return str(v[0] if isinstance(v, list) else v)
    except Exception:
        pass
    return ""


def sidecar_lyrics(source: Path, rel: str) -> str:
    """A .lrc (or .txt) file with the same name as the song, next to it in the zip/folder."""
    stem = rel.rsplit(".", 1)[0]
    candidates = [stem + ".lrc", stem + ".LRC", stem + ".txt"]
    try:
        if source.is_file():
            with zipfile.ZipFile(source) as z:
                names = set(z.namelist())
                for c in candidates:
                    if c in names:
                        return z.read(c).decode("utf-8", errors="replace")
        else:
            for c in candidates:
                p = source / c
                if p.exists():
                    return p.read_text(encoding="utf-8", errors="replace")
    except Exception:
        pass
    return ""


def find_lyrics(source: Path, rel: str, audio: Path) -> str:
    found = audio.with_suffix(".lrc")  # saved next to the song by tv_enrich
    text = found.read_text(encoding="utf-8", errors="replace") if found.exists() else ""
    return (sidecar_lyrics(source, rel) or embedded_lyrics(audio) or text).strip()


def upload_lyrics(svc, folder_id: str, text: str, song_file_id: str) -> str:
    data = MediaIoBaseUpload(io.BytesIO(text.encode("utf-8")), mimetype="text/plain", resumable=False)
    return svc.files().create(body={"name": f"lyrics-{song_file_id}.lrc", "parents": [folder_id]},
                              media_body=data, fields="id").execute(num_retries=5)["id"]


def backfill(svc, folder_id: str, source: Path, tracks: list[Track], by_source: dict, index: dict) -> int:
    """Fills in details (genre, year, date, lyrics...) for songs already in Drive, without re-uploading them."""
    by_key: dict[str, list[dict]] = {}
    for s in index["songs"]:
        by_key.setdefault(song_key(s["artist"], s["title"]), []).append(s)
    updated = 0
    now = int(time.time())
    for t in tracks:
        match = next((s for s in by_key.get(t.key, [])
                      if not s.get("duration") or not t.duration or abs(s["duration"] - t.duration) <= 3), None)
        if not match:
            continue
        changed = False
        meta = _album_meta(by_source[t.source])
        for field, value in (("genre", meta.get("genre")), ("year", meta.get("year")),
                             ("albumArtist", meta.get("albumartist")), ("track", meta.get("track")),
                             ("disc", meta.get("disc"))):
            if value and not match.get(field):
                match[field] = value
                changed = True
        if not match.get("added"):
            match["added"] = now
            changed = True
        if not match.get("lyrics"):
            text = find_lyrics(source, t.source, by_source[t.source])
            if text:
                match["lyrics"] = upload_lyrics(svc, folder_id, text, match["id"])
                match["lyricsLang"] = lyrics_language(text)
                changed = True
        updated += changed
    return updated


if __name__ == "__main__":
    main()
