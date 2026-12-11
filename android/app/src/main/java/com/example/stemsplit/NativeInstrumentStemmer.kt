package com.example.stemsplit

import android.media.AudioFormat
import android.media.MediaCodec
import android.media.MediaExtractor
import android.media.MediaFormat
import java.io.BufferedInputStream
import java.io.BufferedOutputStream
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.io.IOException
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.min

/** File-to-file adapter for native Demucs; audio duration does not allocate matching-size Kotlin arrays. */
class NativeInstrumentStemmer {
    fun interface ProgressListener { fun onProgress(message: String, progress: Float) }

    fun separate(
        inputFile: File,
        weightsFile: File,
        outputDir: File,
        listener: ProgressListener,
        instrumentalOnly: Boolean = false
    ) {
        require(inputFile.isFile) { "Input audio file not found." }
        require(weightsFile.isFile) { "Demucs weights file not found." }
        outputDir.mkdirs()
        val workDir = File(outputDir, ".stemforge-native-work").apply {
            if (exists()) deleteRecursively()
            mkdirs()
        }
        val rawPcm = File(workDir, "decoded-f32.pcm")
        val prepared = File(workDir, "prepared-44100-stereo.f32")
        try {
            listener.onProgress("Loading instrument model…", 0.02f)
            NativeEngine.loadModel(weightsFile)
            listener.onProgress("Decoding audio…", 0.05f)
            val format = decodeToFloatPcm(inputFile, rawPcm)
            listener.onProgress("Preparing 44.1 kHz stereo audio…", 0.20f)
            NativeEngine.prepareInput(
                raw = rawPcm.absolutePath, sampleRate = format.sampleRate,
                channels = format.channels, out = prepared.absolutePath,
                listener = NativeEngine.ProgressListener { fraction, stage ->
                    listener.onProgress(stage, 0.20f + fraction.coerceIn(0f, 1f) * 0.20f)
                    true
                }
            )
            listener.onProgress("Separating instrument stems…", 0.40f)
            NativeEngine.separate(
                prepared = prepared.absolutePath, outDir = outputDir.absolutePath,
                selected = setOf("drums", "bass", "other"), threads = 1,
                computeThreads = 0, gpu = false,
                listener = NativeEngine.ProgressListener { fraction, stage ->
                    listener.onProgress(stage, 0.40f + fraction.coerceIn(0f, 1f) * 0.58f)
                    true
                }
            )
            if (instrumentalOnly) {
                listener.onProgress("Mixing instrumental output…", 0.94f)
                val drums = File(outputDir, "drums.wav")
                val bass = File(outputDir, "bass.wav")
                val other = File(outputDir, "other.wav")
                writeInstrumentalMix(drums, bass, other, File(outputDir, "instrumental.wav"))
                drums.delete(); bass.delete(); other.delete()
            }
            listener.onProgress("Instrument separation complete.", 1f)
        } finally {
            rawPcm.delete(); prepared.delete(); workDir.deleteRecursively()
        }
    }

    private data class PcmFormat(val sampleRate: Int, val channels: Int)

    private fun decodeToFloatPcm(inputFile: File, outputFile: File): PcmFormat {
        val extractor = MediaExtractor()
        var codec: MediaCodec? = null
        try {
            extractor.setDataSource(inputFile.absolutePath)
            var selectedFormat: MediaFormat? = null
            var selectedTrack = -1
            for (index in 0 until extractor.trackCount) {
                val format = extractor.getTrackFormat(index)
                if (format.getString(MediaFormat.KEY_MIME).orEmpty().startsWith("audio/")) {
                    selectedFormat = format; selectedTrack = index; break
                }
            }
            val inputFormat = selectedFormat ?: throw IOException("No decodable audio track was found.")
            extractor.selectTrack(selectedTrack)
            val mime = inputFormat.getString(MediaFormat.KEY_MIME)
                ?: throw IOException("Audio codec MIME type is missing.")
            var sampleRate = inputFormat.getInteger(MediaFormat.KEY_SAMPLE_RATE)
            var channels = inputFormat.getInteger(MediaFormat.KEY_CHANNEL_COUNT)
            inputFormat.setInteger(MediaFormat.KEY_PCM_ENCODING, AudioFormat.ENCODING_PCM_16BIT)
            codec = MediaCodec.createDecoderByType(mime)
            codec.configure(inputFormat, null, null, 0); codec.start()
            var inputEnded = false
            var outputEnded = false
            val info = MediaCodec.BufferInfo()
            val bytes = ByteArray(64 * 1024)
            val floatBuffer = ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN)
            FileOutputStream(outputFile).buffered().use { stream ->
                while (!outputEnded) {
                    if (!inputEnded) {
                        val index = codec.dequeueInputBuffer(10_000)
                        if (index >= 0) {
                            val buffer = codec.getInputBuffer(index) ?: throw IOException("Decoder input buffer unavailable.")
                            buffer.clear()
                            val size = extractor.readSampleData(buffer, 0)
                            if (size < 0) {
                                codec.queueInputBuffer(index, 0, 0, 0L, MediaCodec.BUFFER_FLAG_END_OF_STREAM)
                                inputEnded = true
                            } else {
                                codec.queueInputBuffer(index, 0, size, extractor.sampleTime, 0)
                                extractor.advance()
                            }
                        }
                    }
                    when (val index = codec.dequeueOutputBuffer(info, 10_000)) {
                        MediaCodec.INFO_TRY_AGAIN_LATER -> Unit
                        MediaCodec.INFO_OUTPUT_FORMAT_CHANGED -> {
                            val outFormat = codec.outputFormat
                            sampleRate = outFormat.getInteger(MediaFormat.KEY_SAMPLE_RATE)
                            channels = outFormat.getInteger(MediaFormat.KEY_CHANNEL_COUNT)
                            val encoding = if (outFormat.containsKey(MediaFormat.KEY_PCM_ENCODING))
                                outFormat.getInteger(MediaFormat.KEY_PCM_ENCODING) else AudioFormat.ENCODING_PCM_16BIT
                            if (encoding != AudioFormat.ENCODING_PCM_16BIT) throw IOException("Decoder did not provide 16-bit PCM output.")
                        }
                        else -> if (index >= 0) {
                            try {
                                if (info.size > 0) {
                                    val out = codec.getOutputBuffer(index) ?: throw IOException("Decoder output buffer unavailable.")
                                    out.position(info.offset); out.limit(info.offset + info.size)
                                    val shorts = out.slice().order(ByteOrder.LITTLE_ENDIAN).asShortBuffer()
                                    while (shorts.hasRemaining()) {
                                        if (floatBuffer.remaining() < 4) {
                                            stream.write(bytes, 0, floatBuffer.position()); floatBuffer.clear()
                                        }
                                        floatBuffer.putFloat(shorts.get().toFloat() / 32768f)
                                    }
                                }
                            } finally { codec.releaseOutputBuffer(index, false) }
                            if ((info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM) != 0) outputEnded = true
                        }
                    }
                }
                if (floatBuffer.position() > 0) stream.write(bytes, 0, floatBuffer.position())
            }
            if (sampleRate <= 0 || channels <= 0) throw IOException("Decoder returned an invalid PCM format.")
            return PcmFormat(sampleRate, channels)
        } finally {
            try { codec?.stop() } catch (_: Exception) {}
            try { codec?.release() } catch (_: Exception) {}
            extractor.release()
        }
    }

    private fun writeInstrumentalMix(drums: File, bass: File, other: File, destination: File) {
        val files = listOf(drums, bass, other)
        require(files.all { it.isFile && it.length() >= 44L }) {
            "The Demucs engine did not produce all three instrument WAV files."
        }
        val sizes = files.map { it.length() - 44L }
        require(sizes.distinct().size == 1 && sizes[0] % 4L == 0L) {
            "The three instrument WAV files have incompatible audio lengths."
        }
        val buffers = Array(3) { ByteArray(64 * 1024) }
        val mixed = ByteArray(64 * 1024)
        BufferedInputStream(FileInputStream(drums)).use { d ->
            BufferedInputStream(FileInputStream(bass)).use { b ->
                BufferedInputStream(FileInputStream(other)).use { o ->
                    skipFully(d, 44); skipFully(b, 44); skipFully(o, 44)
                    BufferedOutputStream(FileOutputStream(destination)).use { out ->
                        writeWavHeader(out, sizes[0])
                        var remaining = sizes[0]
                        while (remaining > 0L) {
                            val count = min(mixed.size.toLong(), remaining).toInt()
                            readFully(d, buffers[0], count); readFully(b, buffers[1], count); readFully(o, buffers[2], count)
                            var offset = 0
                            while (offset < count) {
                                val sum = pcm16(buffers[0], offset) + pcm16(buffers[1], offset) + pcm16(buffers[2], offset)
                                val value = sum.coerceIn(-32768, 32767)
                                mixed[offset] = (value and 0xff).toByte()
                                mixed[offset + 1] = ((value shr 8) and 0xff).toByte()
                                offset += 2
                            }
                            out.write(mixed, 0, count); remaining -= count.toLong()
                        }
                    }
                }
            }
        }
    }

    private fun pcm16(bytes: ByteArray, offset: Int): Int =
        (bytes[offset].toInt() and 0xff) or (bytes[offset + 1].toInt() shl 8)

    private fun skipFully(input: BufferedInputStream, count: Long) {
        var left = count
        while (left > 0) {
            val skipped = input.skip(left)
            if (skipped <= 0) { if (input.read() < 0) throw IOException("Unexpected end of WAV header."); left-- }
            else left -= skipped
        }
    }

    private fun readFully(input: BufferedInputStream, buffer: ByteArray, count: Int) {
        var offset = 0
        while (offset < count) {
            val read = input.read(buffer, offset, count - offset)
            if (read < 0) throw IOException("Unexpected end of instrument WAV data.")
            offset += read
        }
    }

    private fun writeWavHeader(out: BufferedOutputStream, dataBytes: Long) {
        fun ascii(s: String) = out.write(s.toByteArray(Charsets.US_ASCII))
        fun int32(v: Long) { out.write((v and 255).toInt()); out.write(((v shr 8) and 255).toInt()); out.write(((v shr 16) and 255).toInt()); out.write(((v shr 24) and 255).toInt()) }
        fun int16(v: Int) { out.write(v and 255); out.write((v shr 8) and 255) }
        ascii("RIFF"); int32(dataBytes + 36); ascii("WAVE"); ascii("fmt "); int32(16)
        int16(1); int16(2); int32(44_100); int32(176_400); int16(4); int16(16)
        ascii("data"); int32(dataBytes)
    }
}
