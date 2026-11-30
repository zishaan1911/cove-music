"""
Measures the silence at the start and end of a song, so players can skip it and songs follow on with no break.

    lead   seconds of silence before the music starts
    trail  seconds of silence after the music ends

Both are trimmed a little (the players keep a moment of quiet), and 0 when there's nothing worth skipping.
Works on a local file or a URL (only the first and last few seconds are read).
"""
from __future__ import annotations

import re
import subprocess

NOISE = "-50dB"        # quieter than this counts as silence (well below a fade-out you can hear)
HEAD, TAIL = 6, 20     # seconds read from each end


def _detect(ffmpeg: str, src: str, seek: list[str], limit: list[str], min_len: float, headers: str | None) -> tuple[list, list, float]:
    cmd = [ffmpeg, "-hide_banner", *seek, *(["-headers", headers] if headers else []), "-i", src, *limit,
           "-vn", "-af", f"silencedetect=noise={NOISE}:d={min_len}", "-f", "null", "-"]
    err = subprocess.run(cmd, capture_output=True, text=True, errors="replace", timeout=120).stderr
    starts = [float(x) for x in re.findall(r"silence_start: (-?[\d.]+)", err)]
    ends = [float(x) for x in re.findall(r"silence_end: (-?[\d.]+)", err)]
    times = re.findall(r"time=(\d+):(\d+):([\d.]+)", err)
    length = (int(times[-1][0]) * 3600 + int(times[-1][1]) * 60 + float(times[-1][2])) if times else 0.0
    if not times and "Output" not in err:
        raise RuntimeError("could not read audio")
    return starts, ends, length


def measure(ffmpeg: str, src: str, duration: float, headers: str | None = None) -> tuple[float, float]:
    lead = trail = 0.0
    starts, ends, _ = _detect(ffmpeg, src, [], ["-t", str(HEAD)], 0.1, headers)
    if starts and starts[0] <= 0.05:
        lead = ends[0] if ends else 0.0  # the whole first few seconds silent: leave it (could be a quiet intro)
    if duration > TAIL + 5:
        starts, ends, length = _detect(ffmpeg, src, ["-sseof", f"-{TAIL}"], [], 0.3, headers)
        # silence running into the very end of the file
        if starts and length and (len(ends) < len(starts) or ends[-1] >= length - 0.1) and starts[-1] > 0.5:
            trail = length - starts[-1]
    lead = round(max(0.0, lead - 0.05), 2) if lead >= 0.15 else 0.0
    trail = round(max(0.0, trail - 0.15), 2) if trail >= 0.4 else 0.0
    if lead + trail > duration * 0.5:  # mostly silent: something's off, leave it alone
        return 0.0, 0.0
    return lead, trail
