import ipaddress
import json
import os
import queue
import secrets
import socket
import threading
import time
import uuid
from pathlib import Path
from urllib.parse import urlparse
from typing import Literal

from fastapi import FastAPI, Header, HTTPException
from fastapi.responses import FileResponse
from pydantic import BaseModel, Field

from pipeline import process_job

APP = FastAPI(title="POTCLIP Server", version="0.2.0")
app = APP  # Render's Docker command uses uvicorn main:app.
ROOT = Path(os.getenv("POTCLIP_OUTPUT_DIR", "/data")).resolve()
ROOT.mkdir(parents=True, exist_ok=True)
DB_PATH = ROOT / "jobs.json"
API_KEY = os.getenv("POTCLIP_API_KEY", "").strip()
QUEUE: queue.Queue[str] = queue.Queue()
JOBS: dict[str, dict] = json.loads(DB_PATH.read_text(encoding="utf-8")) if DB_PATH.exists() else {}
LOCK = threading.RLock()

for job in JOBS.values():
    if job.get("status") not in ("completed", "failed"):
        job.update(status="failed", message="Server dimulai ulang; pekerjaan perlu dijalankan kembali.")
if DB_PATH.exists():
    DB_PATH.write_text(json.dumps(JOBS, ensure_ascii=False), encoding="utf-8")


class JobRequest(BaseModel):
    url: str
    clip_seconds: Literal[30, 45, 60, 90] = 45
    max_clips: int = Field(default=5, ge=1, le=5)
    language: str = "id"


def save_jobs():
    temp = DB_PATH.with_suffix(".tmp")
    temp.write_text(json.dumps(JOBS, ensure_ascii=False), encoding="utf-8")
    temp.replace(DB_PATH)


def require_key(authorization: str | None):
    if not API_KEY:
        raise HTTPException(503, "Server belum dikonfigurasi: atur POTCLIP_API_KEY.")
    if not secrets.compare_digest(authorization or "", f"Bearer {API_KEY}"):
        raise HTTPException(401, "API key tidak valid.")


def safe_url(value: str):
    parsed = urlparse(value.strip())
    if parsed.scheme not in ("http", "https") or not parsed.hostname or parsed.username or parsed.password:
        raise ValueError("Hanya URL publik HTTP/HTTPS yang valid yang didukung.")
    host = parsed.hostname.rstrip(".").lower()
    if host == "localhost" or host.endswith((".localhost", ".local", ".internal")):
        raise ValueError("Alamat lokal atau internal tidak diizinkan.")
    try:
        addresses = {ipaddress.ip_address(host)}
    except ValueError:
        try:
            addresses = {ipaddress.ip_address(item[4][0]) for item in socket.getaddrinfo(host, None)}
        except (OSError, ValueError):
            raise ValueError("Domain tidak dapat ditemukan.")
    if not addresses or any(not address.is_global for address in addresses):
        raise ValueError("Alamat IP privat atau khusus tidak diizinkan.")
    return value.strip()


def update(job_id: str, **values):
    with LOCK:
        if job_id in JOBS:
            JOBS[job_id].update(values)
            save_jobs()


def worker():
    while True:
        job_id = QUEUE.get()
        try:
            with LOCK:
                job = JOBS.get(job_id)
                request = dict(job.get("request", {})) if job else None
            if not request:
                continue
            update(job_id, status="processing", message="Memulai pemrosesan video…")
            result = process_job(ROOT / job_id, request, lambda **kw: update(job_id, **kw))
            update(job_id, status="completed", message="Analisis selesai.", **result)
        except Exception as exc:
            update(job_id, status="failed", message=str(exc)[:1800])
        finally:
            QUEUE.task_done()


threading.Thread(target=worker, daemon=True, name="potclip-worker").start()


@APP.get("/health")
def health():
    return {
        "status": "ok",
        "service": "POTCLIP",
        "ai_model": os.getenv("POTCLIP_MODEL", "tiny"),
        "api_key_configured": bool(API_KEY),
    }


@APP.post("/api/jobs")
def create_job(body: JobRequest, authorization: str | None = Header(default=None)):
    require_key(authorization)
    try:
        url = safe_url(body.url)
    except ValueError as exc:
        raise HTTPException(400, str(exc))
    if body.language not in ("id", "en", "auto"):
        raise HTTPException(400, "Bahasa yang didukung: id, en, atau auto.")
    job_id = uuid.uuid4().hex[:12]
    request = body.model_dump()
    request["url"] = url
    job = {
        "job_id": job_id,
        "status": "queued",
        "message": "Antrean dibuat.",
        "clips": [],
        "request": request,
        "created_at": time.time(),
    }
    with LOCK:
        JOBS[job_id] = job
        save_jobs()
    QUEUE.put(job_id)
    return {"job_id": job_id, "status": "queued"}


@APP.get("/api/jobs/{job_id}")
def get_job(job_id: str, authorization: str | None = Header(default=None)):
    require_key(authorization)
    with LOCK:
        job = JOBS.get(job_id)
        if not job:
            raise HTTPException(404, "Job tidak ditemukan.")
        result = dict(job)
        result.pop("request", None)
        return result


@APP.get("/api/jobs/{job_id}/files/{filename}")
def get_file(job_id: str, filename: str, authorization: str | None = Header(default=None)):
    require_key(authorization)
    if not (filename.startswith("clip_") and filename.endswith((".mp4", ".srt")) and "/" not in filename and "\\" not in filename):
        raise HTTPException(404, "File tidak ditemukan.")
    with LOCK:
        job = JOBS.get(job_id)
        if not job or job.get("status") != "completed":
            raise HTTPException(404, "File tidak ditemukan.")
        allowed = {clip.get("name") for clip in job.get("clips", [])} | {clip.get("subtitle") for clip in job.get("clips", [])}
        if filename not in allowed:
            raise HTTPException(404, "File tidak ditemukan.")
    folder = (ROOT / job_id).resolve()
    path = (folder / filename).resolve()
    if path.parent != folder or not path.is_file():
        raise HTTPException(404, "File tidak ditemukan.")
    media_type = "video/mp4" if filename.endswith(".mp4") else "application/x-subrip"
    return FileResponse(path, media_type=media_type, filename=filename)
