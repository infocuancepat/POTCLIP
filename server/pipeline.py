"""KlipAja-derived video pipeline: download, transcribe, rank, vertical crop, karaoke captions."""
import os
import re
import statistics
import subprocess
from pathlib import Path

HOOK = re.compile(
    r"\b(ternyata|rahasia|jangan|penting|gila|kaget|bayangkan|kenapa|bagaimana|cara|tips|salah|"
    r"bohong|fakta|uang|viral|serius|sebenarnya|pertama|kunci|secret|never|why|how|truth|wow|akhirnya|menang|kalah)\b",
    re.I,
)


def run(cmd, cwd=None):
    result = subprocess.run(cmd, cwd=cwd, capture_output=True, text=True)
    if result.returncode:
        raise RuntimeError((result.stderr or result.stdout or "Perintah media gagal")[-1600:])
    return result.stdout


def download(url, out_dir, max_hours=3):
    from yt_dlp import YoutubeDL
    opts = {
        "outtmpl": str(out_dir / "source.%(ext)s"),
        "noplaylist": True,
        "quiet": True,
        "no_warnings": True,
        "format": "bv*[height<=720]+ba/b[height<=720]/b",
        "merge_output_format": "mp4",
        "socket_timeout": 30,
        "retries": 2,
        "max_filesize": 4 * 1024 * 1024 * 1024,
    }
    with YoutubeDL(opts) as ydl:
        info = ydl.extract_info(url, download=False)
        duration = float(info.get("duration") or 0)
        if duration <= 0 or duration > max_hours * 3600:
            raise RuntimeError(f"Durasi video tidak valid atau melebihi batas {max_hours:g} jam.")
        ydl.download([url])
    files = [p for p in out_dir.glob("source.*") if p.is_file() and not p.name.endswith(".part")]
    if not files:
        raise RuntimeError("Video dikenali, tetapi file hasil unduhan tidak ditemukan.")
    return files[0], info.get("title") or "Video"


def transcribe(video, language="id", model_name="tiny"):
    from faster_whisper import WhisperModel
    model = WhisperModel(model_name, device="cpu", compute_type="int8")
    segments, info = model.transcribe(
        str(video), language=None if language == "auto" else language,
        word_timestamps=True, vad_filter=True,
    )
    result = []
    for seg in segments:
        text = (seg.text or "").strip()
        if not text:
            continue
        words = []
        for word in (seg.words or []):
            words.append({"w": (word.word or "").strip(), "s": float(word.start), "e": float(word.end)})
        result.append({"start": float(seg.start), "end": float(seg.end), "text": text, "words": words})
    return result, getattr(info, "language", language)


def pick_highlights(segments, count, seconds):
    candidates = []
    for i, first in enumerate(segments):
        start = first["start"]
        end = start
        words = 0
        score = 0.0
        j = i
        while j < len(segments) and segments[j]["end"] - start <= seconds:
            text = segments[j]["text"]
            end = segments[j]["end"]
            words += len(text.split())
            score += 2 * len(HOOK.findall(text)) + text.count("?") + text.count("!")
            j += 1
        span = end - start
        if span >= seconds * 0.55:
            score += 3 * words / max(span, 1)
            candidates.append((score, start, end))
    chosen = []
    for score, start, end in sorted(candidates, reverse=True):
        if all(end <= item[1] or start >= item[2] for item in chosen):
            chosen.append((score, start, end))
        if len(chosen) >= count:
            break
    return [(start, end, score) for score, start, end in sorted(chosen, key=lambda x: x[1])]


def time_based_picks(video, count, seconds):
    total = float(run(["ffprobe", "-v", "error", "-show_entries", "format=duration", "-of", "csv=p=0", str(video)]).strip())
    if total <= 0:
        raise RuntimeError("Durasi video tidak valid.")
    if total <= seconds:
        return [(0.0, total, 0.0)]
    available = max(1, int(total // seconds))
    n = min(count, available)
    span = total - seconds
    starts = [span / 2] if n == 1 else [span * i / (n - 1) for i in range(n)]
    return [(start, min(start + seconds, total), 0.0) for start in starts]


def probe_size(video):
    raw = run(["ffprobe", "-v", "error", "-select_streams", "v:0", "-show_entries", "stream=width,height", "-of", "csv=s=x:p=0", str(video)])
    width, height = map(int, raw.strip().split("x"))
    return width, height


def crop_box(video, start, end):
    width, height = probe_size(video)
    crop_w = min(width, int(height * 9 / 16) // 2 * 2)
    crop_h = height // 2 * 2
    if crop_w >= width:
        return 0, width // 2 * 2, crop_h
    centers = []
    try:
        import cv2
        cap = cv2.VideoCapture(str(video))
        cascade = cv2.CascadeClassifier(cv2.data.haarcascades + "haarcascade_frontalface_default.xml")
        for i in range(8):
            cap.set(cv2.CAP_PROP_POS_MSEC, (start + (end - start) * i / 8) * 1000)
            ok, frame = cap.read()
            if not ok:
                continue
            faces = cascade.detectMultiScale(cv2.cvtColor(frame, cv2.COLOR_BGR2GRAY), 1.2, 5, minSize=(max(24, height // 12), max(24, height // 12)))
            if len(faces):
                x, _, fw, _ = max(faces, key=lambda f: f[2] * f[3])
                centers.append(x + fw / 2)
        cap.release()
    except Exception:
        pass
    center = statistics.median(centers) if centers else width / 2
    x = int(min(max(center - crop_w / 2, 0), width - crop_w)) // 2 * 2
    return x, crop_w, crop_h


def ass_time(seconds):
    return f"{int(seconds // 3600)}:{int(seconds % 3600 // 60):02d}:{seconds % 60:05.2f}"


def make_ass(segments, start, end, path):
    header = (
        "[Script Info]\nScriptType: v4.00+\nPlayResX: 1080\nPlayResY: 1920\n\n[V4+ Styles]\n"
        "Format: Name,Fontname,Fontsize,PrimaryColour,SecondaryColour,OutlineColour,BackColour,Bold,Italic,"
        "Underline,StrikeOut,ScaleX,ScaleY,Spacing,Angle,BorderStyle,Outline,Shadow,Alignment,MarginL,MarginR,MarginV,Encoding\n"
        "Style: K,Arial,76,&H0000FFFF,&H00FFFFFF,&H00000000,&H80000000,1,0,0,0,100,100,0,0,1,6,2,2,60,60,420,1\n\n"
        "[Events]\nFormat: Layer,Start,End,Style,Name,MarginL,MarginR,MarginV,Effect,Text\n"
    )
    words = [word for seg in segments for word in seg["words"] if word["e"] > start and word["s"] < end]
    lines = []
    for i in range(0, len(words), 4):
        group = words[i:i + 4]
        a = max(group[0]["s"] - start, 0)
        b = min(group[-1]["e"], end) - start
        text = ""
        for k, word in enumerate(group):
            next_start = group[k + 1]["s"] if k + 1 < len(group) else word["e"]
            clean = re.sub(r"[{}\\]", "", word["w"]).upper()
            duration = max(int((next_start - max(word["s"], start)) * 100), 1)
            text += f"{{\\k{duration}}}{clean} "
        lines.append(f"Dialogue: 0,{ass_time(a)},{ass_time(b)},K,,0,0,0,,{text.strip()}")
    Path(path).write_text(header + "\n".join(lines) + "\n", encoding="utf-8")


def make_srt(segments, start, end, path):
    def stamp(value):
        ms = max(0, int(value * 1000))
        h, ms = divmod(ms, 3600000)
        m, ms = divmod(ms, 60000)
        sec, ms = divmod(ms, 1000)
        return f"{h:02}:{m:02}:{sec:02},{ms:03}"
    rows = []
    number = 1
    for seg in segments or []:
        if seg["end"] <= start or seg["start"] >= end:
            continue
        a = max(0, seg["start"] - start)
        b = min(end - start, seg["end"] - start)
        rows.append(f"{number}\n{stamp(a)} --> {stamp(b)}\n{seg['text']}\n")
        number += 1
    Path(path).write_text("\n".join(rows), encoding="utf-8")


def process_job(folder, request, update):
    folder = Path(folder).resolve()
    folder.mkdir(parents=True, exist_ok=True)
    update(status="downloading", message="Mengunduh video dari sumber…")
    video, title = download(request["url"], folder, float(os.getenv("POTCLIP_MAX_VIDEO_HOURS", "3")))
    segments = None
    language = request.get("language", "id")
    try:
        update(status="transcribing", message=f"Mentranskrip suara dengan Whisper {os.getenv('POTCLIP_MODEL', 'tiny')}…")
        segments, language = transcribe(video, request.get("language", "id"), os.getenv("POTCLIP_MODEL", "tiny"))
    except Exception as exc:
        update(message=f"Whisper tidak tersedia; membuat klip fallback tanpa subtitle: {str(exc)[:160]}")
    seconds = int(request["clip_seconds"])
    count = int(request["max_clips"])
    picks = pick_highlights(segments, count, seconds) if segments else []
    if not picks:
        picks = time_based_picks(video, count, seconds)
    if not picks:
        raise RuntimeError("Tidak ada momen yang dapat dipotong.")
    clips = []
    for index, (start, end, score) in enumerate(picks, 1):
        update(status="rendering", message=f"Membuat klip {index}/{len(picks)}…")
        stem = f"clip_{index:02d}"
        ass_path = folder / f"{stem}.ass"
        srt_path = folder / f"{stem}.srt"
        if segments:
            make_ass(segments, start, end, ass_path)
        make_srt(segments, start, end, srt_path)
        x, crop_w, crop_h = crop_box(video, start, end)
        filters = f"crop={crop_w}:{crop_h}:{x}:0,scale=1080:1920"
        if segments:
            filters += f",ass={ass_path.name}"
        output = folder / f"{stem}.mp4"
        run([
            "ffmpeg", "-y", "-ss", f"{start:.3f}", "-i", str(video), "-t", f"{end-start:.3f}",
            "-map", "0:v:0", "-map", "0:a?", "-vf", filters,
            "-c:v", "libx264", "-preset", "veryfast", "-crf", "23",
            "-c:a", "aac", "-b:a", "128k", "-movflags", "+faststart", str(output),
        ], cwd=folder)
        transcript = " ".join(seg["text"] for seg in (segments or []) if seg["end"] > start and seg["start"] < end)
        clips.append({
            "name": output.name, "subtitle": srt_path.name,
            "download_url": f"/api/jobs/{folder.name}/files/{output.name}",
            "subtitle_url": f"/api/jobs/{folder.name}/files/{srt_path.name}",
            "start_seconds": round(start, 2), "end_seconds": round(end, 2),
            "score": round(score, 2), "transcript": transcript[:500],
        })
    video.unlink(missing_ok=True)
    for path in folder.glob("*.ass"):
        path.unlink(missing_ok=True)
    return {"clips": clips, "title": title, "detected_language": language, "transcript_available": bool(segments)}
