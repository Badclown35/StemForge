package com.example.stemsplit

import java.io.File
import java.security.MessageDigest

/**
 * Native, on-device Demucs v4.1.0 htdemucs_6s inference.
 * StemForge requests drums, bass, other, guitar and piano only; vocals are
 * never selected or written.
 *
 * Call from an IO/background worker. One segment at a time is conservative
 * for phones with around 4 GB RAM.
 */
object NativeEngine {
    fun interface ProgressListener {
        fun onProgress(fraction: Float, stage: String): Boolean
    }

    const val MODEL_FILENAME = "5c90dfd2.safetensors"
    const val MODEL_URL = "https://huggingface.co/adefossez/HTDemucs-6s/resolve/3c5ee475be622df764938de97e4281a7b07ffa58/5c90dfd2.safetensors"
    const val MODEL_SHA256 = "d2a1745f0744721f6b8ca5bf469b67c651ea5ed1b52998cab033b2158609d411"

    /** Complete model source order, retained for JNI index compatibility. */
    val SOURCES = listOf("drums", "bass", "other", "vocals", "guitar", "piano")

    /** StemForge's instrument-only base outputs. */
    val INSTRUMENT_SOURCES = linkedSetOf("drums", "bass", "other", "guitar", "piano")

    init { System.loadLibrary("sdengine_jni") }

    @JvmStatic private external fun nativeLoadModel(path: String): String
    @JvmStatic private external fun nativePrepareInput(
        raw: String, sampleRate: Int, channels: Int, out: String, listener: ProgressListener?
    ): String
    @JvmStatic private external fun nativeAnalyze(path: String): DoubleArray
    @JvmStatic private external fun nativeSeparate(
        prepared: String, outDir: String, write: BooleanArray, threads: Int,
        computeThreads: Int, gpu: Boolean, listener: ProgressListener?
    ): DoubleArray
    @JvmStatic private external fun nativeComputeInfo(computeThreads: Int, gpu: Boolean): String
    @JvmStatic private external fun nativeCancel()

    data class InputStats(val durationSec: Double, val peakDb: Double?, val lufs: Double?)

    /** Validates the downloaded weights before native code loads them. */
    fun validateModel(file: File): Boolean {
        if (!file.isFile || file.length() < 50_000_000L) return false
        val digest = MessageDigest.getInstance("SHA-256")
        file.inputStream().buffered().use { input ->
            val buffer = ByteArray(1024 * 1024)
            while (true) {
                val count = input.read(buffer)
                if (count < 0) break
                digest.update(buffer, 0, count)
            }
        }
        return digest.digest().joinToString("") { "%02x".format(it) } == MODEL_SHA256
    }

    @Synchronized
    fun loadModel(weightsFile: File) {
        require(validateModel(weightsFile)) { "Demucs model is missing or failed SHA-256 validation." }
        val error = nativeLoadModel(weightsFile.absolutePath)
        check(error.isEmpty()) { error }
    }

    /** Converts interleaved float32 PCM into the engine's 44.1 kHz stereo format. */
    fun prepareInput(
        rawPcmFloat32: File, sampleRate: Int, channels: Int, preparedFile: File,
        listener: ProgressListener? = null
    ) {
        require(rawPcmFloat32.isFile) { "Decoded PCM input does not exist." }
        require(sampleRate > 0 && channels > 0) { "Invalid PCM format." }
        preparedFile.parentFile?.mkdirs()
        val error = nativePrepareInput(
            rawPcmFloat32.absolutePath, sampleRate, channels, preparedFile.absolutePath, listener
        )
        check(error.isEmpty()) { error }
    }

    fun analyze(preparedFile: File): InputStats {
        require(preparedFile.isFile) { "Prepared audio does not exist." }
        val values = nativeAnalyze(preparedFile.absolutePath)
        return InputStats(values[0], values[1].takeUnless { it.isNaN() }, values[2].takeUnless { it.isNaN() })
    }

    /**
     * Writes only the five instrument base stems. threads=1 avoids multiple
     * model segments being resident at once on lower-memory phones.
     */
    fun separateInstruments(
        preparedFile: File, outputDir: File, threads: Int = 1, computeThreads: Int = 0,
        gpu: Boolean = true, listener: ProgressListener? = null
    ): DoubleArray {
        require(preparedFile.isFile) { "Prepared audio does not exist." }
        outputDir.mkdirs()
        val write = BooleanArray(SOURCES.size) { SOURCES[it] in INSTRUMENT_SOURCES }
        return nativeSeparate(
            preparedFile.absolutePath, outputDir.absolutePath, write,
            threads.coerceAtLeast(1), computeThreads.coerceAtLeast(0), gpu, listener
        )
    }

    fun computeInfo(gpu: Boolean = true, computeThreads: Int = 0): String =
        nativeComputeInfo(computeThreads.coerceAtLeast(0), gpu)

    fun cancel() = nativeCancel()
}
