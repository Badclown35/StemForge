package com.example.stemsplit

import android.content.Context
import android.os.StatFs
import java.io.BufferedInputStream
import java.io.BufferedOutputStream
import java.io.File
import java.io.FileOutputStream
import java.net.HttpURLConnection
import java.net.URL
import java.security.MessageDigest

/**
 * On-demand model asset manager for the experimental MVSep Mega 53 ONNX model.
 *
 * The model is deliberately not bundled in the APK (about 1.42 GB). This class
 * only downloads and verifies the asset; it does not claim that the Android
 * inference path has been validated yet.
 */
object Mega53ModelStore {
    const val MODEL_ID = "mvsep-mega-53"
    const val MODEL_FILE_NAME = "mvsep_mega_53.onnx"
    const val MODEL_URL =
        "https://github.com/tucktuckg00se/intersect-stem-models/releases/download/v0.2.0/mvsep_mega_53.onnx"
    const val MODEL_BYTES = 1_415_950_413L
    const val MODEL_SHA256 =
        "d3b1c838303a44cffdb7358c536ec99ebf8ded1f1c34075144c413839b40101a"

    const val SAMPLE_RATE = 44_100
    const val CHANNELS = 2
    const val INPUT_NAME = "audio"
    const val OUTPUT_NAME = "stems"
    const val CHUNK_SAMPLES = 131_072
    const val OVERLAP_RATIO = 0.5f

    // Output tensor order is the model's alphabetical stem order.
    val OUTPUT_NAMES = listOf(
        "accordion",
        "acoustic-guitar",
        "back-vocal",
        "banjo",
        "bass",
        "bassoon",
        "bells",
        "bowed_strings",
        "brass",
        "cello",
        "clarinet",
        "congas",
        "digital-piano",
        "dobro",
        "double-bass",
        "drums",
        "electric-guitar",
        "flute",
        "french-horn",
        "glockenspiel",
        "guitar",
        "harmonica",
        "harp",
        "harpsichord",
        "hh",
        "keys",
        "kick",
        "lead-vocal",
        "mandolin",
        "marimba",
        "oboe",
        "organ",
        "percussion",
        "piano",
        "saxophone",
        "sitar",
        "snare",
        "strings",
        "synth",
        "tambourine",
        "timpani",
        "toms",
        "triangle",
        "trombone",
        "trumpet",
        "tuba",
        "ukulele",
        "viola",
        "violin",
        "vocal",
        "wind",
        "wind-chimes",
        "woodwind"
    )

    // Twelve useful instrument outputs. Vocal-labelled heads are intentionally excluded.
    val DEFAULT_INSTRUMENTS = listOf(
        "kick",
        "snare",
        "toms",
        "hh",
        "bass",
        "acoustic-guitar",
        "electric-guitar",
        "piano",
        "keys",
        "synth",
        "violin",
        "saxophone"
    )

    private const val STORAGE_HEADROOM_BYTES = 512L * 1024L * 1024L
    private const val CONNECT_TIMEOUT_MS = 30_000
    private const val READ_TIMEOUT_MS = 60_000

    fun outputIndex(name: String): Int =
        OUTPUT_NAMES.indexOf(name).also { index ->
            require(index >= 0) { "Unknown Mega 53 output: $name" }
        }

    fun selectedOutputIndices(names: List<String> = DEFAULT_INSTRUMENTS): IntArray {
        require(names.isNotEmpty()) { "Select at least one instrument stem." }
        require(names.distinct().size == names.size) { "Duplicate stem selections are not allowed." }
        require(names.none { it in VOCAL_OUTPUTS }) {
            "Vocal outputs are not available in StemForge."
        }
        return names.map(::outputIndex).toIntArray()
    }

    fun modelFile(context: Context): File =
        File(File(context.filesDir, "models").apply { mkdirs() }, MODEL_FILE_NAME)

    fun hasEnoughStorage(context: Context): Boolean {
        val modelDir = File(context.filesDir, "models").apply { mkdirs() }
        val available = StatFs(modelDir.absolutePath).availableBytes
        return available >= MODEL_BYTES + STORAGE_HEADROOM_BYTES
    }

    fun isValidModel(file: File): Boolean {
        if (!file.isFile || file.length() != MODEL_BYTES) return false
        val digest = MessageDigest.getInstance("SHA-256")
        file.inputStream().buffered().use { input ->
            val buffer = ByteArray(1024 * 1024)
            while (true) {
                val count = input.read(buffer)
                if (count < 0) break
                digest.update(buffer, 0, count)
            }
        }
        val actual = digest.digest().joinToString("") { "%02x".format(it) }
        return actual == MODEL_SHA256
    }

    /**
     * Downloads to a temporary sibling file, verifies exact size and SHA-256,
     * then atomically renames it into the model cache. Call from Dispatchers.IO.
     */
    fun download(
        context: Context,
        listener: ProgressListener
    ): File {
        val destination = modelFile(context)
        if (isValidModel(destination)) {
            listener.onProgress(MODEL_BYTES, MODEL_BYTES)
            return destination
        }
        destination.delete()

        val modelDir = destination.parentFile ?: error("Model cache directory unavailable.")
        check(hasEnoughStorage(context)) {
            "Not enough free storage for Mega 53. Keep at least 1.9 GB available."
        }

        val temporary = File(modelDir, "$MODEL_FILE_NAME.download")
        temporary.delete()
        var connection: HttpURLConnection? = null

        try {
            connection = (URL(MODEL_URL).openConnection() as HttpURLConnection).apply {
                instanceFollowRedirects = true
                connectTimeout = CONNECT_TIMEOUT_MS
                readTimeout = READ_TIMEOUT_MS
                requestMethod = "GET"
                setRequestProperty("User-Agent", "StemForge-Android")
            }
            val response = connection.responseCode
            check(response == HttpURLConnection.HTTP_OK) {
                "Mega 53 download failed (HTTP $response)."
            }

            val reportedLength = connection.contentLengthLong
            check(reportedLength <= 0L || reportedLength == MODEL_BYTES) {
                "Mega 53 download size did not match the published model."
            }

            val digest = MessageDigest.getInstance("SHA-256")
            var downloaded = 0L
            BufferedInputStream(connection.inputStream).use { input ->
                BufferedOutputStream(FileOutputStream(temporary)).use { output ->
                    val buffer = ByteArray(1024 * 1024)
                    while (true) {
                        val count = input.read(buffer)
                        if (count < 0) break
                        downloaded += count
                        check(downloaded <= MODEL_BYTES) {
                            "Mega 53 download exceeded its published size."
                        }
                        digest.update(buffer, 0, count)
                        output.write(buffer, 0, count)
                        listener.onProgress(downloaded, MODEL_BYTES)
                    }
                    output.flush()
                }
            }

            check(downloaded == MODEL_BYTES) {
                "Mega 53 download was incomplete ($downloaded of $MODEL_BYTES bytes)."
            }
            val actualHash = digest.digest().joinToString("") { "%02x".format(it) }
            check(actualHash == MODEL_SHA256) {
                "Mega 53 SHA-256 verification failed; the incomplete file was rejected."
            }

            FileOutputStream(temporary, true).use { it.fd.sync() }
            check(temporary.renameTo(destination)) {
                "Could not move the verified Mega 53 model into its cache location."
            }
            return destination
        } catch (error: Exception) {
            temporary.delete()
            throw error
        } finally {
            connection?.disconnect()
        }
    }

    fun interface ProgressListener {
        fun onProgress(downloadedBytes: Long, totalBytes: Long)
    }

    private val VOCAL_OUTPUTS = setOf("back-vocal", "lead-vocal", "vocal")
}
