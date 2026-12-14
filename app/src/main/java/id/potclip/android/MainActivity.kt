package id.potclip.android

import android.app.Activity
import android.content.Intent
import android.media.MediaExtractor
import android.media.MediaFormat
import android.media.MediaMuxer
import android.net.Uri
import android.os.Bundle
import android.os.Environment
import android.provider.OpenableColumns
import android.widget.VideoView
import android.widget.MediaController
import android.view.Gravity
import android.view.View
import android.widget.*
import java.io.File
import java.nio.ByteBuffer
import java.net.HttpURLConnection
import java.net.URL
import org.json.JSONObject
import kotlin.concurrent.thread
import kotlin.math.ceil

class MainActivity : Activity() {
    private var sourceUri: Uri? = null
    private var sourceName = ""
    private lateinit var status: TextView
    private lateinit var progress: ProgressBar
    private lateinit var durationPicker: Spinner
    private lateinit var chooseButton: Button
    private lateinit var makeButton: Button
    private lateinit var linkInput: EditText
    private lateinit var serverInput: EditText
    private lateinit var apiKeyInput: EditText
    private lateinit var linkButton: Button
    private val pickVideoRequest = 4101
    private val saveClipRequest = 4102
    private var pendingDownloadFile: File? = null
    private lateinit var gallery: LinearLayout

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        val page = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(24, 30, 24, 28)
            setBackgroundColor(0xFF0D1020.toInt())
        }
        fun text(value: String, size: Float, color: Int = 0xFFF4F6FF.toInt()) =
            TextView(this).apply {
                text = value
                textSize = size
                setTextColor(color)
            }

        page.addView(text("POTCLIP", 30f))
        page.addView(text("Pemotong video lokal • Android", 14f, 0xFF9DAAC4.toInt()))
        page.addView(Space(this), LinearLayout.LayoutParams(1, 26))

        status = text("Pilih video dari HP untuk mulai.", 16f)
        page.addView(status)

        chooseButton = Button(this).apply {
            text = "PILIH VIDEO"
            setOnClickListener { openVideoPicker() }
        }
        page.addView(chooseButton)

        page.addView(Space(this), LinearLayout.LayoutParams(1, 12))
        page.addView(text("Durasi setiap klip", 14f, 0xFFB9C4DA.toInt()))
        durationPicker = Spinner(this).apply {
            adapter = ArrayAdapter(
                this@MainActivity,
                android.R.layout.simple_spinner_dropdown_item,
                listOf("30 detik", "45 detik", "60 detik", "90 detik")
            )
        }
        page.addView(durationPicker)

        makeButton = Button(this).apply {
            text = "BUAT KLIP"
            isEnabled = false
            setOnClickListener { createClips() }
        }
        page.addView(makeButton)

        page.addView(Space(this), LinearLayout.LayoutParams(1, 20))
        page.addView(text("Potong dari tautan website", 17f))
        page.addView(text("Masukkan tautan video publik yang didukung server.", 13f, 0xFF9DAAC4.toInt()))
        linkInput = EditText(this).apply {
            hint = "Tempel tautan video di sini"
            setSingleLine(true)
            setTextColor(0xFFF4F6FF.toInt())
            setHintTextColor(0xFF8190AE.toInt())
        }
        page.addView(linkInput)
        serverInput = EditText(this).apply {
            hint = "Alamat server HTTPS, contoh https://server-kamu"
            setSingleLine(true)
            setTextColor(0xFFF4F6FF.toInt())
            setHintTextColor(0xFF8190AE.toInt())
            inputType = android.text.InputType.TYPE_CLASS_TEXT or android.text.InputType.TYPE_TEXT_VARIATION_URI
        }
        page.addView(serverInput)
        apiKeyInput = EditText(this).apply {
            hint = "API key server"
            setSingleLine(true)
            setTextColor(0xFFF4F6FF.toInt())
            setHintTextColor(0xFF8190AE.toInt())
            inputType = android.text.InputType.TYPE_CLASS_TEXT or android.text.InputType.TYPE_TEXT_VARIATION_PASSWORD
        }
        page.addView(apiKeyInput)
        linkButton = Button(this).apply {
            text = "ANALISIS LINK & BUAT KLIP AI"
            setOnClickListener { createLinkClips() }
        }
        page.addView(linkButton)

        progress = ProgressBar(this, null, android.R.attr.progressBarStyleHorizontal).apply {
            max = 100
            progress = 0
            visibility = View.GONE
        }
        page.addView(progress)

        page.addView(Space(this), LinearLayout.LayoutParams(1, 22))
        page.addView(text("HASIL KLIP", 20f))
        page.addView(text("Putar video langsung di sini, lalu simpan ke HP.", 13f, 0xFF9DAAC4.toInt()))
        page.addView(Button(this).apply {
            text = "SEGARKAN DAFTAR KLIP"
            setOnClickListener { refreshGallery() }
        })
        gallery = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        page.addView(gallery)

        page.addView(Space(this), LinearLayout.LayoutParams(1, 18))
        page.addView(text("Cara kerja saat ini", 17f))
        page.addView(text(
            "• Video diproses langsung di HP; tidak diunggah.\n" +
            "• Klip dibuat berurutan sesuai durasi yang dipilih.\n" +
            "• Pemotongan memakai batas keyframe, sehingga durasi aktual bisa sedikit bergeser.\n" +
            "• Pemilihan momen AI, subtitle otomatis, crop 9:16, dan pelacakan wajah belum aktif pada build awal ini.",
            13f, 0xFF9DAAC4.toInt()
        ))
        page.addView(Space(this), LinearLayout.LayoutParams(1, 18))
        page.addView(text(
            "Hasil tersimpan di folder aplikasi: Android/data/id.potclip.android/files/Movies/POTCLIP",
            12f, 0xFF8190AE.toInt()
        ))

        page.addView(text(
            "AI tautan: Whisper untuk transkrip + pemeringkatan momen awal. Server harus sudah dipasang dan alamat/API key diisi. Situs privat/DRM tidak didukung.",
            12f, 0xFF8190AE.toInt()
        ))
        setContentView(ScrollView(this).apply { addView(page) })
        refreshGallery()
    }


    private fun refreshGallery() {
        if (!::gallery.isInitialized) return
        gallery.removeAllViews()
        val outputDir = File(getExternalFilesDir(Environment.DIRECTORY_MOVIES), "POTCLIP")
        val clips = outputDir.listFiles()
            ?.filter { it.isFile && it.extension.equals("mp4", ignoreCase = true) }
            ?.sortedByDescending { it.lastModified() }
            ?: emptyList()
        if (clips.isEmpty()) {
            gallery.addView(TextView(this).apply {
                text = "Belum ada klip. Buat klip dari video HP atau tautan untuk melihat hasilnya di sini."
                textSize = 14f
                setTextColor(0xFF9DAAC4.toInt())
                setPadding(0, 14, 0, 18)
            })
            return
        }
        gallery.addView(TextView(this).apply {
            text = "Jumlah klip: ${clips.size}"
            textSize = 14f
            setTextColor(0xFFB9C4DA.toInt())
            setPadding(0, 10, 0, 8)
        })
        clips.forEachIndexed { index, file ->
            val card = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                setPadding(12, 12, 12, 16)
                setBackgroundColor(0xFF1A2033.toInt())
            }
            card.addView(TextView(this).apply {
                text = "${index + 1}. ${file.name}  •  ${file.length() / 1_048_576} MB"
                textSize = 13f
                setTextColor(0xFFF4F6FF.toInt())
            })
            val player = VideoView(this)
            player.setVideoPath(file.absolutePath)
            val controller = MediaController(this)
            controller.setAnchorView(player)
            player.setMediaController(controller)
            card.addView(player, LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                (resources.displayMetrics.density * 190).toInt()
            ))
            card.addView(Button(this).apply {
                text = "SIMPAN KLIP KE HP"
                setOnClickListener { saveClipToPhone(file) }
            })
            val cardParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            )
            cardParams.bottomMargin = (resources.displayMetrics.density * 12).toInt()
            gallery.addView(card, cardParams)
        }
    }

    private fun saveClipToPhone(file: File) {
        if (!file.exists()) {
            status.text = "File klip tidak ditemukan."
            refreshGallery()
            return
        }
        pendingDownloadFile = file
        val intent = Intent(Intent.ACTION_CREATE_DOCUMENT).apply {
            addCategory(Intent.CATEGORY_OPENABLE)
            type = "video/mp4"
            putExtra(Intent.EXTRA_TITLE, file.name)
        }
        startActivityForResult(intent, saveClipRequest)
    }

    private fun openVideoPicker() {
        val intent = Intent(Intent.ACTION_OPEN_DOCUMENT).apply {
            addCategory(Intent.CATEGORY_OPENABLE)
            type = "video/*"
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_PERSISTABLE_URI_PERMISSION)
        }
        startActivityForResult(intent, pickVideoRequest)
    }

    @Deprecated("Using activity result callback for broad Android compatibility")
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        super.onActivityResult(requestCode, resultCode, data)
        if (requestCode == saveClipRequest) {
            val targetUri = data?.data
            val sourceFile = pendingDownloadFile
            pendingDownloadFile = null
            if (resultCode == RESULT_OK && targetUri != null && sourceFile != null) {
                thread(name = "potclip-save-worker") {
                    try {
                        contentResolver.openOutputStream(targetUri, "w")?.use { output ->
                            sourceFile.inputStream().use { input -> input.copyTo(output) }
                        } ?: throw IllegalStateException("Lokasi penyimpanan tidak bisa dibuka.")
                        runOnUiThread { status.text = "Berhasil disimpan ke HP: ${sourceFile.name}" }
                    } catch (error: Exception) {
                        runOnUiThread { status.text = "Gagal menyimpan: ${error.message}" }
                    }
                }
            }
            return
        }
        if (requestCode != pickVideoRequest || resultCode != RESULT_OK) return
        val uri = data?.data ?: return
        sourceUri = uri
        try {
            contentResolver.takePersistableUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION)
        } catch (_: Exception) {
            // Some document providers grant only temporary access; copy immediately when processing.
        }
        sourceName = queryDisplayName(uri)
        status.text = "Video dipilih: $sourceName"
        makeButton.isEnabled = true
    }

    private fun queryDisplayName(uri: Uri): String {
        var name = "video"
        contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use {
            if (it.moveToFirst()) name = it.getString(0) ?: name
        }
        return name
    }

    private fun createClips() {
        val uri = sourceUri ?: return
        val clipSeconds = listOf(30, 45, 60, 90)[durationPicker.selectedItemPosition]
        chooseButton.isEnabled = false
        makeButton.isEnabled = false
        durationPicker.isEnabled = false
        progress.visibility = View.VISIBLE
        progress.progress = 0
        status.text = "Menyiapkan video…"

        thread(name = "potclip-worker") {
            try {
                val input = File(cacheDir, "potclip_input_video")
                contentResolver.openInputStream(uri)?.use { stream ->
                    input.outputStream().use { output -> stream.copyTo(output) }
                } ?: throw IllegalStateException("Video tidak bisa dibaca.")

                val durationUs = readDurationUs(input)
                if (durationUs <= 0L) throw IllegalStateException("Durasi video tidak terbaca.")
                val clipUs = clipSeconds * 1_000_000L
                val total = ceil(durationUs.toDouble() / clipUs).toInt()
                val outputDir = File(
                    getExternalFilesDir(Environment.DIRECTORY_MOVIES),
                    "POTCLIP"
                ).apply { mkdirs() }

                var made = 0
                for (index in 0 until total) {
                    val startUs = index * clipUs
                    val endUs = minOf(startUs + clipUs, durationUs)
                    val output = File(outputDir, "potclip_${System.currentTimeMillis()}_${index + 1}.mp4")
                    val success = muxSegment(input, output, startUs, endUs)
                    if (success) made++ else output.delete()
                    val percent = ((index + 1) * 100 / total)
                    runOnUiThread {
                        progress.progress = percent
                        status.text = "Memproses klip ${index + 1}/$total • berhasil $made"
                    }
                }
                input.delete()
                runOnUiThread {
                    status.text = "Selesai: $made dari $total klip dibuat.\nLokasi: Android/data/id.potclip.android/files/Movies/POTCLIP"
                    progress.progress = 100
                    refreshGallery()
                    chooseButton.isEnabled = true
                    makeButton.isEnabled = true
                    durationPicker.isEnabled = true
                }
            } catch (error: Exception) {
                runOnUiThread {
                    status.text = "Gagal: ${error.message ?: "format video tidak didukung"}"
                    chooseButton.isEnabled = true
                    makeButton.isEnabled = true
                    durationPicker.isEnabled = true
                }
            }
        }
    }

    private fun createLinkClips() {
        val videoUrl = linkInput.text.toString().trim()
        val server = serverInput.text.toString().trim().trimEnd('/')
        val apiKey = apiKeyInput.text.toString().trim()
        if (!videoUrl.startsWith("https://") && !videoUrl.startsWith("http://")) {
            status.text = "Masukkan tautan video HTTP/HTTPS."
            return
        }
        if (!server.startsWith("https://")) {
            status.text = "Alamat server wajib HTTPS."
            return
        }
        if (apiKey.isBlank()) {
            status.text = "Masukkan API key server."
            return
        }
        val clipSeconds = listOf(30, 45, 60, 90)[durationPicker.selectedItemPosition]
        linkButton.isEnabled = false
        chooseButton.isEnabled = false
        makeButton.isEnabled = false
        durationPicker.isEnabled = false
        progress.visibility = View.VISIBLE
        progress.progress = 0
        status.text = "Mengirim tautan ke server POTCLIP…"

        thread(name = "potclip-link-worker") {
            try {
                fun request(path: String, method: String = "GET", body: String? = null): String {
                    val conn = URL(server + path).openConnection() as HttpURLConnection
                    conn.connectTimeout = 20000
                    conn.readTimeout = 30000
                    conn.requestMethod = method
                    conn.setRequestProperty("Authorization", "Bearer $apiKey")
                    if (body != null) {
                        conn.doOutput = true
                        conn.setRequestProperty("Content-Type", "application/json")
                        conn.outputStream.use { it.write(body.toByteArray(Charsets.UTF_8)) }
                    }
                    val code = conn.responseCode
                    val stream = if (code in 200..299) conn.inputStream else conn.errorStream
                    val response = stream?.bufferedReader()?.use { it.readText() } ?: ""
                    conn.disconnect()
                    if (code !in 200..299) throw IllegalStateException("Server HTTP $code: $response")
                    return response
                }

                val payload = JSONObject()
                    .put("url", videoUrl)
                    .put("clip_seconds", clipSeconds)
                    .put("max_clips", 5)
                    .put("language", "id")
                val created = JSONObject(request("/api/jobs", "POST", payload.toString()))
                val jobId = created.getString("job_id")
                var job = JSONObject()
                var attempts = 0
                while (attempts++ < 720) {
                    Thread.sleep(5000)
                    job = JSONObject(request("/api/jobs/$jobId"))
                    val state = job.optString("status")
                    runOnUiThread { status.text = "Server POTCLIP: $state • " + job.optString("message") }
                    if (state == "completed") break
                    if (state == "failed") throw IllegalStateException(job.optString("message", "Analisis gagal"))
                }
                if (job.optString("status") != "completed") throw IllegalStateException("Waktu tunggu habis. Periksa status server.")
                val outputDir = File(getExternalFilesDir(Environment.DIRECTORY_MOVIES), "POTCLIP").apply { mkdirs() }
                val clips = job.getJSONArray("clips")
                var saved = 0
                for (i in 0 until clips.length()) {
                    val clip = clips.getJSONObject(i)
                    for (field in listOf("name", "subtitle")) {
                        val filename = clip.getString(field)
                        val conn = URL(server + "/api/jobs/$jobId/files/$filename").openConnection() as HttpURLConnection
                        conn.connectTimeout = 20000
                        conn.readTimeout = 120000
                        conn.setRequestProperty("Authorization", "Bearer $apiKey")
                        if (conn.responseCode !in 200..299) throw IllegalStateException("Gagal mengunduh $filename (HTTP " + conn.responseCode + ")")
                        val target = File(outputDir, "link_${jobId}_$filename")
                        conn.inputStream.use { input -> target.outputStream().use { input.copyTo(it) } }
                        conn.disconnect()
                    }
                    saved++
                    runOnUiThread { progress.progress = (saved * 100 / clips.length().coerceAtLeast(1)) }
                }
                runOnUiThread {
                    status.text = "Selesai: $saved klip AI tersimpan di folder POTCLIP."
                    progress.progress = 100
                    refreshGallery()
                    linkButton.isEnabled = true
                    chooseButton.isEnabled = true
                    makeButton.isEnabled = sourceUri != null
                    durationPicker.isEnabled = true
                }
            } catch (error: Exception) {
                runOnUiThread {
                    status.text = "Gagal proses tautan: ${error.message ?: "kesalahan server"}"
                    linkButton.isEnabled = true
                    chooseButton.isEnabled = true
                    makeButton.isEnabled = sourceUri != null
                    durationPicker.isEnabled = true
                }
            }
        }
    }

    private fun readDurationUs(file: File): Long {
        val extractor = MediaExtractor()
        return try {
            extractor.setDataSource(file.absolutePath)
            var duration = 0L
            for (i in 0 until extractor.trackCount) {
                val format = extractor.getTrackFormat(i)
                if (format.containsKey(MediaFormat.KEY_DURATION)) {
                    duration = maxOf(duration, format.getLong(MediaFormat.KEY_DURATION))
                }
            }
            duration
        } finally {
            extractor.release()
        }
    }

    private fun muxSegment(source: File, output: File, startUs: Long, endUs: Long): Boolean {
        val extractor = MediaExtractor()
        var muxer: MediaMuxer? = null
        var muxerStarted = false
        var wroteSamples = false
        try {
            extractor.setDataSource(source.absolutePath)
            // Add only tracks that this device's MP4 muxer accepts. Some source
            // files contain audio/video codecs or track metadata that MediaMuxer rejects.
            val trackMap = mutableMapOf<Int, Int>()
            var rotation = 0
            var hasVideoTrack = false
            muxer = MediaMuxer(output.absolutePath, MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4)

            for (sourceTrack in 0 until extractor.trackCount) {
                val format = extractor.getTrackFormat(sourceTrack)
                val mime = format.getString(MediaFormat.KEY_MIME) ?: continue
                val isVideo = mime.startsWith("video/")
                val isAudio = mime.startsWith("audio/")
                if (!isVideo && !isAudio) continue

                try {
                    val targetTrack = muxer.addTrack(format)
                    trackMap[sourceTrack] = targetTrack
                    if (isVideo) {
                        hasVideoTrack = true
                        if (format.containsKey(MediaFormat.KEY_ROTATION)) {
                            rotation = format.getInteger(MediaFormat.KEY_ROTATION)
                        }
                    }
                } catch (_: Exception) {
                    // Skip an incompatible track (usually optional audio); keep trying
                    // so a usable video track can still be exported.
                }
            }

            if (!hasVideoTrack || trackMap.isEmpty()) {
                throw IllegalStateException("Codec video sumber tidak didukung perangkat ini.")
            }
            if (rotation == 90 || rotation == 180 || rotation == 270) {
                muxer.setOrientationHint(rotation)
            }
            muxer.start()
            muxerStarted = true

            trackMap.keys.forEach { extractor.selectTrack(it) }
            extractor.seekTo(startUs, MediaExtractor.SEEK_TO_NEXT_SYNC)

            var firstTimestampUs = -1L
            val buffer = ByteBuffer.allocate(16 * 1024 * 1024)
            val info = android.media.MediaCodec.BufferInfo()

            while (true) {
                val sourceTrack = extractor.sampleTrackIndex
                if (sourceTrack < 0) break
                val sampleTime = extractor.sampleTime
                if (sampleTime < 0L || sampleTime >= endUs) break
                buffer.clear()
                val size = extractor.readSampleData(buffer, 0)
                if (size < 0) break
                if (firstTimestampUs < 0L) firstTimestampUs = sampleTime
                info.set(0, size, (sampleTime - firstTimestampUs).coerceAtLeast(0L), extractor.sampleFlags)
                val targetTrack = trackMap[sourceTrack] ?: break
                muxer.writeSampleData(targetTrack, buffer, info)
                wroteSamples = true
                if (!extractor.advance()) break
            }
            return wroteSamples
        } finally {
            if (muxerStarted) {
                try { muxer?.stop() } catch (_: Exception) { }
            }
            try { muxer?.release() } catch (_: Exception) { }
            extractor.release()
        }
    }
}
