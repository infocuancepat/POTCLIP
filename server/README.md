# POTCLIP Server — KlipAja pipeline

Backend untuk menerima tautan video publik yang didukung yt-dlp, mentranskrip audio dengan Faster-Whisper CPU, memberi skor momen dari transkrip, lalu membuat klip MP4 vertikal 9:16 dengan crop wajah dan subtitle karaoke yang dibakar ke video. File subtitle SRT juga disediakan untuk diunduh terpisah.

## Jalankan dengan Docker

Salin .env.example menjadi .env, ganti POTCLIP_API_KEY dengan token acak panjang, lalu jalankan:

    docker build -t potclip-server .
    docker run -d --name potclip -p 8080:10000 --env-file .env -v potclip-data:/data potclip-server

Tes GET /health. Untuk Render, gunakan Dockerfile di folder server/, pasang persistent disk, set POTCLIP_OUTPUT_DIR ke mount path disk, dan atur POTCLIP_API_KEY sebagai secret.

## API

Buat job dengan POST /api/jobs dan header Authorization: Bearer YOUR_KEY. Body JSON berisi url, clip_seconds (30/45/60/90), max_clips (1–5), dan language (id/en/auto). Cek progres dengan GET /api/jobs/{job_id}, lalu unduh MP4 dan SRT dari download_url dan subtitle_url pada respons. Semua endpoint job dan file memerlukan Bearer API key.

## Konfigurasi

- POTCLIP_API_KEY: wajib diatur; tanpa ini endpoint job menolak permintaan.
- POTCLIP_MODEL: default tiny; model Whisper lebih besar memakai RAM/CPU lebih banyak.
- POTCLIP_OUTPUT_DIR: default /data; gunakan persistent disk.
- POTCLIP_WORKERS: saat ini satu worker proses.
- POTCLIP_MAX_VIDEO_HOURS: batas durasi sumber, default 3 jam.

## Yang dilakukan pipeline

- yt-dlp untuk situs publik yang didukung; bukan semua website.
- Faster-Whisper untuk transkrip dan timestamp kata.
- Pemilihan sorotan memakai heuristik kata kunci, tanda baca, dan kepadatan ucapan. Ini bukan model LLM prediksi viral.
- Crop 9:16 dengan deteksi wajah OpenCV; bila wajah tidak ditemukan, crop tengah.
- FFmpeg menghasilkan MP4 1080×1920 dengan subtitle karaoke ASS yang tertanam; SRT disimpan sebagai file terpisah.
- Fallback pembagian waktu digunakan bila Whisper gagal, sehingga klip tetap dapat dibuat tanpa subtitle.

## Batasan penting

- Video privat, DRM, login, geo-block, atau situs yang tidak didukung yt-dlp dapat gagal.
- Deteksi wajah menentukan posisi crop per klip, belum tracking wajah per frame.
- Antrean satu worker dan status job disimpan dalam JSON pada persistent disk. Restart ketika job sedang berjalan akan menandai job itu gagal; antrean tidak dilanjutkan otomatis.
- Ini pemrosesan CPU. Render free/instance kecil mungkin terlalu lambat atau kehabisan memori saat Whisper/FFmpeg bekerja.
- Persistent disk dan compute plan dapat menimbulkan biaya terpisah dari paket/workspace akun. Periksa harga sebelum menerapkan resource berbayar.
- Gunakan hanya konten yang berhak diakses dan diproses. Backend tidak melewati DRM atau proteksi akses.
