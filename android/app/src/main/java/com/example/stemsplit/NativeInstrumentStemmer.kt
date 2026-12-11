package com.example.stemsplit

import android.media.MediaCodec
import android.media.MediaExtractor
import android.media.MediaFormat
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.max

/**
 * File-to-file adapter for the native Demucs instrument engine.
 *
 * This deliberately stays separate from the current foreground service/UI:
 * it establishes and exercises the new model path without changing the
 * existing screens or export contract yet.
 */
class NativeInstrumentStemmer {

    fun interface ProgressListener {
        fun onProgress(message: String, progress: Float)
    }

    /**
     * Produces drums.wav, bass.wav, other.wav, guitar.wav and piano.wav.
     * The model's vocal source is never requested or written.
     *
     * Run on a background dispatcher. The weights file must already be
     * downloaded and pass NativeEngine's SHA-256 check.
     */
    fun separate(
        inputFile: File,
        weightsFile: File,
        outputDir: File,
        listener: ProgressListener
    ) {
        require(inputFile.isFile) { "Input audio file not found." }
        require(weightsFile.isFile) { "Demucs weights file not found." }
        outputDir.mkdirs()

        val workDir = File(outputDir, ".stemforge-native-work").apply { mkdirs() }
        val rawPcm = File(workDir, "decoded-f32.pcm")
        val prepared = File(workDir, "prepared-44100-stereo.f32")

        try {
            listener.onProgress("Loading instrument model…", 0.02f)
            NativeEngine.loadModel(weightsFile)

            listener.onProgress("Decoding audio…", 0.05f)
            val pcmFormat = decodeToFloatPcm(inputFile, rawPcm)

            listener.onProgress("Preparing 44.1 kHz stereo audio…", 0.20f)
            NativeEngine.prepareInput(
                rawPcmFloat32 = rawPcm,
                sampleRate = pcmFormat.sampleRate,
                channels = pcmFormat.channels,
                preparedFile = prepared,
                listener = NativeEngine.ProgressListener { fraction, stage ->
                    listener.onProgress(stage, 0.20f + fraction.coerceIn(0f, 1f) * 0.20f)
                    true
                }
            )

            listener.onProgress("Separating instrument stems…", 0.40f)
            NativeEngine.separateInstruments(
                preparedFile = prepared,
                outputDir = outputDir,
                threads = 1,
                computeThreads = 0,
                gpu = true,
                listener = NativeEngine.ProgressListener { fraction, stage ->
                    listener.onProgress(stage, 0.40f + fraction.coerceIn(0f, 1f) * 0.58f)
                    true
                }
            )
            listener.onProgress("Instrument separation complete.", 1f)
        } finally {
            rawPcm.delete()
            prepared.delete()
            workDir.delete()
        }
    }

    private data class PcmFormat(val sampleRate: Int, val channels: Int)

    private fun decodeToFloatPcm(inputFile: File, outputFile: File): PcmFormat {
        val extractor = MediaExtractor()
        var codec: MediaCodec? = null
        var selectedFormat: MediaFormat? = null
        var selectedTrack = -1

        try {
            extractor.setDataSource(inputFile.absolutePath)
            for (index in 0 until extractor.trackCount) {
                val format = extractor.getTrackFormat(index)
                val mime = format.getString(MediaFormat.KEY_MIME).orEmpty()
                if (mime.startsWith("audio/")) {
                    selectedTrack = index
                    selectedFormat = format
                    break
                }
            }
            if (selectedTrack < 0 || selectedFormat == null) {
                throw IOException("No decodable audio track was found.")
            }

            extractor.selectTrack(selectedTrack)
            val mime = selectedFormat.getString(MediaFormat.KEY_MIME)
                ?: throw IOException("Audio codec MIME type is missing.")
            val sourceRate = selectedFormat.getInteger(MediaFormat.KEY_SAMPLE_RATE)
            val sourceChannels = selectedFormat.getInteger(MediaFormat.KEY_CHANNEL_COUNT)
            selectedFormat.setInteger(MediaFormat.KEY_PCM_ENCODING, android.media.AudioFormat.ENCODING_PCM_16BIT)

            codec = MediaCodec.createDecoderByType(mime)
            codec.configure(selectedFormat, null, null, 0)
            codec.start()

            var sampleRate = sourceRate
            var channels = sourceChannels
            var inputEnded = false
            var outputEnded = false
            val info = MediaCodec.BufferInfo()
            val bytes = ByteArray(64 * 1024)
            val floatBuffer = ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN)

            FileOutputStream(outputFile).use { stream ->
                while (!outputEnded) {
                    if (!inputEnded) {
                        val inputIndex = codec.dequeueInputBuffer(10_000)
                        if (inputIndex >= 0) {
                            val inputBuffer = codec.getInputBuffer(inputIndex)
                                ?: throw IOException("Decoder input buffer unavailable.")
                            inputBuffer.clear()
                            val size = extractor.readSampleData(inputBuffer, 0)
                            if (size < 0) {
                                codec.queueInputBuffer(
                                    inputIndex, 0, 0, 0L, MediaCodec.BUFFER_FLAG_END_OF_STREAM
                                )
                                inputEnded = true
                            } else {
                                codec.queueInputBuffer(
                                    inputIndex, 0, size, extractor.sampleTime, 0
                                )
                                extractor.advance()
                            }
                        }
                    }

                    when (val outputIndex = codec.dequeueOutputBuffer(info, 10_000)) {
                        MediaCodec.INFO_TRY_AGAIN_LATER -> Unit
                        MediaCodec.INFO_OUTPUT_FORMAT_CHANGED -> {
                            val outputFormat = codec.outputFormat
                            sampleRate = outputFormat.getInteger(MediaFormat.KEY_SAMPLE_RATE)
                            channels = outputFormat.getInteger(MediaFormat.KEY_CHANNEL_COUNT)
                            val encoding = if (outputFormat.containsKey(MediaFormat.KEY_PCM_ENCODING)) {
                                outputFormat.getInteger(MediaFormat.KEY_PCM_ENCODING)
                            } else {
                                android.media.AudioFormat.ENCODING_PCM_16BIT
                            }
                            if (encoding != android.media.AudioFormat.ENCODING_PCM_16BIT) {
                                throw IOException("Decoder did not provide 16-bit PCM output.")
                            }
                        }
                        else -> if (outputIndex >= 0) {
                            if (info.size > 0) {
                                val outputBuffer = codec.getOutputBuffer(outputIndex)
                                    ?: throw IOException("Decoder output buffer unavailable.")
                                outputBuffer.position(info.offset)
                                outputBuffer.limit(info.offset + info.size)
                                outputBuffer.order(ByteOrder.LITTLE_ENDIAN)
                                val shorts = outputBuffer.slice().order(ByteOrder.LITTLE_ENDIAN).asShortBuffer()
                                while (shorts.hasRemaining()) {
                                    if (floatBuffer.remaining() < 4) {
                                        stream.write(bytes, 0, floatBuffer.position())
                                        floatBuffer.clear()
                                    }
                                    floatBuffer.putFloat(shorts.get().toFloat() / 32768f)
                                }
                            }
                            codec.releaseOutputBuffer(outputIndex, false)
                            if ((info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM) != 0) {
                                outputEnded = true
                            }
                        }
                    }
                }

                if (floatBuffer.position() > 0) {
                    stream.write(bytes, 0, floatBuffer.position())
                }
                stream.flush()
            }

            if (sampleRate <= 0 || channels <= 0) {
                throw IOException("Decoder returned an invalid PCM format.")
            }
            return PcmFormat(sampleRate, channels)
        } finally {
            try { codec?.stop() } catch (_: Exception) {}
            try { codec?.release() } catch (_: Exception) {}
            extractor.release()
        }
    }
}
