package com.example.stemsplit

import android.content.Context
import java.io.File
import java.io.FileOutputStream
import java.net.HttpURLConnection
import java.net.URL

/**
 * One-time model download/cache. Once present, NativeEngine inference is
 * fully on-device and does not need a network connection.
 */
object DemucsModelStore {
    fun interface ProgressListener {
        fun onProgress(message: String, fraction: Float)
    }

    fun ensureAvailable(
        context: Context,
        listener: ProgressListener? = null
    ): File {
        val modelDir = File(context.filesDir, "models").apply { mkdirs() }
        val modelFile = File(modelDir, NativeEngine.MODEL_FILENAME)
        if (NativeEngine.validateModel(modelFile)) {
            listener?.onProgress("Instrument model ready.", 1f)
            return modelFile
        }

        val bundledPartial = File(modelDir, NativeEngine.MODEL_FILENAME + ".installing")
        try {
            context.assets.open(NativeEngine.MODEL_FILENAME).use { input ->
                FileOutputStream(bundledPartial).buffered().use { output ->
                    val buffer = ByteArray(1024 * 1024)
                    while (true) {
                        val count = input.read(buffer)
                        if (count < 0) break
                        output.write(buffer, 0, count)
                    }
                    output.flush()
                }
            }
            check(NativeEngine.validateModel(bundledPartial)) {
                "Bundled Demucs weights failed SHA-256 validation."
            }
            if (modelFile.exists()) modelFile.delete()
            check(bundledPartial.renameTo(modelFile)) {
                "Could not install the bundled Demucs model."
            }
            listener?.onProgress("Bundled instrument model ready.", 1f)
            return modelFile
        } catch (_: java.io.FileNotFoundException) {
            bundledPartial.delete()
        } catch (error: Exception) {
            bundledPartial.delete()
            throw error
        }

        val partial = File(modelDir, NativeEngine.MODEL_FILENAME + ".download")
        if (partial.exists()) partial.delete()

        val connection = (URL(NativeEngine.MODEL_URL).openConnection() as HttpURLConnection).apply {
            connectTimeout = 20_000
            readTimeout = 60_000
            instanceFollowRedirects = true
            requestMethod = "GET"
            setRequestProperty("User-Agent", "StemForge-Android")
        }

        try {
            connection.connect()
            if (connection.responseCode != HttpURLConnection.HTTP_OK) {
                throw IllegalStateException("Model download failed (HTTP ${connection.responseCode}).")
            }

            val total = connection.contentLengthLong
            connection.inputStream.buffered().use { input ->
                FileOutputStream(partial).buffered().use { output ->
                    val buffer = ByteArray(1024 * 1024)
                    var downloaded = 0L
                    while (true) {
                        val count = input.read(buffer)
                        if (count < 0) break
                        output.write(buffer, 0, count)
                        downloaded += count
                        val fraction = if (total > 0L) {
                            (downloaded.toDouble() / total).toFloat().coerceIn(0f, 1f)
                        } else 0f
                        listener?.onProgress("Downloading Demucs instrument model…", fraction)
                    }
                    output.flush()
                }
            }

            check(NativeEngine.validateModel(partial)) {
                "Downloaded model failed SHA-256 validation; the incomplete file was discarded."
            }
            if (modelFile.exists() && !modelFile.delete()) {
                throw IllegalStateException("Could not replace the old model file.")
            }
            if (!partial.renameTo(modelFile)) {
                partial.copyTo(modelFile, overwrite = true)
                partial.delete()
            }
            listener?.onProgress("Instrument model ready for offline use.", 1f)
            return modelFile
        } catch (error: Exception) {
            partial.delete()
            throw error
        } finally {
            connection.disconnect()
        }
    }
}
