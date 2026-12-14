# POTCLIP Server (URL + AI)

Backend untuk menerima tautan video publik, mengunduhnya dengan yt-dlp, mentranskripsikan audio memakai Faster-Whisper CPU, memberi skor kandidat momen, lalu mengekspor MP4 dan SRT memakai FFmpeg.

## Jalankan dengan Docker

```sh
cp .env.example .env
# Ganti POTCLIP_API_KEY dengan token acak panjang
docker build -t potclip-server .
docker run -d --name potclip -p 8080:8080 --env-file .env -v potclip-data:/data potclip-server
```

Tes `GET /health`. Gunakan HTTPS reverse proxy sebelum server dipublikasikan ke internet.

## API

Buat job:

```sh
curl -X POST http://localhost:8080/api/jobs \
  -H "Authorization: Bearer YOUR_KEY" -H "Content-Type: application/json" \
  -d '{"url":"https://example.com/public-video","clip_seconds":30,"max_clips":5,"language":"id"}'
```

Cek progres dengan `GET /api/jobs/{job_id}`, lalu unduh file dari URL `download_url` dan subtitle dari `subtitle_url` yang dikembalikan.

## Batasan yang harus diketahui

- yt-dlp mendukung banyak situs, bukan seluruh website. Video privat, login/DRM, geo-block, dan situs yang mengubah sistemnya bisa gagal.
- Mesin AI awal memakai Whisper untuk transkrip dan pemeringkatan heuristik transparan; ini belum model semantik besar dan tidak menjamin setiap pilihan merupakan highlight terbaik.
- Model `tiny` dipilih agar kebutuhan RAM/CPU lebih ringan. Model dapat diganti melalui `POTCLIP_MODEL`, dengan konsekuensi kebutuhan resource lebih besar.
- Satu worker default untuk membatasi beban. Penyimpanan job saat ini bersifat memori; restart server menghapus status antrean, meskipun file di volume tetap ada.
- Wajib pasang API key dan HTTPS. Jangan membuka endpoint tanpa autentikasi.
- Unduh hanya konten yang berhak diakses dan diproses; backend tidak dirancang untuk melewati DRM atau proteksi akses.
