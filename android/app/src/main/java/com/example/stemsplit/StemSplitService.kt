package com.example.stemsplit

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.ContentValues
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.IBinder
import android.os.PowerManager
import android.provider.MediaStore
import android.util.Log
import androidx.core.app.NotificationCompat
import androidx.documentfile.provider.DocumentFile
import java.io.File
import java.io.FileInputStream
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch

/**
 * Foreground Service that runs ONNX-based stem separation.
 *
 * Architecture:
 *   UI ──startForegroundService(ACTION_START)──▶ StemSplitService ──LocalBroadcast──▶ UI
 *   UI ──startService(ACTION_STOP)           ──▶ StemSplitService (cancels job + stops self)
 *
 * Key guarantees:
 *  - WAKE_LOCK: prevents CPU from sleeping during multi-minute ONNX inference
 *  - SupervisorJob: service survives individual coroutine failure
 *  - START_NOT_STICKY: OS will NOT restart the service if killed — avoids zombie restarts
 *  - foregroundServiceType="mediaProcessing": required on Android 14+ for heavy CPU media work
 */
class StemSplitService : Service() {

    companion object {
        const val ACTION_START = "com.example.stemsplit.ACTION_START_SEPARATION"
        const val ACTION_STOP  = "com.example.stemsplit.ACTION_STOP_SEPARATION"

        // Intent extras for ACTION_START
        const val EXTRA_INPUT_PATH = "extra_input_path"
        const val EXTRA_OUTPUT_DIR = "extra_output_dir"
        const val EXTRA_MODE       = "extra_mode"
        const val EXTRA_CUSTOM_URI = "extra_custom_uri"

        // Broadcast actions sent back to the UI
        const val BROADCAST_PROGRESS = "com.example.stemsplit.BROADCAST_PROGRESS"
        const val BROADCAST_DONE     = "com.example.stemsplit.BROADCAST_DONE"

        // Broadcast extras
        const val EXTRA_PROGRESS_MSG = "progress_msg"
        const val EXTRA_PROGRESS_VAL = "progress_val"
        const val EXTRA_SUCCESS      = "success"
        const val EXTRA_ERROR_MSG    = "error_msg"

        private const val NOTIF_CHANNEL_ID = "stemsplit_separation"
        private const val NOTIF_ID         = 1001
        private const val TAG              = "StemSplitService"
        private const val WAKE_LOCK_TAG    = "StemSplit:SeparationWakeLock"

        /**
         * True while a separation job is running in this service.
         * The UI reads this on resume to decide whether to show the progress state.
         * Volatile so reads from the main thread always see the latest value.
         */
        @Volatile var isRunning: Boolean = false
            private set

        /** Last progress message — lets the UI restore state when re-opening the app. */
        @Volatile var lastProgressMessage: String = ""
            private set

        /** Last progress value (0..1) — lets the UI restore state when re-opening the app. */
        @Volatile var lastProgressValue: Float = 0f
            private set

        // Internal helpers to update the shared state
        internal fun updateProgress(msg: String, value: Float) {
            lastProgressMessage = msg
            lastProgressValue   = value
        }

        internal fun markStarted() {
            isRunning           = true
            lastProgressMessage = ""
            lastProgressValue   = 0f
        }

        internal fun markStopped() {
            isRunning = false
        }

        fun startSeparation(
            context: Context,
            inputPath: String,
            outputDir: String,
            mode: String,
            customOutputUri: String? = null
        ) {
            val intent = Intent(context, StemSplitService::class.java).apply {
                action = ACTION_START
                putExtra(EXTRA_INPUT_PATH, inputPath)
                putExtra(EXTRA_OUTPUT_DIR, outputDir)
                putExtra(EXTRA_MODE, mode)
                customOutputUri?.let { putExtra(EXTRA_CUSTOM_URI, it) }
            }
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                context.startForegroundService(intent)
            } else {
                context.startService(intent)
            }
        }

        fun stopSeparation(context: Context) {
            context.startService(Intent(context, StemSplitService::class.java).also {
                it.action = ACTION_STOP
            })
        }
    }

    private val serviceScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private var separationJob: Job? = null
    private var wakeLock: PowerManager.WakeLock? = null

    // ─── Lifecycle ────────────────────────────────────────────────────────────

    override fun onCreate() {
        super.onCreate()
        createNotificationChannel()
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            ACTION_START -> {
                val inputPath = intent.getStringExtra(EXTRA_INPUT_PATH) ?: run {
                    Log.e(TAG, "ACTION_START missing input path — stopping")
                    stopSelf(); return START_NOT_STICKY
                }
                val outputDir = intent.getStringExtra(EXTRA_OUTPUT_DIR) ?: run {
                    Log.e(TAG, "ACTION_START missing output dir — stopping")
                    stopSelf(); return START_NOT_STICKY
                }
                val mode      = intent.getStringExtra(EXTRA_MODE) ?: "2-stem"
                val customUri = intent.getStringExtra(EXTRA_CUSTOM_URI)

                markStarted()
                // Must call startForeground within 5 seconds of startForegroundService()
                startForeground(NOTIF_ID, buildNotification("Initializing…", 0, indeterminate = true))
                acquireWakeLock()
                runSeparation(inputPath, outputDir, mode, customUri)
            }
            ACTION_STOP -> {
                Log.d(TAG, "Received ACTION_STOP — cancelling job")
                separationJob?.cancel()
                markStopped()
                releaseWakeLock()
                stopForeground(STOP_FOREGROUND_REMOVE)
                stopSelf()
            }
        }
        return START_NOT_STICKY
    }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onDestroy() {
        super.onDestroy()
        releaseWakeLock()
        serviceScope.cancel()
    }

    // ─── Core work ───────────────────────────────────────────────────────────

    private fun runSeparation(
        inputPath: String,
        outputDir: String,
        mode: String,
        customOutputUri: String?
    ) {
        separationJob?.cancel()
        separationJob = serviceScope.launch {
            try {
                if (mode == "12-instrument") {
                    Mega53Stemmer(applicationContext).separate(
                        inputFile = File(inputPath),
                        outputDir = File(outputDir),
                        listener = Mega53Stemmer.ProgressListener { message, progress ->
                            updateProgress(message, progress)
                            updateNotification(message, (progress * 100).toInt())
                            broadcastProgress(message, progress)
                        }
                    )
                } else {
                    val modelFile = DemucsModelStore.ensureAvailable(
                        applicationContext,
                        listener = DemucsModelStore.ProgressListener { message, progress ->
                            updateProgress(message, progress * 0.12f)
                            updateNotification(message, (progress * 12f).toInt())
                            broadcastProgress(message, progress * 0.12f)
                        }
                    )
                    NativeInstrumentStemmer().separate(
                        inputFile = File(inputPath),
                        weightsFile = modelFile,
                        outputDir = File(outputDir),
                        instrumentalOnly = mode == "2-stem",
                        listener = NativeInstrumentStemmer.ProgressListener { message, progress ->
                            updateProgress(message, progress)
                            updateNotification(message, (progress * 100).toInt())
                            broadcastProgress(message, progress)
                        }
                    )
                }

                // Export stems to target destination
                if (customOutputUri != null) {
                    copyStemsToCustomFolder(applicationContext, File(outputDir), Uri.parse(customOutputUri), mode)
                } else {
                    copyStemsToDownloads(applicationContext, File(outputDir), mode)
                }

                Log.d(TAG, "Separation completed successfully")
                broadcastDone(success = true)
            } catch (e: Exception) {
                Log.e(TAG, "Separation failed", e)
                val msg = when {
                    e.message?.contains("memory", ignoreCase = true) == true ->
                        "Not enough memory. Try closing other apps and retrying."
                    e.message?.contains("ONNX", ignoreCase = true) == true ->
                        "Model error: ${e.localizedMessage}"
                    else -> e.localizedMessage ?: e.message ?: "Unknown error"
                }
                broadcastDone(success = false, errorMsg = msg)
            } finally {
                // Clean up input temp file
                try { File(inputPath).delete() } catch (_: Exception) {}
                markStopped()
                releaseWakeLock()
                stopForeground(STOP_FOREGROUND_REMOVE)
                stopSelf()
            }
        }
    }

    // ─── Wake Lock ──────────────────────────────────────────────────────────

    private fun acquireWakeLock() {
        try {
            val pm = getSystemService(Context.POWER_SERVICE) as PowerManager
            wakeLock = pm.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, WAKE_LOCK_TAG).apply {
                setReferenceCounted(false)
                acquire(90 * 60 * 1000L) // max 90 minutes
            }
            Log.d(TAG, "WakeLock acquired")
        } catch (e: Exception) {
            Log.w(TAG, "Failed to acquire WakeLock", e)
        }
    }

    private fun releaseWakeLock() {
        try {
            wakeLock?.let { if (it.isHeld) it.release() }
            wakeLock = null
            Log.d(TAG, "WakeLock released")
        } catch (e: Exception) {
            Log.w(TAG, "Error releasing WakeLock", e)
        }
    }

    // ─── Broadcast helpers ───────────────────────────────────────────────────

    private fun broadcastProgress(message: String, progress: Float) {
        sendBroadcast(Intent(BROADCAST_PROGRESS).apply {
            `package` = packageName   // restrict to our own app (security)
            putExtra(EXTRA_PROGRESS_MSG, message)
            putExtra(EXTRA_PROGRESS_VAL, progress)
        })
    }

    private fun broadcastDone(success: Boolean, errorMsg: String? = null) {
        sendBroadcast(Intent(BROADCAST_DONE).apply {
            `package` = packageName
            putExtra(EXTRA_SUCCESS, success)
            errorMsg?.let { putExtra(EXTRA_ERROR_MSG, it) }
        })
    }

    // ─── Notification ────────────────────────────────────────────────────────

    private fun createNotificationChannel() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val channel = NotificationChannel(
                NOTIF_CHANNEL_ID,
                "Stem Separation",
                NotificationManager.IMPORTANCE_LOW
            ).apply {
                description = "Shows progress while separating audio stems in the background"
                setShowBadge(false)
                enableVibration(false)
                enableLights(false)
            }
            getSystemService(NotificationManager::class.java).createNotificationChannel(channel)
        }
    }

    private fun buildNotification(message: String, progress: Int, indeterminate: Boolean = false): Notification {
        val tapIntent = PendingIntent.getActivity(
            this, 0,
            packageManager.getLaunchIntentForPackage(packageName),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        val stopIntent = PendingIntent.getService(
            this, 1,
            Intent(this, StemSplitService::class.java).apply { action = ACTION_STOP },
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        return NotificationCompat.Builder(this, NOTIF_CHANNEL_ID)
            .setContentTitle("StemSplit — Separating")
            .setContentText(message)
            .setSmallIcon(android.R.drawable.ic_media_play)
            .setContentIntent(tapIntent)
            .addAction(android.R.drawable.ic_menu_close_clear_cancel, "Cancel", stopIntent)
            .setOngoing(true)
            .setSilent(true)
            .setForegroundServiceBehavior(NotificationCompat.FOREGROUND_SERVICE_IMMEDIATE)
            .setProgress(100, progress, indeterminate)
            .build()
    }

    private fun updateNotification(message: String, progress: Int) {
        getSystemService(NotificationManager::class.java)
            .notify(NOTIF_ID, buildNotification(message, progress))
    }

    // ─── File export helpers ─────────────────────────────────────────────────

    private fun copyStemsToCustomFolder(
        context: Context,
        sourceDir: File,
        targetUri: Uri,
        mode: String
    ) {
        val stemNames = stemNamesList(mode)
        val docTree = DocumentFile.fromTreeUri(context, targetUri) ?: return
        for (name in stemNames) {
            val src = File(sourceDir, name)
            if (!src.exists()) { Log.w(TAG, "Stem not found: $name"); continue }
            try {
                docTree.findFile(name)?.delete()
                val dst = docTree.createFile("audio/wav", name) ?: continue
                context.contentResolver.openOutputStream(dst.uri)?.use { out ->
                    FileInputStream(src).use { inp -> inp.copyTo(out) }
                }
                Log.d(TAG, "Exported $name to custom folder")
            } catch (e: Exception) {
                Log.e(TAG, "Failed to copy $name to custom folder", e)
            }
        }
    }

    private fun copyStemsToDownloads(context: Context, sourceDir: File, mode: String) {
        val stemNames = stemNamesList(mode)
        for (name in stemNames) {
            val src = File(sourceDir, name)
            if (!src.exists()) { Log.w(TAG, "Stem not found: $name"); continue }
            try {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                    val values = ContentValues().apply {
                        put(MediaStore.Downloads.DISPLAY_NAME, name)
                        put(MediaStore.Downloads.MIME_TYPE, "audio/wav")
                        put(MediaStore.Downloads.RELATIVE_PATH, "Download/StemSplit")
                    }
                    val uri = context.contentResolver.insert(
                        MediaStore.Downloads.EXTERNAL_CONTENT_URI, values
                    ) ?: continue
                    context.contentResolver.openOutputStream(uri)?.use { out ->
                        FileInputStream(src).use { inp -> inp.copyTo(out) }
                    }
                } else {
                    val dst = File(
                        android.os.Environment.getExternalStoragePublicDirectory(
                            android.os.Environment.DIRECTORY_DOWNLOADS
                        ), "StemSplit/$name"
                    )
                    dst.parentFile?.mkdirs()
                    src.copyTo(dst, overwrite = true)
                }
                Log.d(TAG, "Exported $name to Downloads/StemSplit")
            } catch (e: Exception) {
                Log.e(TAG, "Failed to export $name to Downloads", e)
            }
        }
    }

    private fun stemNamesList(mode: String): List<String> =
        when (mode) {
            "2-stem" -> listOf("instrumental.wav")
            "12-instrument" -> Mega53ModelStore.DEFAULT_INSTRUMENTS.map { "$it.wav" }
            else -> listOf("drums.wav", "bass.wav", "other.wav")
        }
}
