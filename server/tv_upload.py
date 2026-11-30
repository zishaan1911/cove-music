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

def load_config() -> dict:
    if CONFIG.exists():
        return json.loads(CONFIG.read_text())
    return {}


def setup() -> dict:
    print("Set up TuneVault uploads (stored in %s)" % CONFIG)
    cfg = load_config()
    server = input(f"Navidrome address [{cfg.get('server', '')}]: ").strip() or cfg.get("server", "")
    if server and not server.startswith("http"):
        server = "https://" + server
    user = input(f"Navidrome username [{cfg.get('user', '')}]: ").strip() or cfg.get("user", "")
    password = getpass.getpass("Navidrome password (not shown, not saved): ")
    salt = secrets.token_hex(8)
    token = hashlib.md5((password + salt).encode()).hexdigest()
    host = urllib.parse.urlparse(server).hostname
    key = input(f"SSH key file [{cfg.get('ssh_key', str(Path.home() / '.ssh' / 'tunevault_oracle'))}]: ").strip() \
        or cfg.get("ssh_key", str(Path.home() / ".ssh" / "tunevault_oracle"))
    cfg = {"server": server.rstrip("/"), "user": user, "token": token, "salt": salt, "ssh_host": host, "ssh_key": key}
    api(cfg, "ping")  # fails loudly on a wrong password
    CONFIG.parent.mkdir(parents=True, exist_ok=True)
    CONFIG.write_text(json.dumps(cfg, indent=2))
    print("Signed in OK.\n")
    return cfg


def api(cfg: dict, endpoint: str, **params) -> dict:
    q = {"u": cfg["user"], "t": cfg["token"], "s": cfg["salt"], "v": "1.16.1", "c": "tv-upload", "f": "json", **params}
    url = f"{cfg['server']}/rest/{endpoint}?{urllib.parse.urlencode(q)}"
    with urllib.request.urlopen(url, timeout=60) as r:
        body = json.load(r)["subsonic-response"]
    if body.get("status") != "ok":
        msg = body.get("error", {}).get("message", "request failed")
        sys.exit(f"Server said: {msg}  (run with --setup to sign in again)")
    return body


def server_library(cfg: dict) -> dict[str, list[tuple[float, str]]]:
    """key -> [(duration, 'Artist - Title (Album)')] for every song on the server."""
    lib: dict[str, list[tuple[float, str]]] = {}
    offset, page = 0, 500
    while True:
        songs = api(cfg, "search3", query="", artistCount=0, albumCount=0,
                    songCount=page, songOffset=offset).get("searchResult3", {}).get("song", [])
        for s in songs:
            label = f"{s.get('artist', '?')} - {s.get('title', '?')} ({s.get('album', '?')})"
            lib.setdefault(song_key(s.get("artist", ""), s.get("title", "")), []).append(
                (float(s.get("duration", 0) or 0), label))
        if len(songs) < page:
            return lib
        offset += page


# ---------------------------------------------------------------- main flow

def collect(source: Path, workdir: Path) -> list[tuple[Path, str]]:
    """Returns (local file, relative path) for every audio file in a zip or folder."""
    out = []
    if source.is_file() and source.suffix.lower() == ".zip":
        with zipfile.ZipFile(source) as z:
            for info in z.infolist():
                name = info.filename
                if info.is_dir() or "__MACOSX" in name or Path(name).name.startswith("._"):
                    continue
                if Path(name).suffix.lower() in AUDIO_EXT:
                    target = workdir / name
                    target.parent.mkdir(parents=True, exist_ok=True)
                    with z.open(info) as src, open(target, "wb") as dst:
                        shutil.copyfileobj(src, dst)
                    out.append((target, name))
    elif source.is_dir():
        for p in sorted(source.rglob("*")):
            if p.is_file() and p.suffix.lower() in AUDIO_EXT:
                out.append((p, str(p.relative_to(source)).replace("\\", "/")))
    else:
        sys.exit(f"Not a zip or folder: {source}")
    return out


def plan(tracks: list[Track], library: dict) -> tuple[list[Track], list[tuple[Track, str]]]:
    """Splits tracks into (to upload, [(skipped, reason)])."""
    skipped: list[tuple[Track, str]] = []
    best: dict[str, Track] = {}
    for t in tracks:
        hit = next((label for d, label in library.get(t.key, []) if same_length(t.duration, d)), None)
        if hit:
            skipped.append((t, f"already on server: {hit}"))
            continue
        other = best.get(t.key)
        if other and same_length(other.duration, t.duration):
            keep, drop = (t, other) if t.quality > other.quality else (other, t)
            best[t.key] = keep
            skipped.append((drop, f"duplicate inside this upload of {keep.source}"))
        else:
            # Same name but clearly different length (e.g. a live version) is kept.
            best[t.key if not other else f"{t.key}|{t.duration:.0f}"] = t
    return list(best.values()), skipped


def upload(cfg: dict, files: list[tuple[Path, str]], batch: str) -> None:
    staging = Path(tempfile.mkdtemp(prefix="tv-stage-")) / batch
    for local, rel in files:
        dest = staging / rel
        dest.parent.mkdir(parents=True, exist_ok=True)
        shutil.copy2(local, dest)
    ssh = ["-i", cfg["ssh_key"], "-o", "StrictHostKeyChecking=accept-new"]
    target = f"ubuntu@{cfg['ssh_host']}"
    remote_dir = f"{REMOTE_ROOT}/imports"
    subprocess.run(["ssh", *ssh, target, f"mkdir -p '{remote_dir}'"], check=True)
    print(f"Uploading {len(files)} songs ...")
    subprocess.run(["scp", *ssh, "-r", str(staging), f"{target}:{remote_dir}/"], check=True)
    shutil.rmtree(staging.parent, ignore_errors=True)
    api(cfg, "startScan")
    print("Uploaded. The server is scanning; pull down in the app in a minute to see them.")


def main() -> None:
    ap = argparse.ArgumentParser(description="Upload new songs to your TuneVault server, skipping duplicates.")
    ap.add_argument("sources", nargs="*", type=Path, help="zip files or folders")
    ap.add_argument("--dry-run", action="store_true", help="show what would be uploaded, upload nothing")
    ap.add_argument("--setup", action="store_true", help="change server or sign in again")
    ap.add_argument("--offline", action="store_true",
                    help="don't contact the server; only find duplicates inside the zip (implies --dry-run)")
    ap.add_argument("--summary-only", action="store_true",
                    help="print only counts; write song names to a report file next to the zip")
    args = ap.parse_args()

    if args.offline:
        # Only checks for duplicates inside the zip itself; never uploads.
        cfg, library, args.dry_run = {}, {}, True
        print("Offline: checking for duplicates inside the upload only (nothing is uploaded).\n")
    else:
        cfg = setup() if args.setup or not CONFIG.exists() else load_config()
        if not args.sources:
            return
        print("Reading your server's library ...")
        library = server_library(cfg)
        print(f"  {sum(len(v) for v in library.values())} songs on the server\n")

    for source in args.sources:
        with tempfile.TemporaryDirectory(prefix="tv-") as tmp:
            files = collect(source, Path(tmp))
            tracks = [read_track(p, rel) for p, rel in files]
            by_source = {rel: p for p, rel in files}
            new, skipped = plan(tracks, library)

            lines = [f"   skip  {t.source}\n         {why}" for t, why in skipped]
            lines += [f"   new   {t.source}   [{t.artist} - {t.title}]" for t in new]
            if args.summary_only:
                # Song names go to a private report file; the console only shows counts.
                report = source.with_name(source.stem + " - TuneVault report.txt")
                report.write_text("\n".join(lines) + "\n", encoding="utf-8")
                print(f"== {len(tracks)} songs: {len(new)} new, {len(skipped)} duplicates "
                      f"(details in the report file next to the {'zip' if source.is_file() else 'folder'})")
            else:
                print(f"== {source.name}: {len(tracks)} songs, {len(new)} new, {len(skipped)} duplicates")
                print("\n".join(lines))

            if new and not args.dry_run:
                batch = re.sub(r"[^\w.-]+", "_", source.stem)
                upload(cfg, [(by_source[t.source], t.source) for t in new], batch)
                for t in new:  # so a second zip in the same run is checked against this one too
                    library.setdefault(t.key, []).append((t.duration, f"{t.artist} - {t.title} (just uploaded)"))
            print()


if __name__ == "__main__":
    main()
