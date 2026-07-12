package com.example.stemsplit

import android.content.Context
import android.media.AudioFormat
import android.media.MediaCodec
import android.media.MediaExtractor
import android.media.MediaFormat
import android.os.SystemClock
import android.util.Log
import ai.onnxruntime.OnnxTensor
import ai.onnxruntime.OrtEnvironment
import ai.onnxruntime.OrtSession
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.io.OutputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.FloatBuffer
import kotlin.math.max
import kotlin.math.min

private const val TAG = "OnnxStemmer"
private const val SAMPLE_RATE = 44100
private const val N_CHANNELS = 2
private const val N_SAMPLES = 343980 // Model input segment length
private const val OVERLAP = N_SAMPLES / 4 // 85995
private const val STRIDE = N_SAMPLES - OVERLAP // 257985

class OnnxStemmer(private val context: Context) {

    interface ProgressListener {
        fun onProgress(message: String, progress: Float)
    }

    class StemsData(
        val drums: Array<FloatArray>? = null,
        val bass: Array<FloatArray>? = null,
        val other: Array<FloatArray>? = null,
        val vocals: Array<FloatArray>? = null,
        val instrumental: Array<FloatArray>? = null
    )

    /**
     * Separates the input audio file into stems offline.
     */
    fun separate(inputPath: String, outputDir: String, mode: String, listener: ProgressListener) {
        val env = OrtEnvironment.getEnvironment()
        var session: OrtSession? = null
        
        try {
            listener.onProgress("Initializing audio decoder...", 0.05f)
            val decodedAudio = decodeAudioFile(inputPath)
            val channels = decodedAudio.channels
            val originalSamples = decodedAudio.samples // Shape: [channels][samples]
            val totalLen = decodedAudio.length
            
            // Reclaim temporary memory allocated during decoding (ShortArrays, lists)
            System.gc()
            
            listener.onProgress("Preparing ONNX model...", 0.15f)
            val modelPath = copyModelFromAssets("htdemucs_v4.onnx")
            val options = OrtSession.SessionOptions().apply {
                setIntraOpNumThreads(1) // Single-threaded execution to prevent parallel memory allocations
                setOptimizationLevel(OrtSession.SessionOptions.OptLevel.BASIC_OPT)
                setCPUArenaAllocator(false) // Force ONNX Runtime to free CPU memory immediately instead of pooling it
            }
            session = env.createSession(modelPath, options)
            
            listener.onProgress("Processing audio...", 0.25f)
            val stems = runInference(env, session, originalSamples, totalLen, mode, listener)
            
            listener.onProgress("Writing output WAV files...", 0.85f)
            val outputFolder = File(outputDir)
            if (!outputFolder.exists()) {
                outputFolder.mkdirs()
            }
            
            if (mode == "2-stem") {
                // Vocals
                val vocalsFile = File(outputFolder, "vocals.wav")
                saveWavFile(vocalsFile, stems.vocals!!, totalLen, SAMPLE_RATE)
                
                // Instrumental = Sum of Drums + Bass + Other (summed during overlap-add to save heap memory)
                val instrumentalFile = File(outputFolder, "instrumental.wav")
                saveWavFile(instrumentalFile, stems.instrumental!!, totalLen, SAMPLE_RATE)
            } else if (mode == "4-stem") {
                val drumsFile = File(outputFolder, "drums.wav")
                val bassFile = File(outputFolder, "bass.wav")
                val otherFile = File(outputFolder, "other.wav")
                val vocalsFile = File(outputFolder, "vocals.wav")
                
                saveWavFile(drumsFile, stems.drums!!, totalLen, SAMPLE_RATE)
                saveWavFile(bassFile, stems.bass!!, totalLen, SAMPLE_RATE)
                saveWavFile(otherFile, stems.other!!, totalLen, SAMPLE_RATE)
                saveWavFile(vocalsFile, stems.vocals!!, totalLen, SAMPLE_RATE)
            }
            
            listener.onProgress("Separation completed successfully!", 1.0f)
            
        } catch (e: Exception) {
            Log.e(TAG, "Separation error", e)
            throw e
        } finally {
            session?.close()
            System.gc() // Trigger GC to reclaim native/ONNX session memory
        }
    }

    private fun copyModelFromAssets(modelName: String): String {
        val cacheFile = File(context.cacheDir, modelName)
        if (!cacheFile.exists() || cacheFile.length() == 0L) {
            Log.d(TAG, "Copying model from assets to cache: htdemucs.onnx")
            val assetName = "htdemucs.onnx"
            try {
                context.assets.open(assetName).use { input ->
                    FileOutputStream(cacheFile).use { output ->
                        val buffer = ByteArray(1024 * 1024) // 1MB buffer
                        var read: Int
                        while (input.read(buffer).also { read = it } != -1) {
                            output.write(buffer, 0, read)
                        }
                        output.flush()
                    }
                }
                Log.d(TAG, "Model copied successfully to cache")
            } catch (e: Exception) {
                Log.e(TAG, "Failed to copy model asset", e)
                if (cacheFile.exists()) cacheFile.delete()
                throw e
            }
        }
        return cacheFile.absolutePath
    }

    private fun runInference(
        env: OrtEnvironment,
        session: OrtSession,
        mix: Array<FloatArray>,
        totalLen: Int,
        mode: String,
        listener: ProgressListener
    ): StemsData {
        val nChunks = max(1, (totalLen + STRIDE - 1) / STRIDE)
        
        // Window function
        val window = makeTransitionWindow(N_SAMPLES, 0.25f)
        
        // Accumulators optimized by separation mode to reduce peak memory usage
        val outVocals = Array(N_CHANNELS) { FloatArray(totalLen) }
        val outInstrumental = if (mode == "2-stem") Array(N_CHANNELS) { FloatArray(totalLen) } else null
        
        val outDrums = if (mode == "4-stem") Array(N_CHANNELS) { FloatArray(totalLen) } else null
        val outBass = if (mode == "4-stem") Array(N_CHANNELS) { FloatArray(totalLen) } else null
        val outOther = if (mode == "4-stem") Array(N_CHANNELS) { FloatArray(totalLen) } else null
        
        val weight = FloatArray(totalLen)
        
        // Input tensor buffer
        val inputShape = longArrayOf(1, N_CHANNELS.toLong(), N_SAMPLES.toLong())
        val flatInputBuffer = FloatArray(N_CHANNELS * N_SAMPLES)
        
        val t0 = SystemClock.elapsedRealtime()
        
        for (i in 0 until nChunks) {
            val start = i * STRIDE
            val end = min(start + N_SAMPLES, totalLen)
            val chunkLen = end - start
            
            // Fill flatInputBuffer with NCHW layout: Left channel first, then Right channel
            flatInputBuffer.fill(0f)
            val mixChannels = mix.size
            for (c in 0 until N_CHANNELS) {
                val mixC = if (c < mixChannels) mix[c] else mix[0]
                val offset = c * N_SAMPLES
                for (s in 0 until chunkLen) {
                    flatInputBuffer[offset + s] = mixC[start + s]
                }
            }
            
            // Run ONNX Session
            val floatBuffer = FloatBuffer.wrap(flatInputBuffer)
            val mixTensor = OnnxTensor.createTensor(env, floatBuffer, inputShape)
            
            val output = session.run(mapOf("mix" to mixTensor))
            val outputTensor = output[0] as OnnxTensor
            val size = outputTensor.info.shape.reduce { acc, l -> acc * l }.toInt()
            val flatOutput = FloatArray(size)
            outputTensor.floatBuffer.get(flatOutput)
            
            mixTensor.close()
            output.close()
            
            // Overlap-add accumulation for stems
            val wLimit = min(chunkLen, N_SAMPLES)
            for (c in 0 until N_CHANNELS) {
                val offChan = c * N_SAMPLES
                for (s in 0 until wLimit) {
                    val w = window[s]
                    
                    val idxVoc   = 3 * (2 * N_SAMPLES) + offChan + s
                    outVocals[c][start + s] += flatOutput[idxVoc] * w
                    
                    if (mode == "2-stem") {
                        val idxDrums = 0 * (2 * N_SAMPLES) + offChan + s
                        val idxBass  = 1 * (2 * N_SAMPLES) + offChan + s
                        val idxOther = 2 * (2 * N_SAMPLES) + offChan + s
                        // Sum up drums, bass, other directly on-the-fly to instrumental to save ~250MB heap RAM
                        outInstrumental!![c][start + s] += (flatOutput[idxDrums] + flatOutput[idxBass] + flatOutput[idxOther]) * w
                    } else {
                        val idxDrums = 0 * (2 * N_SAMPLES) + offChan + s
                        val idxBass  = 1 * (2 * N_SAMPLES) + offChan + s
                        val idxOther = 2 * (2 * N_SAMPLES) + offChan + s
                        
                        outDrums!![c][start + s]  += flatOutput[idxDrums] * w
                        outBass!![c][start + s]   += flatOutput[idxBass] * w
                        outOther!![c][start + s]  += flatOutput[idxOther] * w
                    }
                }
            }
            
            for (s in 0 until wLimit) {
                weight[start + s] += window[s]
            }
            
            val progress = 0.25f + 0.55f * (i + 1) / nChunks
            val elapsedSec = (SystemClock.elapsedRealtime() - t0) / 1000f
            listener.onProgress("Processing segment ${i + 1}/$nChunks (${elapsedSec.toInt()}s elapsed)", progress)
        }
        
        // Normalize by accumulated weights
        for (s in 0 until totalLen) {
            val w = max(weight[s], 1e-8f)
            for (c in 0 until N_CHANNELS) {
                outVocals[c][s] /= w
                if (mode == "2-stem") {
                    outInstrumental!![c][s] /= w
                } else {
                    outDrums!![c][s]  /= w
                    outBass!![c][s]   /= w
                    outOther!![c][s]  /= w
                }
            }
        }
        
        return StemsData(
            drums = outDrums,
            bass = outBass,
            other = outOther,
            vocals = outVocals,
            instrumental = outInstrumental
        )
    }

    private fun makeTransitionWindow(segment: Int, overlapFrac: Float): FloatArray {
        val transition = (segment * overlapFrac).toInt()
        val window = FloatArray(segment) { 1.0f }
        for (i in 0 until transition) {
            val ratio = i.toFloat() / transition
            window[i] = ratio
            window[segment - 1 - i] = ratio
        }
        return window
    }

    class DecodedAudio(val channels: Int, val samples: Array<FloatArray>, val length: Int)

    private fun decodeAudioFile(path: String): DecodedAudio {
        val extractor = MediaExtractor()
        try {
            extractor.setDataSource(path)
        } catch (e: Exception) {
            throw IOException("Failed to set data source for audio extractor: $path", e)
        }

        var trackIndex = -1
        var format: MediaFormat? = null
        for (i in 0 until extractor.trackCount) {
            val mime = extractor.getTrackFormat(i).getString(MediaFormat.KEY_MIME) ?: ""
            if (mime.startsWith("audio/")) {
                trackIndex = i
                format = extractor.getTrackFormat(i)
                break
            }
        }

        if (trackIndex == -1 || format == null) {
            extractor.release()
            throw IllegalArgumentException("No audio track found in file: $path")
        }

        extractor.selectTrack(trackIndex)
        
        val sampleRate = format.getInteger(MediaFormat.KEY_SAMPLE_RATE)
        val channels = format.getInteger(MediaFormat.KEY_CHANNEL_COUNT)

        // Try direct PCM Float encoding configuration, fall back to default if unsupported
        format.setInteger(MediaFormat.KEY_PCM_ENCODING, AudioFormat.ENCODING_PCM_16BIT)

        val decoderName = format.getString(MediaFormat.KEY_MIME) ?: ""
        val codec = MediaCodec.createDecoderByType(decoderName)
        codec.configure(format, null, null, 0)
        codec.start()

        val info = MediaCodec.BufferInfo()
        var isExtractorDone = false
        var isDecoderDone = false
        
        // We will collect raw 16-bit PCM bytes and convert later
        val tempBuffer = ArrayList<ShortArray>()
        var totalShortCount = 0

        var watchdogCounter = 0
        val maxWatchdogLoops = 150000

        try {
            while (!isDecoderDone) {
                watchdogCounter++
                if (watchdogCounter > maxWatchdogLoops) {
                    throw IOException("MediaCodec decoding timed out (stuck in infinite loop on track $path).")
                }

                var workDone = false

                if (!isExtractorDone) {
                    val inputBufferId = codec.dequeueInputBuffer(1000)
                    if (inputBufferId >= 0) {
                        val inputBuffer = codec.getInputBuffer(inputBufferId)!!
                        val sampleSize = extractor.readSampleData(inputBuffer, 0)
                        if (sampleSize < 0) {
                            codec.queueInputBuffer(inputBufferId, 0, 0, 0L, MediaCodec.BUFFER_FLAG_END_OF_STREAM)
                            isExtractorDone = true
                        } else {
                            val presentationTimeUs = extractor.sampleTime
                            codec.queueInputBuffer(inputBufferId, 0, sampleSize, presentationTimeUs, 0)
                            extractor.advance()
                        }
                        workDone = true
                    }
                }

                val outputBufferId = codec.dequeueOutputBuffer(info, 1000)
                if (outputBufferId >= 0) {
                    if (info.size > 0) {
                        val outputBuffer = codec.getOutputBuffer(outputBufferId)!!
                        outputBuffer.order(ByteOrder.LITTLE_ENDIAN)
                        
                        val shortBuffer = outputBuffer.asShortBuffer()
                        val shorts = ShortArray(shortBuffer.remaining())
                        shortBuffer.get(shorts)
                        tempBuffer.add(shorts)
                        totalShortCount += shorts.size
                    }
                    codec.releaseOutputBuffer(outputBufferId, false)
                    if ((info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM) != 0) {
                        isDecoderDone = true
                    }
                    workDone = true
                } else if (outputBufferId == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED) {
                    workDone = true
                }

                // Yield CPU if no buffer was read or produced to prevent tight infinite loop
                if (!workDone) {
                    Thread.sleep(5)
                }
            }
        } catch (e: Exception) {
            Log.e(TAG, "Exception during MediaCodec audio decoding", e)
            throw IOException("MediaCodec decoding failed: ${e.localizedMessage}", e)
        } finally {
            try {
                codec.stop()
            } catch (ignored: Exception) {}
            try {
                codec.release()
            } catch (ignored: Exception) {}
            try {
                extractor.release()
            } catch (ignored: Exception) {}
        }

        // Flatten shorts into channels
        val rawShorts = ShortArray(totalShortCount)
        var writePos = 0
        for (buf in tempBuffer) {
            System.arraycopy(buf, 0, rawShorts, writePos, buf.size)
            writePos += buf.size
        }

        val originalSamplesCount = totalShortCount / channels
        
        // Convert to Float channels
        val decodedSamples = Array(channels) { FloatArray(originalSamplesCount) }
        for (i in 0 until originalSamplesCount) {
            for (c in 0 until channels) {
                val shortVal = rawShorts[i * channels + c]
                decodedSamples[c][i] = shortVal.toFloat() / 32768.0f
            }
        }

        // Resample to 44.1kHz if necessary (simple linear resampling)
        return if (sampleRate != SAMPLE_RATE) {
            Log.d(TAG, "Resampling input from $sampleRate Hz to $SAMPLE_RATE Hz")
            val targetLen = (originalSamplesCount.toDouble() * SAMPLE_RATE / sampleRate).toInt()
            val resampled = Array(channels) { FloatArray(targetLen) }
            for (c in 0 until channels) {
                val source = decodedSamples[c]
                val dest = resampled[c]
                for (i in 0 until targetLen) {
                    val srcIndex = i.toDouble() * sampleRate / SAMPLE_RATE
                    val indexLow = srcIndex.toInt()
                    val indexHigh = min(indexLow + 1, originalSamplesCount - 1)
                    val weight = (srcIndex - indexLow).toFloat()
                    dest[i] = source[indexLow] * (1.0f - weight) + source[indexHigh] * weight
                }
            }
            DecodedAudio(channels, resampled, targetLen)
        } else {
            DecodedAudio(channels, decodedSamples, originalSamplesCount)
        }
    }

    private fun saveWavFile(file: File, samples: Array<FloatArray>, length: Int, sampleRate: Int) {
        val totalAudioLen = length.toLong() * N_CHANNELS * 2 // 16-bit stereo = 4 bytes per sample frame
        FileOutputStream(file).use { out ->
            writeWavHeader(out, N_CHANNELS, sampleRate, 16, totalAudioLen)
            
            // Buffer to write samples in blocks
            val buffer = ByteArray(4096)
            var bufferPos = 0
            
            for (s in 0 until length) {
                for (c in 0 until N_CHANNELS) {
                    // Normalize and clamp float sample to 16-bit short
                    val fVal = samples[c][s]
                    val shortVal = min(max(fVal * 32767.0f, -32768.0f), 32767.0f).toInt().toShort()
                    
                    // Write little-endian bytes
                    buffer[bufferPos++] = (shortVal.toInt() and 0xFF).toByte()
                    buffer[bufferPos++] = ((shortVal.toInt() shr 8) and 0xFF).toByte()
                    
                    if (bufferPos >= buffer.size) {
                        out.write(buffer, 0, bufferPos)
                        bufferPos = 0
                    }
                }
            }
            if (bufferPos > 0) {
                out.write(buffer, 0, bufferPos)
            }
            out.flush()
        }
    }

    private fun writeWavHeader(out: OutputStream, channels: Int, sampleRate: Int, bitsPerSample: Int, totalAudioLen: Long) {
        val totalDataLen = totalAudioLen + 36
        val byteRate = sampleRate * channels * bitsPerSample / 8
        val header = ByteArray(44)
        header[0] = 'R'.code.toByte() // RIFF
        header[1] = 'I'.code.toByte()
        header[2] = 'F'.code.toByte()
        header[3] = 'F'.code.toByte()
        header[4] = (totalDataLen and 0xff).toByte()
        header[5] = ((totalDataLen shr 8) and 0xff).toByte()
        header[6] = ((totalDataLen shr 16) and 0xff).toByte()
        header[7] = ((totalDataLen shr 24) and 0xff).toByte()
        header[8] = 'W'.code.toByte() // WAVE
        header[9] = 'A'.code.toByte()
        header[10] = 'V'.code.toByte()
        header[11] = 'E'.code.toByte()
        header[12] = 'f'.code.toByte() // 'fmt ' chunk
        header[13] = 'm'.code.toByte()
        header[14] = 't'.code.toByte()
        header[15] = ' '.code.toByte()
        header[16] = 16 // size of chunk
        header[17] = 0
        header[18] = 0
        header[19] = 0
        header[20] = 1 // format = 1 (PCM)
        header[21] = 0
        header[22] = channels.toByte()
        header[23] = 0
        header[24] = (sampleRate and 0xff).toByte()
        header[25] = ((sampleRate shr 8) and 0xff).toByte()
        header[26] = ((sampleRate shr 16) and 0xff).toByte()
        header[27] = ((sampleRate shr 24) and 0xff).toByte()
        header[28] = (byteRate and 0xff).toByte()
        header[29] = ((byteRate shr 8) and 0xff).toByte()
        header[30] = ((byteRate shr 16) and 0xff).toByte()
        header[31] = ((byteRate shr 24) and 0xff).toByte()
        header[32] = (channels * bitsPerSample / 8).toByte() // block align
        header[33] = 0
        header[34] = bitsPerSample.toByte()
        header[35] = 0
        header[36] = 'd'.code.toByte() // 'data' chunk
        header[37] = 'a'.code.toByte()
        header[38] = 't'.code.toByte()
        header[39] = 'a'.code.toByte()
        header[40] = (totalAudioLen and 0xff).toByte()
        header[41] = ((totalAudioLen shr 8) and 0xff).toByte()
        header[42] = ((totalAudioLen shr 16) and 0xff).toByte()
        header[43] = ((totalAudioLen shr 24) and 0xff).toByte()
        out.write(header, 0, 44)
    }
}
