package com.example.stemsplit

import android.content.Context
import android.os.StatFs
import java.io.BufferedInputStream
import java.io.BufferedOutputStream
import java.io.File
import java.io.FileOutputStream
import java.security.MessageDigest

/**
 * Bundled model asset manager for the MVSep Mega 53 ONNX model.
 *
 * The build pipeline downloads the pinned model into the APK assets after
 * verifying its SHA-256. On first 12-stem use, this class copies the bundled
 * asset into private app storage so ONNX Runtime can open it by filesystem path.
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
     * Installs the APK-bundled model into private app storage, verifies exact
     * size and SHA-256, then atomically renames it into the model cache.
     * Call from Dispatchers.IO.
     */
    fun installBundledModel(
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
            "Not enough free storage to install bundled Mega 53. Keep at least 1.9 GB available."
        }

        val temporary = File(modelDir, "$MODEL_FILE_NAME.installing")
        temporary.delete()
        try {
            val digest = MessageDigest.getInstance("SHA-256")
            var copied = 0L
            context.assets.open(MODEL_FILE_NAME, android.content.res.AssetManager.ACCESS_STREAMING).use { input ->
                FileOutputStream(temporary).use { rawOutput ->
                    BufferedOutputStream(rawOutput).use { output ->
                        val buffer = ByteArray(1024 * 1024)
                        while (true) {
                            val count = input.read(buffer)
                            if (count < 0) break
                            copied += count
                            check(copied <= MODEL_BYTES) {
                                "Bundled Mega 53 asset exceeded its published size."
                            }
                            digest.update(buffer, 0, count)
                            output.write(buffer, 0, count)
                            listener.onProgress(copied, MODEL_BYTES)
                        }
                        output.flush()
                    }
                    rawOutput.fd.sync()
                }
            }

            check(copied == MODEL_BYTES) {
                "Bundled Mega 53 asset was incomplete ($copied of $MODEL_BYTES bytes)."
            }
            val actualHash = digest.digest().joinToString("") { "%02x".format(it) }
            check(actualHash == MODEL_SHA256) {
                "Bundled Mega 53 SHA-256 verification failed; the asset was rejected."
            }

            check(temporary.renameTo(destination)) {
                "Could not move the verified Mega 53 model into its cache location."
            }
            return destination
        } catch (error: Exception) {
            temporary.delete()
            throw error
        }
    }

    fun interface ProgressListener {
        fun onProgress(downloadedBytes: Long, totalBytes: Long)
    }

    private val VOCAL_OUTPUTS = setOf("back-vocal", "lead-vocal", "vocal")
}
