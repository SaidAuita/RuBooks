package com.rubooks.app.data.diagnostics

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.os.Build
import android.os.Environment
import android.os.Process
import android.util.Log
import androidx.core.content.ContextCompat
import com.rubooks.app.BuildConfig
import com.rubooks.app.data.settings.AppSettings
import com.rubooks.app.data.settings.StorageAccessHelper
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * In-memory ring buffer + persistent rolling log file for troubleshooting SMB / storage issues.
 */
object AppDebugLog {
    private const val MAX_MEMORY_ENTRIES = 600
    private const val MAX_LOG_FILE_BYTES = 256 * 1024L
    private const val LOG_FILE_NAME = "rubooks_debug.log"

    private val lock = Any()
    private val entries = ArrayDeque<String>(MAX_MEMORY_ENTRIES)
    private var logFile: File? = null
    @Volatile
    private var crashHandlerInstalled = false
    private val timeFmt = object : ThreadLocal<SimpleDateFormat>() {
        override fun initialValue(): SimpleDateFormat =
            SimpleDateFormat("yyyy-MM-dd HH:mm:ss.SSS", Locale.US)
    }

    fun init(context: Context) {
        synchronized(lock) {
            if (logFile == null) {
                logFile = File(context.applicationContext.filesDir, LOG_FILE_NAME)
            }
        }
        installCrashHandler()
        i("App", "RuBooks started v${BuildConfig.VERSION_NAME} (code=${BuildConfig.VERSION_CODE}), SDK=${Build.VERSION.SDK_INT}")
    }

    private fun installCrashHandler() {
        if (crashHandlerInstalled) return
        crashHandlerInstalled = true
        val prev = Thread.getDefaultUncaughtExceptionHandler()
        Thread.setDefaultUncaughtExceptionHandler { thread, throwable ->
            runCatching {
                e("Crash", "Uncaught exception on thread '${thread.name}'", throwable)
            }
            prev?.uncaughtException(thread, throwable)
        }
    }

    fun i(tag: String, message: String) {
        runCatching { Log.i(tag, message) }
        append("I", tag, message, null)
    }

    fun w(tag: String, message: String, error: Throwable? = null) {
        runCatching { Log.w(tag, message, error) }
        append("W", tag, message, error)
    }

    fun e(tag: String, message: String, error: Throwable? = null) {
        runCatching { Log.e(tag, message, error) }
        append("E", tag, message, error)
    }

    private fun append(level: String, tag: String, message: String, error: Throwable?) {
        val ts = timeFmt.get()?.format(Date()).orEmpty()
        val line = buildString {
            append(ts).append(' ').append(level).append('/').append(tag).append(": ").append(message)
            if (error != null) {
                append(" | err=").append(error::class.java.simpleName)
                    .append(": ").append(error.message.orEmpty())
                val root = generateSequence(error) { it.cause }.lastOrNull()
                if (root != null && root !== error) {
                    append(" | root=").append(root::class.java.simpleName)
                        .append(": ").append(root.message.orEmpty())
                }
            }
        }
        synchronized(lock) {
            if (entries.size >= MAX_MEMORY_ENTRIES) {
                entries.removeFirst()
            }
            entries.addLast(line)
            val file = logFile
            if (file != null) {
                runCatching {
                    if (file.exists() && file.length() > MAX_LOG_FILE_BYTES) {
                        val bak = File(file.parentFile, "$LOG_FILE_NAME.1")
                        if (bak.exists()) bak.delete()
                        file.renameTo(bak)
                    }
                    file.appendText(line + "\n", Charsets.UTF_8)
                    if (error != null) {
                        val stack = runCatching {
                            Log.getStackTraceString(error).lineSequence().take(12).joinToString("\n")
                        }.getOrElse { error.stackTraceToString().lineSequence().take(12).joinToString("\n") }
                        if (stack.isNotBlank()) {
                            file.appendText(stack + "\n", Charsets.UTF_8)
                        }
                    }
                }
            }
        }
    }

    fun buildDiagnosticReport(
        context: Context,
        settings: AppSettings,
        lastHomeServerError: String?,
        defaultDownloadDir: File,
    ): String = buildString {
        val now = SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.US).format(Date())
        appendLine("=== RuBooks Debug Diagnostic Report ===")
        appendLine("Generated: $now")
        appendLine("App: RuBooks v${BuildConfig.VERSION_NAME} (build ${BuildConfig.VERSION_CODE})")
        appendLine("Device: ${Build.MANUFACTURER} ${Build.MODEL} (Android ${Build.VERSION.RELEASE}, API ${Build.VERSION.SDK_INT})")
        appendLine()

        appendLine("=== Permissions & Storage ===")
        val allFiles = StorageAccessHelper.hasAllFilesAccess(context)
        val readAudio = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            ContextCompat.checkSelfPermission(context, Manifest.permission.READ_MEDIA_AUDIO) == PackageManager.PERMISSION_GRANTED
        } else {
            ContextCompat.checkSelfPermission(context, Manifest.permission.READ_EXTERNAL_STORAGE) == PackageManager.PERMISSION_GRANTED
        }
        val postNotif = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) == PackageManager.PERMISSION_GRANTED
        } else {
            true
        }
        appendLine("MANAGE_EXTERNAL_STORAGE (All files): $allFiles")
        appendLine("READ_MEDIA_AUDIO / READ_EXTERNAL_STORAGE: $readAudio")
        appendLine("POST_NOTIFICATIONS: $postNotif")
        appendLine("ExternalStorageDirectory: ${Environment.getExternalStorageDirectory().absolutePath}")

        val dlDir = File(settings.downloadFolderPath)
        val dlDirect = StorageAccessHelper.isDirectoryActuallyWritable(dlDir)
        val dlMediaStore = StorageAccessHelper.canWriteViaMediaStore(dlDir)
        appendLine("downloadFolderPath: ${settings.downloadFolderPath}")
        appendLine("  exists=${dlDir.exists()}, isDir=${dlDir.isDirectory}, directWrite=$dlDirect, mediaStoreFallback=$dlMediaStore")

        val defDirect = StorageAccessHelper.isDirectoryActuallyWritable(defaultDownloadDir)
        appendLine("defaultDownloadDir: ${defaultDownloadDir.absolutePath} (directWrite=$defDirect)")
        if (settings.extraLibraryFolders.isNotEmpty()) {
            settings.extraLibraryFolders.forEach { f ->
                val file = File(f)
                appendLine("extraFolder: $f (exists=${file.exists()}, directWrite=${StorageAccessHelper.isDirectoryActuallyWritable(file)})")
            }
        }
        appendLine()

        appendLine("=== Settings Summary (passwords masked) ===")
        appendLine("integrationMode=${settings.integrationMode}, activeManagedServerId=${settings.activeManagedServerId}, autoSwitchByNet=${settings.autoSwitchServersByNetwork}")
        appendLine("watchTargetMode=${settings.watchTargetMode}, activeServerId=${settings.activeServerId}")
        appendLine("showCovers=${settings.showCovers}, wifiOnly=${settings.wifiOnly}, serverSortOrder=${settings.serverSortOrder}, serverOnlyFolders=${settings.serverOnlyFolders}")
        appendLine("lastHomeServerError=${lastHomeServerError ?: "(none)"}")
        for (ms in settings.managedServers) {
            val activeTag = if (ms.id == settings.activeManagedServerId) " [ACTIVE]" else ""
            appendLine("ManagedServer '${ms.name}'$activeTag:")
            appendLine("  client=${ms.clientType}, dispatch=${ms.dispatchMode}, url=${ms.baseUrl()}, sendTorrent=${ms.sendAsTorrentFile}, cat='${ms.category}'")
            appendLine("  libRoot='${ms.libraryRootPath}', smbUnc='${ms.smbShareUnc}', watchUnc='${ms.watchFolderUnc}'")
            appendLine("  user='${ms.username}', smbAnon=${ms.smbAnonymous}, smbUser='${ms.smbUsername}', lastCheckOk=${ms.lastCheckOk}")
            if (ms.lastStatusMessage.isNotBlank()) {
                appendLine("  statusMsg=${ms.lastStatusMessage.replace('\n', ' ')}")
            }
        }
        for (srv in settings.servers) {
            val activeTag = if (srv.id == settings.activeServerId) " [ACTIVE]" else ""
            appendLine("Server '${srv.name}'$activeTag:")
            appendLine("  inbox=${srv.displayInboxUnc()}")
            appendLine("  completed=${srv.displayCompletedUnc().ifBlank { "(empty)" }}")
            appendLine("  anonymous=${srv.anonymous}, user='${srv.username}', domain='${srv.domain}', format=${srv.exportFormat}, status=${srv.lastStatus}")
            if (srv.lastStatusMessage.isNotBlank()) {
                appendLine("  statusMsg=${srv.lastStatusMessage.replace('\n', ' ')}")
            }
        }
        for (lib in settings.libraryServers) {
            appendLine("Library '${lib.name}' [enabled=${lib.enabled}]:")
            appendLine("  unc=${lib.formattedUnc()}, anonymous=${lib.anonymous}, user='${lib.username}', status=${lib.lastStatus}")
        }
        appendLine()

        appendLine("=== App Persistent & Memory Log ===")
        val fileText = synchronized(lock) {
            val f = logFile
            if (f != null && f.exists()) {
                runCatching { f.readLines().takeLast(400).joinToString("\n") }.getOrNull()
            } else {
                null
            }
        }
        if (!fileText.isNullOrBlank()) {
            appendLine(fileText)
        } else {
            val snapshot = synchronized(lock) { entries.toList() }
            snapshot.forEach { appendLine(it) }
        }
        appendLine()

        appendLine("=== Recent Process Logcat (PID ${Process.myPid()}) ===")
        val logcatOut = runCatching {
            val proc = ProcessBuilder("logcat", "-d", "-t", "200", "--pid=${Process.myPid()}").start()
            val text = proc.inputStream.bufferedReader().use { it.readText() }
            proc.waitFor()
            text
        }.getOrElse { "logcat unavailable: ${it.message}" }
        appendLine(logcatOut)
    }
}
