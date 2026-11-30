"""
Publishes a new TuneVault version: builds the release APK, uploads it to the TuneVault
folder in Drive, and updates app.json so everyone's app offers the update.

    python tv_publish_app.py --notes "Lyrics and downloads"      build + publish
    python tv_publish_app.py --no-build --notes "..."            publish the last build

Bump versionCode / versionName in app/build.gradle.kts before each publish.
"""
from __future__ import annotations

import argparse
import io
import json
import re
import subprocess
import sys
from pathlib import Path

sys.path.insert(0, str(Path(__file__).resolve().parent))
from tv_drive_upload import drive_service, ensure_folder, load_state, save_state, share_with_robot  # noqa: E402
from googleapiclient.http import MediaFileUpload, MediaIoBaseUpload  # noqa: E402

ROOT = Path(__file__).resolve().parent.parent
GRADLE = ROOT / "app" / "build.gradle.kts"
APK = ROOT / "app" / "build" / "outputs" / "apk" / "release" / "app-release.apk"


def version() -> tuple[int, str]:
    text = GRADLE.read_text(encoding="utf-8")
    code = int(re.search(r"versionCode\s*=\s*(\d+)", text).group(1))
    name = re.search(r'versionName\s*=\s*"([^"]+)"', text).group(1)
    return code, name


def main() -> None:
    ap = argparse.ArgumentParser(description="Publish a TuneVault update to your Drive folder.")
    ap.add_argument("--notes", default="", help="what's new (shown in the update dialog)")
    ap.add_argument("--no-build", action="store_true", help="skip the Gradle release build")
    args = ap.parse_args()

    if not args.no_build:
        print("Building release APK ...")
        r = subprocess.run(f'"{ROOT / "gradlew.bat"}" assembleRelease --console=plain', cwd=ROOT, shell=True,
                           capture_output=True, text=True)
        if r.returncode != 0:
            sys.exit("Build failed:\n" + "\n".join((r.stdout + r.stderr).splitlines()[-25:]))
    if not APK.exists():
        sys.exit(f"No APK at {APK}")
    code, name = version()

    svc = drive_service()
    state = load_state()
    folder = ensure_folder(svc, state)
    share_with_robot(svc, folder, state)

    media = MediaFileUpload(str(APK), mimetype="application/vnd.android.package-archive", resumable=True)
    apk_id = state.get("apk_id")
    if apk_id:
        try:
            svc.files().update(fileId=apk_id, body={"name": "TuneVault.apk"}, media_body=media).execute()
        except Exception:
            apk_id = None
    if not apk_id:
        apk_id = svc.files().create(body={"name": "TuneVault.apk", "parents": [folder]}, media_body=media, fields="id").execute()["id"]
        state["apk_id"] = apk_id

    release = {"versionCode": code, "versionName": name, "apkId": apk_id, "notes": args.notes, "size": APK.stat().st_size}
    body = MediaIoBaseUpload(io.BytesIO(json.dumps(release).encode()), mimetype="application/json", resumable=False)
    meta_id = state.get("app_json_id")
    if meta_id:
        svc.files().update(fileId=meta_id, media_body=body).execute()
    else:
        state["app_json_id"] = svc.files().create(body={"name": "app.json", "parents": [folder]}, media_body=body, fields="id").execute()["id"]
    save_state(state)
    print(f"Published TuneVault {name} (version {code}, {APK.stat().st_size / 1e6:.1f} MB).")
    print("Everyone's app will offer the update next time it opens.")


if __name__ == "__main__":
    main()
