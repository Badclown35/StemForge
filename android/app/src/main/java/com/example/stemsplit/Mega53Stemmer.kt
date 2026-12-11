package com.example.stemsplit

import android.app.ActivityManager
import android.content.Context
import android.os.StatFs
import ai.onnxruntime.OnnxTensor
import ai.onnxruntime.OrtEnvironment
import ai.onnxruntime.OrtSession
import java.io.File
import java.io.FileOutputStream
import java.io.RandomAccessFile
import java.io.OutputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.FloatBuffer
import java.nio.channels.FileChannel
import kotlin.math.PI
import kotlin.math.ceil
import kotlin.math.max
import kotlin.math.min
import kotlin.math.cos

/**
 * Experimental waveform inference for the published MVSep Mega 53 ONNX export.
 *
 * This implementation writes only the selected non-vocal outputs. Accumulators
 * are disk-backed mapped files so twelve song-length float stems are not kept
 * as twelve large Kotlin heap arrays.
 */
class Mega53Stemmer(private val context: Context) {

    fun interface ProgressListener {
        fun onProgress(message: String, progress: Float)
    }

    private data class StemAccumulator(
        val name: String,
        val tempFile: File,
        val mapped: java.nio.MappedByteBuffer,
        val samples: FloatBuffer
    )

    fun separate(
        inputFile: File,
        outputDir: File,
        selectedNames: List<String> = Mega53ModelStore.DEFAULT_INSTRUMENTS,
        listener: ProgressListener
    ): List<File> {
        require(inputFile.isFile) { "Input audio file not found." }
        val selectedIndices = Mega53ModelStore.selectedOutputIndices(selectedNames)
        val modelFile = Mega53ModelStore.modelFile(context)
        require(Mega53ModelStore.isValidModel(modelFile)) {
            "Mega 53 model is not installed or failed SHA-256 validation."
        }

        // Check before decoding: the decoder allocates temporary PCM buffers.
        // 9 GB free was an unrealistic gate on 12 GB phones; the inference path
        // uses one CPU thread and disk-backed stem accumulators.
        val memory = context.getSystemService(Context.ACTIVITY_SERVICE) as ActivityManager
        val memoryInfo = ActivityManager.MemoryInfo()
        memory.getMemoryInfo(memoryInfo)
        val minimumFreeRam = 5L * 1024L * 1024L * 1024L
        require(!memoryInfo.lowMemory && memoryInfo.availMem >= minimumFreeRam) {
            "Mega 53 needs about 5 GB of currently available physical RAM. " +
                "Close memory-heavy apps and retry; virtual RAM is not counted."
        }

        listener.onProgress("Decoding audio for Mega 53…", 0.03f)
        val decoded = OnnxStemmer(context).decodeForMega53(inputFile.absolutePath)
        require(decoded.length > 0) { "The selected audio file contains no samples." }
        // The decoder's temporary ShortArrays are now unreachable; collect them
        // before creating ONNX tensors and mapped output buffers.
        System.gc()

        outputDir.mkdirs()
        val workDir = File(outputDir, ".mega53-work").apply {
            if (exists()) deleteRecursively()
            mkdirs()
        }

        val border = Mega53ModelStore.CHUNK_SAMPLES / 2
        val chunkSize = Mega53ModelStore.CHUNK_SAMPLES
        val stride = chunkSize / 2
        val paddedLength = decoded.length + 2 * border
        val chunkCount = max(1, ceil((paddedLength - chunkSize).toDouble() / stride).toInt() + 1)
        val fullLength = (chunkCount - 1) * stride + chunkSize
        val accumulatorBytes = 2L * fullLength.toLong() * Float.SIZE_BYTES
        require(accumulatorBytes <= Int.MAX_VALUE.toLong()) {
            "This song is too long for the current mapped-output format."
        }

        val outputBytes = selectedNames.size.toLong() * accumulatorBytes
        val wavBytes = selectedNames.size.toLong() * decoded.length.toLong() * 4L + 44L * selectedNames.size
        val availableStorage = StatFs(outputDir.absolutePath).availableBytes
        require(availableStorage >= outputBytes + wavBytes + 256L * 1024L * 1024L) {
            "Not enough free storage for the temporary stems and WAV exports."
        }

        val accumulators = mutableListOf<StemAccumulator>()
        var session: OrtSession? = null
        var sessionOptions: OrtSession.SessionOptions? = null
        try {
            for (name in selectedNames) {
                val temp = File(workDir, "$name.f32")
                val random = RandomAccessFile(temp, "rw")
                random.setLength(accumulatorBytes)
                val mapped = random.channel.use { channel ->
                    channel.map(FileChannel.MapMode.READ_WRITE, 0L, accumulatorBytes)
                }
                mapped.order(ByteOrder.LITTLE_ENDIAN)
                accumulators += StemAccumulator(name, temp, mapped, mapped.asFloatBuffer())
            }

            listener.onProgress("Loading Mega 53 model…", 0.08f)
            sessionOptions = OrtSession.SessionOptions().apply {
                setIntraOpNumThreads(1)
                setOptimizationLevel(OrtSession.SessionOptions.OptLevel.BASIC_OPT)
                setCPUArenaAllocator(false)
            }
            val env = OrtEnvironment.getEnvironment()
            session = env.createSession(modelFile.absolutePath, sessionOptions)

            val window = FloatArray(chunkSize) { index ->
                (0.5 * (1.0 - cos(2.0 * PI * index.toDouble() / chunkSize))).toFloat()
            }
            val weight = FloatArray(fullLength)
            val inputShape = longArrayOf(1L, 2L, chunkSize.toLong())
            val inputBuffer = FloatArray(2 * chunkSize)
            val stemStride = 2 * chunkSize

            for (chunk in 0 until chunkCount) {
                val start = chunk * stride
                inputBuffer.fill(0f)
                val sourceStart = start - border
                val sourceEnd = sourceStart + chunkSize
                val copyStart = max(0, sourceStart)
                val copyEnd = min(decoded.length, sourceEnd)
                if (copyEnd > copyStart) {
                    val destinationOffset = copyStart - sourceStart
                    val copyLength = copyEnd - copyStart
                    for (channel in 0..1) {
                        val source = decoded.samples[min(channel, decoded.samples.lastIndex)]
                        System.arraycopy(
                            source, copyStart,
                            inputBuffer, channel * chunkSize + destinationOffset,
                            copyLength
                        )
                    }
                }

                val inputTensor = OnnxTensor.createTensor(
                    env,
                    FloatBuffer.wrap(inputBuffer),
                    inputShape
                )
                val result = try {
                    session.run(mapOf(Mega53ModelStore.INPUT_NAME to inputTensor))
                } finally {
                    inputTensor.close()
                }

                result.use { outputs ->
                    require(outputs.size() > 0 && outputs[0] is OnnxTensor) {
                        "Mega 53 returned no output tensor."
                    }
                    val tensor = outputs[0] as OnnxTensor
                    val shape = tensor.info.shape
                    require(
                        shape.contentEquals(
                            longArrayOf(1L, Mega53ModelStore.OUTPUT_NAMES.size.toLong(), 2L, chunkSize.toLong())
                        )
                    ) { "Mega 53 returned an unexpected tensor shape: ${shape.contentToString()}" }

                    val output = tensor.floatBuffer
                    for (sample in 0 until chunkSize) {
                        weight[start + sample] += window[sample]
                    }

                    for (selectedPosition in selectedIndices.indices) {
                        val stemIndex = selectedIndices[selectedPosition]
                        val accumulator = accumulators[selectedPosition].samples
                        val outputStemBase = stemIndex * stemStride
                        for (channel in 0..1) {
                            val outputBase = outputStemBase + channel * chunkSize
                            val accumulatorBase = channel * fullLength + start
                            for (sample in 0 until chunkSize) {
                                val targetIndex = accumulatorBase + sample
                                val value = output.get(outputBase + sample) * window[sample]
                                accumulator.put(
                                    targetIndex,
                                    accumulator.get(targetIndex) + value
                                )
                            }
                        }
                    }
                }

                listener.onProgress(
                    "Separating instruments: ${chunk + 1}/$chunkCount",
                    0.12f + 0.70f * (chunk + 1).toFloat() / chunkCount
                )
            }

            listener.onProgress("Writing instrument WAV files…", 0.84f)
            val outputs = mutableListOf<File>()
            for ((index, accumulator) in accumulators.withIndex()) {
                accumulator.mapped.force()
                val outputFile = File(outputDir, "${accumulator.name}.wav")
                writeMappedWav(
                    outputFile,
                    accumulator.samples,
                    weight,
                    border,
                    fullLength,
                    decoded.length,
                    Mega53ModelStore.SAMPLE_RATE
                )
                outputs += outputFile
                listener.onProgress(
                    "Writing ${accumulator.name}…",
                    0.84f + 0.15f * (index + 1).toFloat() / accumulators.size
                )
            }
            listener.onProgress("Mega 53 instrument separation complete.", 1f)
            return outputs
        } finally {
            try { session?.close() } catch (_: Exception) {}
            try { sessionOptions?.close() } catch (_: Exception) {}
            accumulators.forEach { it.mapped.force() }
            workDir.deleteRecursively()
        }
    }

    private fun writeMappedWav(
        file: File,
        samples: FloatBuffer,
        weights: FloatArray,
        sourceOffset: Int,
        fullLength: Int,
        length: Int,
        sampleRate: Int
    ) {
        val dataLength = length.toLong() * 2L * 2L
        FileOutputStream(file).use { output ->
            writeWavHeader(output, 2, sampleRate, 16, dataLength)
            val bytes = ByteArray(64 * 1024)
            var position = 0
            for (sample in 0 until length) {
                val sourceIndex = sourceOffset + sample
                val weight = max(weights[sourceIndex], 1e-8f)
                for (channel in 0..1) {
                    val value = samples.get(channel * fullLength + sourceIndex) / weight
                    val pcm = min(max(value * 32767f, -32768f), 32767f).toInt()
                    bytes[position++] = (pcm and 0xff).toByte()
                    bytes[position++] = ((pcm shr 8) and 0xff).toByte()
                    if (position >= bytes.size - 4) {
                        output.write(bytes, 0, position)
                        position = 0
                    }
                }
            }
            if (position > 0) output.write(bytes, 0, position)
            output.flush()
        }
    }

    private fun writeWavHeader(
        output: OutputStream,
        channels: Int,
        sampleRate: Int,
        bitsPerSample: Int,
        dataLength: Long
    ) {
        val riffLength = dataLength + 36L
        val byteRate = sampleRate * channels * bitsPerSample / 8
        val header = ByteArray(44)
        val riff = byteArrayOf(0x52, 0x49, 0x46, 0x46)
        val wave = byteArrayOf(0x57, 0x41, 0x56, 0x45)
        val fmt = byteArrayOf(0x66, 0x6d, 0x74, 0x20)
        val data = byteArrayOf(0x64, 0x61, 0x74, 0x61)
        System.arraycopy(riff, 0, header, 0, 4)
        putIntLE(header, 4, riffLength)
        System.arraycopy(wave, 0, header, 8, 4)
        System.arraycopy(fmt, 0, header, 12, 4)
        putIntLE(header, 16, 16L)
        putShortLE(header, 20, 1)
        putShortLE(header, 22, channels)
        putIntLE(header, 24, sampleRate.toLong())
        putIntLE(header, 28, byteRate.toLong())
        putShortLE(header, 32, channels * bitsPerSample / 8)
        putShortLE(header, 34, bitsPerSample)
        System.arraycopy(data, 0, header, 36, 4)
        putIntLE(header, 40, dataLength)
        output.write(header)
    }

    private fun putIntLE(target: ByteArray, offset: Int, value: Long) {
        for (index in 0..3) {
            target[offset + index] = ((value shr (8 * index)) and 0xffL).toByte()
        }
    }

    private fun putShortLE(target: ByteArray, offset: Int, value: Int) {
        target[offset] = (value and 0xff).toByte()
        target[offset + 1] = ((value shr 8) and 0xff).toByte()
    }
}
