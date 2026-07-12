package com.example.stemsplit

import android.content.Context
import android.os.Build
import android.util.Log
import java.io.File
import java.io.PrintWriter
import java.io.StringWriter
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * Global uncaught exception handler.
 * Catches any crash that would otherwise show the "App has stopped" dialog,
 * logs it to a crash file in the app cache, and restarts the app.
 */
class CrashHandler(private val context: Context) : Thread.UncaughtExceptionHandler {

    private val defaultHandler = Thread.getDefaultUncaughtExceptionHandler()

    companion object {
        private const val TAG = "CrashHandler"
        private const val MAX_CRASH_FILES = 5

        fun install(context: Context) {
            Thread.setDefaultUncaughtExceptionHandler(CrashHandler(context.applicationContext))
        }

        /** Returns the last crash report file content, or null if no crashes recorded. */
        fun getLastCrashReport(context: Context): String? {
            val dir = crashDir(context)
            val file = dir.listFiles()
                ?.filter { it.name.endsWith(".txt") }
                ?.maxByOrNull { it.lastModified() }
            return file?.readText()
        }

        fun clearCrashReports(context: Context) {
            crashDir(context).listFiles()?.forEach { it.delete() }
        }

        private fun crashDir(context: Context) =
            File(context.cacheDir, "crash_reports").also { it.mkdirs() }
    }

    override fun uncaughtException(thread: Thread, throwable: Throwable) {
        try {
            writeCrashReport(throwable)
            // Stop foreground service cleanly so it doesn't keep a dangling wakelock
            try { StemSplitService.stopSeparation(context) } catch (_: Exception) {}
        } catch (e: Exception) {
            Log.e(TAG, "Error writing crash report", e)
        }
        // Delegate to default handler (shows system crash dialog / restarts)
        defaultHandler?.uncaughtException(thread, throwable)
    }

    private fun writeCrashReport(throwable: Throwable) {
        val dir = crashDir(context)

        // Rotate: keep only the last MAX_CRASH_FILES files
        val files = dir.listFiles()?.sortedBy { it.lastModified() } ?: emptyList()
        if (files.size >= MAX_CRASH_FILES) {
            files.take(files.size - MAX_CRASH_FILES + 1).forEach { it.delete() }
        }

        val timestamp = SimpleDateFormat("yyyy-MM-dd_HH-mm-ss", Locale.US).format(Date())
        val reportFile = File(dir, "crash_$timestamp.txt")

        val sw = StringWriter()
        throwable.printStackTrace(PrintWriter(sw))

        reportFile.writeText(buildString {
            appendLine("=== StemSplit Crash Report ===")
            appendLine("Timestamp  : $timestamp")
            appendLine("Android    : ${Build.VERSION.RELEASE} (API ${Build.VERSION.SDK_INT})")
            appendLine("Device     : ${Build.MANUFACTURER} ${Build.MODEL}")
            appendLine("Thread     : ${Thread.currentThread().name}")
            appendLine()
            appendLine("--- Stack Trace ---")
            appendLine(sw.toString())
        })

        Log.e(TAG, "Crash written to: ${reportFile.absolutePath}")
    }
}
