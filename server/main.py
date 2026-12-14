import os
import re
import uuid
import shutil
import threading
import subprocess
from pathlib import Path
from urllib.parse import urlparse
from concurrent.futures import ThreadPoolExecutor

from fastapi import FastAPI, Header, HTTPException
from fastapi.responses import FileResponse
from pydantic import BaseModel, HttpUrl, Field

APP = FastAPI(title="POTCLIP Server", version="0.1.0")
ROOT = Path(os.getenv("POTCLIP_OUTPUT_DIR", "/data")).resolve()
ROOT.mkdir(parents=True, exist_ok=True)
API_KEY = os.getenv("POTCLIP_API_KEY", "").strip()
MODEL_NAME = os.getenv("POTCLIP_MODEL", "tiny")
MAX_VIDEO_HOURS = float(os.getenv("POTCLIP_MAX_VIDEO_HOURS", "3"))
POOL = ThreadPoolExecutor(max_workers=max(1, int(os.getenv("POTCLIP_WORKERS", "1"))))
JOBS = {}
LOCK = threading.Lock()


class JobRequest(BaseModel):
    url: HttpUrl
    clip_seconds: int = Field(default=30, ge=15, le=180)
    max_clips: int = Field(default=5, ge=1, le=20)
    language: str = "id"


def require_key(authorization: str | None):
    if not API_KEY:
        raise HTTPException(503, "Server belum dikonfigurasi: atur POTCLIP_API_KEY.")
    if authorization != f"Bearer {API_KEY}":
        raise HTTPException(401, "API key tidak valid.")


def safe_url(url: str):
    parsed = urlparse(url)
    if parsed.scheme not in ("http", "https") or not parsed.hostname:
        raise ValueError("Hanya tautan HTTP/HTTPS yang didukung.")
    host = parsed.hostname.lower()
    if host in ("localhost", "127.0.0.1", "::1") or host.endswith(".local"):
        raise ValueError("Alamat lokal tidak diizinkan.")
    return url


def run(cmd):
    result = subprocess.run(cmd, stdout=subprocess.PIPE, stderr=subprocess.PIPE, text=True)
    if result.returncode:
        raise RuntimeError((result.stderr or "Perintah media gagal")[-1800:])


def download_video(url: str, folder: Path) -> Path:
    from yt_dlp import YoutubeDL
    opts = {
        "outtmpl": str(folder / "source.%(ext)s"),
        "format": "bv*+ba/b",
        "merge_output_format": "mp4",
        "noplaylist": True,
        "restrictfilenames": True,
        "max_filesize": 4 * 1024 * 1024 * 1024,
        "socket_timeout": 30,
        "retries": 2,
        "quiet": True,
        "no_warnings": True,
    }
    with YoutubeDL(opts) as ydl:
        info = ydl.extract_info(url, download=True)
        duration = float(info.get("duration") or 0)
        if duration <= 0 or duration > MAX_VIDEO_HOURS * 3600:
            raise ValueError(f"Durasi video tidak valid atau melebihi batas {MAX_VIDEO_HOURS:g} jam.")
        candidate = Path(ydl.prepare_filename(info))
        if candidate.exists():
            return candidate
        mp4 = candidate.with_suffix(".mp4")
        if mp4.exists():
            return mp4
        matches = [p for p in folder.glob("source.*") if p.is_file()]
        if not matches:
            raise RuntimeError("Video berhasil dikenali tetapi file hasil unduhan tidak ditemukan.")
        return matches[0]


def analyze_and_clip(job_id: str, request: dict):
    folder = ROOT / job_id
    folder.mkdir(parents=True, exist_ok=True)
    try:
        update(job_id, status="downloading", message="Mengunduh video dari tautan…")
        source = download_video(request["url"], folder)
        update(job_id, status="analyzing", message=f"Menganalisis audio dengan Whisper ({MODEL_NAME})…")
        from faster_whisper import WhisperModel
        model = WhisperModel(MODEL_NAME, device="cpu", compute_type="int8")
        segments, info = model.transcribe(str(source), language=request.get("language") or None, vad_filter=True)
        transcript = []
        for seg in segments:
            text = (seg.text or "").strip()
            if text:
                transcript.append({"start": float(seg.start), "end": float(seg.end), "text": text})
        if not transcript:
            raise RuntimeError("Whisper tidak menemukan percakapan yang dapat dianalisis.")

        # Lightweight, transparent ranking heuristic over transcript windows.
        exciting = re.compile(r"(!|\?|wow|gila|serius|ternyata|akhirnya|menang|kalah|berhasil| gagal|jangan|kenapa|bagaimana|rahasia|penting|luar biasa|astaga|anjir|waduh|hebat)", re.I)
        windows = []
        duration = float(subprocess.check_output([
            "ffprobe", "-v", "error", "-show_entries", "format=duration",
            "-of", "default=noprint_wrappers=1:nokey=1", str(source)
        ], text=True).strip())
        length = int(request["clip_seconds"])
        step = max(5, length // 3)
        for start in range(0, max(1, int(duration)), step):
            end = min(duration, start + length)
            if end - start < min(10, length):
                continue
            words = [s for s in transcript if s["end"] >= start and s["start"] <= end]
            joined = " ".join(s["text"] for s in words)
            if not joined.strip():
                continue
            score = min(len(joined.split()), 160) / 20.0
            score += sum(1.5 for s in words if exciting.search(s["text"]))
            score += min(len(words), 12) * 0.15
            windows.append((score, start, end, words))
        windows.sort(key=lambda x: x[0], reverse=True)
        selected = []
        for candidate in windows:
            _, start, end, _ = candidate
            if all(end <= chosen[1] or start >= chosen[2] for chosen in selected):
                selected.append(candidate)
            if len(selected) >= int(request["max_clips"]):
                break
        if not selected:
            selected = [(0, 0, min(duration, length), transcript)]
        selected.sort(key=lambda x: x[1])

        clips = []
        for number, (score, start, end, words) in enumerate(selected, 1):
            out = folder / f"clip_{number:02d}.mp4"
            run(["ffmpeg", "-y", "-ss", f"{start:.3f}", "-i", str(source),
                 "-t", f"{end-start:.3f}", "-map", "0:v:0", "-map", "0:a?",
                 "-c:v", "libx264", "-preset", "veryfast", "-crf", "23",
                 "-c:a", "aac", "-movflags", "+faststart", str(out)])
            srt = folder / f"clip_{number:02d}.srt"
            with srt.open("w", encoding="utf-8") as f:
                for i, seg in enumerate(words, 1):
                    a = max(0, seg["start"] - start)
                    b = max(a + 0.2, min(end-start, seg["end"] - start))
                    f.write(f"{i}\n{stamp(a)} --> {stamp(b)}\n{seg['text']}\n\n")
            clips.append({
                "name": out.name, "subtitle": srt.name,
                "download_url": f"/api/jobs/{job_id}/files/{out.name}",
                "subtitle_url": f"/api/jobs/{job_id}/files/{srt.name}",
                "start_seconds": round(start, 2), "end_seconds": round(end, 2),
                "score": round(score, 2),
                "transcript": " ".join(s["text"] for s in words)[:500]
            })
        update(job_id, status="completed", message="Analisis selesai.", clips=clips,
               transcript=transcript, detected_language=getattr(info, "language", None))
    except Exception as exc:
        update(job_id, status="failed", message=str(exc)[:1800])


def stamp(seconds: float):
    ms = int(seconds * 1000)
    h, ms = divmod(ms, 3600000)
    m, ms = divmod(ms, 60000)
    s, ms = divmod(ms, 1000)
    return f"{h:02}:{m:02}:{s:02},{ms:03}"


def update(job_id: str, **values):
    with LOCK:
        JOBS[job_id].update(values)


@APP.get("/health")
def health():
    return {"status": "ok", "service": "POTCLIP", "ai_model": MODEL_NAME,
            "api_key_configured": bool(API_KEY)}


@APP.post("/api/jobs")
def create_job(body: JobRequest, authorization: str | None = Header(default=None)):
    require_key(authorization)
    try:
        url = safe_url(str(body.url))
    except ValueError as exc:
        raise HTTPException(400, str(exc))
    job_id = uuid.uuid4().hex[:12]
    payload = body.model_dump()
    payload["url"] = url
    with LOCK:
        JOBS[job_id] = {"id": job_id, "status": "queued", "message": "Antrean dibuat.", "clips": []}
    POOL.submit(analyze_and_clip, job_id, payload)
    return {"job_id": job_id, "status": "queued"}


@APP.get("/api/jobs/{job_id}")
def get_job(job_id: str, authorization: str | None = Header(default=None)):
    require_key(authorization)
    with LOCK:
        job = JOBS.get(job_id)
        if not job:
            raise HTTPException(404, "Job tidak ditemukan atau server baru saja dimulai ulang.")
        return job


@APP.get("/api/jobs/{job_id}/files/{filename}")
def get_file(job_id: str, filename: str, authorization: str | None = Header(default=None)):
    require_key(authorization)
    if Path(filename).name != filename:
        raise HTTPException(400, "Nama file tidak valid.")
    path = (ROOT / job_id / filename).resolve()
    if not path.is_relative_to(ROOT / job_id) or not path.is_file():
        raise HTTPException(404, "File tidak ditemukan.")
    media = "video/mp4" if filename.endswith(".mp4") else "application/x-subrip"
    return FileResponse(path, media_type=media, filename=filename)
