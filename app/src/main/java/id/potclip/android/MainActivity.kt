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
import android.view.Gravity
import android.view.View
import android.widget.*
import java.io.File
import java.nio.ByteBuffer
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
    private val pickVideoRequest = 4101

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

        progress = ProgressBar(this, null, android.R.attr.progressBarStyleHorizontal).apply {
            max = 100
            progress = 0
            visibility = View.GONE
        }
        page.addView(progress)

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

        setContentView(ScrollView(this).apply { addView(page) })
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
