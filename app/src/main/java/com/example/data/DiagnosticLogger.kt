package com.example.data

import android.content.Context
import android.service.notification.NotificationListenerService
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.concurrent.Callable
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors

/**
 * Lightweight, persistent diagnostic logger stored strictly on-device.
 * - Off by default; persisted across app/service restarts.
 * - Records entries ONLY while enabled.
 * - Writes strictly off the main thread on a dedicated single-thread executor.
 * - Keeps only the latest [MAX_ENTRIES] lines.
 * - Never records images, URIs, captions, titles, or alert text.
 */
object DiagnosticLogger {
    const val MAX_ENTRIES = 500
    private const val PREFS_NAME = "diagnostic_logger_prefs"
    private const val KEY_ENABLED = "diagnostic_logging_enabled"
    private const val LOG_FILE_NAME = "diagnostics_log.txt"

    private val lock = Any()
    private val writeExecutor: ExecutorService = Executors.newSingleThreadExecutor { runnable ->
        Thread(runnable, "eufyalert-diag-log").apply { isDaemon = true }
    }

    @Volatile
    internal var lastWriteThreadName: String? = null

    fun isEnabled(context: Context): Boolean {
        val prefs = context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        return prefs.getBoolean(KEY_ENABLED, false)
    }

    fun setEnabled(context: Context, enabled: Boolean) {
        val prefs = context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        prefs.edit().putBoolean(KEY_ENABLED, enabled).apply()
    }

    /**
     * Enqueues a log entry to be written off the main thread.
     * Returns false immediately (with no disk I/O) when diagnostic logging is disabled.
     */
    fun log(
        context: Context,
        category: String,
        message: String,
        timestampMillis: Long = System.currentTimeMillis()
    ): Boolean {
        val appContext = context.applicationContext
        if (!isEnabled(appContext)) return false
        val cleanCategory = category.replace('\n', ' ').replace('\r', ' ').trim()
        val cleanMessage = message.replace('\n', ' ').replace('\r', ' ').trim()
        writeExecutor.execute {
            val formatter = SimpleDateFormat("yyyy-MM-dd HH:mm:ss.SSS", Locale.US)
            val line = "${formatter.format(Date(timestampMillis))} [$cleanCategory] $cleanMessage"
            lastWriteThreadName = Thread.currentThread().name
            synchronized(lock) {
                val file = logFile(appContext)
                val existing = if (file.exists()) {
                    runCatching { file.readLines() }.getOrDefault(emptyList())
                } else {
                    emptyList()
                }
                val updated = (existing + line).let { lines ->
                    if (lines.size > MAX_ENTRIES) lines.takeLast(MAX_ENTRIES) else lines
                }
                val tmp = File(file.parentFile, "$LOG_FILE_NAME.tmp")
                runCatching {
                    tmp.writeText(updated.joinToString("\n"))
                    if (!tmp.renameTo(file)) {
                        file.writeText(updated.joinToString("\n"))
                        tmp.delete()
                    }
                }.onFailure {
                    tmp.delete()
                }
            }
        }
        return true
    }

    internal fun flush() {
        runCatching {
            writeExecutor.submit(Callable { Unit }).get()
        }
    }

    fun readEntries(context: Context): List<String> {
        val appContext = context.applicationContext
        return runCatching {
            writeExecutor.submit(Callable<List<String>> {
                synchronized(lock) {
                    val file = logFile(appContext)
                    if (!file.exists()) return@Callable emptyList()
                    runCatching {
                        file.readLines().filter { it.isNotBlank() }
                    }.getOrDefault(emptyList())
                }
            }).get()
        }.getOrDefault(emptyList())
    }

    fun readLogText(context: Context): String = readEntries(context).joinToString("\n")

    fun clear(context: Context) {
        val appContext = context.applicationContext
        lastWriteThreadName = null
        runCatching {
            writeExecutor.submit {
                synchronized(lock) {
                    val file = logFile(appContext)
                    if (file.exists()) {
                        runCatching { file.delete() }
                    }
                    val tmp = File(file.parentFile, "$LOG_FILE_NAME.tmp")
                    if (tmp.exists()) {
                        runCatching { tmp.delete() }
                    }
                }
            }.get()
        }
    }

    fun removalReasonName(reason: Int): String = when (reason) {
        NotificationListenerService.REASON_CLICK -> "REASON_CLICK"
        NotificationListenerService.REASON_CANCEL -> "REASON_CANCEL"
        NotificationListenerService.REASON_CANCEL_ALL -> "REASON_CANCEL_ALL"
        NotificationListenerService.REASON_ERROR -> "REASON_ERROR"
        NotificationListenerService.REASON_PACKAGE_CHANGED -> "REASON_PACKAGE_CHANGED"
        NotificationListenerService.REASON_USER_STOPPED -> "REASON_USER_STOPPED"
        NotificationListenerService.REASON_PACKAGE_BANNED -> "REASON_PACKAGE_BANNED"
        NotificationListenerService.REASON_APP_CANCEL -> "REASON_APP_CANCEL"
        NotificationListenerService.REASON_APP_CANCEL_ALL -> "REASON_APP_CANCEL_ALL"
        NotificationListenerService.REASON_LISTENER_CANCEL -> "REASON_LISTENER_CANCEL"
        NotificationListenerService.REASON_LISTENER_CANCEL_ALL -> "REASON_LISTENER_CANCEL_ALL"
        NotificationListenerService.REASON_GROUP_SUMMARY_CANCELED -> "REASON_GROUP_SUMMARY_CANCELED"
        NotificationListenerService.REASON_GROUP_OPTIMIZATION -> "REASON_GROUP_OPTIMIZATION"
        NotificationListenerService.REASON_PACKAGE_SUSPENDED -> "REASON_PACKAGE_SUSPENDED"
        NotificationListenerService.REASON_PROFILE_TURNED_OFF -> "REASON_PROFILE_TURNED_OFF"
        NotificationListenerService.REASON_UNAUTOBUNDLED -> "REASON_UNAUTOBUNDLED"
        NotificationListenerService.REASON_CHANNEL_BANNED -> "REASON_CHANNEL_BANNED"
        NotificationListenerService.REASON_SNOOZED -> "REASON_SNOOZED"
        NotificationListenerService.REASON_TIMEOUT -> "REASON_TIMEOUT"
        NotificationListenerService.REASON_CHANNEL_REMOVED -> "REASON_CHANNEL_REMOVED"
        NotificationListenerService.REASON_CLEAR_DATA -> "REASON_CLEAR_DATA"
        NotificationListenerService.REASON_ASSISTANT_CANCEL -> "REASON_ASSISTANT_CANCEL"
        else -> "REASON_UNKNOWN"
    }

    private fun logFile(context: Context): File = File(context.filesDir, LOG_FILE_NAME)
}
