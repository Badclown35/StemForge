package com.example.stemsplit

import java.io.File
import java.security.MessageDigest

/**
 * JNI-compatible Kotlin facade for jPaauwe/demucs-android.
 * The model has six outputs; StemForge selects only the five non-vocal ones.
 */
object NativeEngine {
    fun interface ProgressListener {
        fun onProgress(fraction: Float, stage: String): Boolean
    }

    const val MODEL_FILENAME = "5c90dfd2.safetensors"
    const val MODEL_URL = "https://huggingface.co/adefossez/HTDemucs-6s/resolve/3c5ee475be622df764938de97e4281a7b07ffa58/5c90dfd2.safetensors"
    const val MODEL_SHA256 = "d2a1745f0744721f6b8ca5bf469b67c651ea5ed1b52998cab033b2158609d411"

    // Native model output order is fixed. The vocal slot is intentionally private
    // and is never selectable or written by the app.
    private val MODEL_OUTPUT_ORDER: List<String> =
        listOf("drums", "bass", "other", "vocals", "guitar", "piano")
    val INSTRUMENT_SOURCES: Set<String> =
        linkedSetOf("drums", "bass", "other", "guitar", "piano")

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
    fun loadModel(path: String) {
        val error = nativeLoadModel(path)
        check(error.isEmpty()) { error }
    }

    fun loadModel(file: File) {
        require(validateModel(file)) { "Demucs weights are missing or failed SHA-256 validation." }
        loadModel(file.absolutePath)
    }

    fun prepareInput(
        raw: String, sampleRate: Int, channels: Int, out: String,
        listener: ProgressListener? = null
    ) {
        val error = nativePrepareInput(raw, sampleRate, channels, out, listener)
        check(error.isEmpty()) { error }
    }

    fun analyze(prepared: String): InputStats {
        val values = nativeAnalyze(prepared)
        return InputStats(
            values[0],
            values[1].takeUnless { it.isNaN() },
            values[2].takeUnless { it.isNaN() }
        )
    }

    fun separate(
        prepared: String,
        outDir: String,
        selected: Set<String> = INSTRUMENT_SOURCES,
        threads: Int = 1,
        computeThreads: Int = 0,
        gpu: Boolean = true,
        listener: ProgressListener? = null
    ): DoubleArray {
        require(selected.all { it in INSTRUMENT_SOURCES }) { "Only instrument sources can be selected." }
        val write = BooleanArray(MODEL_OUTPUT_ORDER.size) { MODEL_OUTPUT_ORDER[it] in selected }
        return nativeSeparate(
            prepared, outDir, write, threads.coerceAtLeast(1),
            computeThreads.coerceAtLeast(0), gpu, listener
        )
    }

    fun separateInstruments(
        preparedFile: File,
        outputDir: File,
        threads: Int = 1,
        computeThreads: Int = 0,
        gpu: Boolean = true,
        listener: ProgressListener? = null
    ): DoubleArray {
        require(preparedFile.isFile) { "Prepared audio does not exist." }
        outputDir.mkdirs()
        return separate(
            preparedFile.absolutePath, outputDir.absolutePath,
            INSTRUMENT_SOURCES, threads, computeThreads, gpu, listener
        )
    }

    fun computeInfo(gpu: Boolean = true, computeThreads: Int = 0): String =
        nativeComputeInfo(computeThreads.coerceAtLeast(0), gpu)

    fun cancel() = nativeCancel()
}
