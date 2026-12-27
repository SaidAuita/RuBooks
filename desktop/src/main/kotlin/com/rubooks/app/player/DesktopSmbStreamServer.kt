package com.rubooks.app.player

import com.rubooks.app.data.settings.SettingsRepository
import com.rubooks.app.data.torrent.SmbStreamTelemetry
import com.rubooks.app.data.torrent.SmbStreamUri
import com.rubooks.app.data.torrent.SmbWatchClient
import com.sun.net.httpserver.HttpExchange
import com.sun.net.httpserver.HttpServer
import kotlinx.coroutines.runBlocking
import java.io.File
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.URLEncoder
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.Executors

/**
 * Встроенный локальный HTTP Range-сервер (127.0.0.1) для мгновенного потокового воспроизведения
 * и перемотки аудиокниг по SMB2/SMB3 на Windows 11 с буфером предчтения 256 КБ и телеметрией скорости.
 */
class DesktopSmbStreamServer(
    private val settingsRepository: SettingsRepository?,
    private val smbWatchClient: SmbWatchClient,
) {
    private data class StreamEntry(
        val smbUriString: String,
        val relativePath: String,
        val sourceId: String?,
        val fileName: String,
        val hintSize: Long,
    )

    private val entries = ConcurrentHashMap<String, StreamEntry>()
    private val lock = Any()
    private var server: HttpServer? = null
    private var boundPort: Int = 0

    private fun ensureStarted(): Int = synchronized(lock) {
        val existing = server
        if (existing != null && boundPort > 0) return boundPort
        val srv = HttpServer.create(InetSocketAddress(InetAddress.getLoopbackAddress(), 0), 16)
        srv.executor = Executors.newCachedThreadPool { r ->
            Thread(r, "RuBooks-SmbHttpStream").apply { isDaemon = true }
        }
        srv.createContext("/smb/") { exchange ->
            handleExchange(exchange)
        }
        srv.start()
        server = srv
        boundPort = srv.address.port
        boundPort
    }

    fun registerSmbUri(smbUriString: String): String {
        val port = ensureStarted()
        val relPath = SmbStreamUri.parseRelativePath(smbUriString).orEmpty()
        val sourceId = SmbStreamUri.parseSourceId(smbUriString)
        val parsedUri = android.net.Uri.parse(smbUriString)
        val fileName = parsedUri.getQueryParameter("name")
            .orEmpty()
            .ifBlank { relPath.substringAfterLast('\\').substringAfterLast('/') }
            .ifBlank { "audio.mp3" }
        val hintSize = parsedUri.getQueryParameter("size")?.toLongOrNull() ?: -1L
        val token = UUID.randomUUID().toString().replace("-", "")
        entries[token] = StreamEntry(
            smbUriString = smbUriString,
            relativePath = relPath,
            sourceId = sourceId,
            fileName = fileName,
            hintSize = hintSize,
        )
        // Оставляем не более 64 последних токенов в памяти
        if (entries.size > 96) {
            val keys = entries.keys().toList().take(32)
            keys.forEach { entries.remove(it) }
        }
        val ext = fileName.substringAfterLast('.', "mp3").lowercase().replace(Regex("[^a-z0-9]"), "")
        val safeTail = "track.${ext.ifEmpty { "mp3" }}"
        return "http://127.0.0.1:$port/smb/$token/${URLEncoder.encode(safeTail, "UTF-8")}"
    }

    /**
     * Скачивает SMB-трек во временный локальный кэш (используется для форматов Opus/Ogg/FLAC при отсутствии прямого HTTP-демуксера).
     */
    fun materializeToTempFile(smbUriString: String, cacheDir: File): File? {
        val relPath = SmbStreamUri.parseRelativePath(smbUriString) ?: return null
        val sourceId = SmbStreamUri.parseSourceId(smbUriString)
        val parsedUri = android.net.Uri.parse(smbUriString)
        val fileName = parsedUri.getQueryParameter("name")
            .orEmpty()
            .ifBlank { relPath.substringAfterLast('\\').substringAfterLast('/') }
            .ifBlank { "track.opus" }
        val hintSize = parsedUri.getQueryParameter("size")?.toLongOrNull() ?: 0L
        val smbCfg = runBlocking { settingsRepository?.resolveSmbConfigBySourceId(sourceId) } ?: return null
        com.rubooks.app.data.torrent.WindowsNativeUncBridge.resolveDirectUncFile(smbCfg, relPath)?.let { directFile ->
            return directFile
        }

        val dir = File(cacheDir, "smb_audio_cache").apply { mkdirs() }
        val ext = fileName.substringAfterLast('.', "opus")
        val key = "${sourceId.orEmpty()}|${smbCfg.host}|${smbCfg.share}|$relPath".hashCode().toUInt().toString(16)
        val dest = File(dir, "smb_${key}.$ext")
        if (dest.exists() && dest.length() > 0L && (hintSize <= 0L || dest.length() == hintSize)) {
            return dest
        }
        val res = runBlocking {
            smbWatchClient.downloadFileFromShare(
                config = smbCfg,
                remoteRelativePath = relPath,
                destFile = dest,
                expectedSize = hintSize,
                onProgress = { dl, total, speed ->
                    smbWatchClient.updateStreamTelemetry(
                        SmbStreamTelemetry(
                            isConnecting = false,
                            isTransferring = dl < total,
                            fileName = fileName,
                            bytesRead = dl,
                            totalBytes = total,
                            speedBytesPerSec = speed,
                        ),
                    )
                },
            )
        }
        smbWatchClient.updateStreamTelemetry(SmbStreamTelemetry())
        return res.getOrNull()
    }

    private fun handleExchange(exchange: HttpExchange) {
        try {
            val path = exchange.requestURI.path.removePrefix("/smb/")
            val token = path.substringBefore('/')
            val entry = entries[token]
            if (entry == null || entry.relativePath.isBlank()) {
                exchange.sendResponseHeaders(404, -1)
                return
            }

            smbWatchClient.updateStreamTelemetry(
                SmbStreamTelemetry(
                    isConnecting = true,
                    isTransferring = false,
                    fileName = entry.fileName,
                    bytesRead = 0L,
                    totalBytes = entry.hintSize.coerceAtLeast(0L),
                ),
            )

            val smbCfg = runBlocking { settingsRepository?.resolveSmbConfigBySourceId(entry.sourceId) }
            if (smbCfg == null) {
                val msg = "SMB-сервер не настроен"
                smbWatchClient.updateStreamTelemetry(SmbStreamTelemetry(fileName = entry.fileName, errorMessage = msg))
                exchange.sendResponseHeaders(503, -1)
                return
            }

            val directUncFile = com.rubooks.app.data.torrent.WindowsNativeUncBridge.resolveDirectUncFile(smbCfg, entry.relativePath)
            if (directUncFile != null) {
                streamLocalOrUncFile(exchange, directUncFile, entry)
                return
            }

            val opened = try {
                smbWatchClient.openFileReader(smbCfg, entry.relativePath)
            } catch (t: Throwable) {
                smbWatchClient.invalidatePooledSession()
                try {
                    smbWatchClient.openFileReader(smbCfg, entry.relativePath)
                } catch (retry: Throwable) {
                    val msg = "Ошибка SMB «${entry.fileName}»: ${retry.message ?: t.message}"
                    smbWatchClient.updateStreamTelemetry(SmbStreamTelemetry(fileName = entry.fileName, errorMessage = msg))
                    exchange.sendResponseHeaders(502, -1)
                    return
                }
            }

            opened.use { handle ->
                val totalLen = if (handle.length > 0L) handle.length else entry.hintSize
                val mime = guessMime(entry.fileName)
                val headers = exchange.responseHeaders
                headers.set("Content-Type", mime)
                headers.set("Accept-Ranges", "bytes")
                headers.set("Cache-Control", "no-store")

                val method = exchange.requestMethod.uppercase()
                val rangeHeader = exchange.requestHeaders.getFirst("Range")?.trim()

                var startOffset = 0L
                var endOffset = if (totalLen > 0L) totalLen - 1L else -1L
                var isPartial = false

                if (!rangeHeader.isNullOrBlank() && rangeHeader.startsWith("bytes=", ignoreCase = true) && totalLen > 0L) {
                    val spec = rangeHeader.substringAfter('=').substringBefore(',').trim()
                    val dash = spec.indexOf('-')
                    if (dash >= 0) {
                        val sStr = spec.substring(0, dash).trim()
                        val eStr = spec.substring(dash + 1).trim()
                        if (sStr.isNotEmpty()) {
                            startOffset = sStr.toLongOrNull()?.coerceIn(0L, totalLen - 1L) ?: 0L
                            endOffset = if (eStr.isNotEmpty()) {
                                (eStr.toLongOrNull() ?: (totalLen - 1L)).coerceIn(startOffset, totalLen - 1L)
                            } else {
                                totalLen - 1L
                            }
                            isPartial = true
                        } else if (eStr.isNotEmpty()) {
                            val suffix = eStr.toLongOrNull()?.coerceAtLeast(1L) ?: totalLen
                            startOffset = (totalLen - suffix).coerceAtLeast(0L)
                            endOffset = totalLen - 1L
                            isPartial = true
                        }
                    }
                }

                val contentLen = if (totalLen > 0L && endOffset >= startOffset) {
                    (endOffset - startOffset + 1L)
                } else {
                    0L
                }

                if (isPartial && totalLen > 0L) {
                    headers.set("Content-Range", "bytes $startOffset-$endOffset/$totalLen")
                }

                if (method == "HEAD") {
                    if (contentLen > 0L) headers.set("Content-Length", contentLen.toString())
                    exchange.sendResponseHeaders(if (isPartial) 206 else 200, -1)
                    return
                }

                exchange.sendResponseHeaders(if (isPartial) 206 else 200, contentLen)

                val buf = ByteArray(256 * 1024)
                var offset = startOffset
                var remaining = contentLen
                var sessionTransferred = 0L
                val startNs = System.nanoTime()
                var lastTelemetryMs = 0L

                smbWatchClient.updateStreamTelemetry(
                    SmbStreamTelemetry(
                        isConnecting = false,
                        isTransferring = true,
                        fileName = entry.fileName,
                        bytesRead = offset,
                        totalBytes = totalLen.coerceAtLeast(0L),
                        speedBytesPerSec = 0L,
                    ),
                )

                exchange.responseBody.use { out ->
                    while (remaining > 0L) {
                        val chunk = minOf(buf.size.toLong(), remaining).toInt()
                        val read = handle.file.read(buf, offset, 0, chunk)
                        if (read <= 0) break
                        out.write(buf, 0, read)
                        offset += read
                        remaining -= read
                        sessionTransferred += read

                        val nowMs = System.currentTimeMillis()
                        if (nowMs - lastTelemetryMs >= 220L) {
                            lastTelemetryMs = nowMs
                            val elapsedSec = ((System.nanoTime() - startNs) / 1_000_000_000.0).coerceAtLeast(0.05)
                            val speed = (sessionTransferred / elapsedSec).toLong()
                            smbWatchClient.updateStreamTelemetry(
                                SmbStreamTelemetry(
                                    isConnecting = false,
                                    isTransferring = true,
                                    fileName = entry.fileName,
                                    bytesRead = offset,
                                    totalBytes = totalLen.coerceAtLeast(0L),
                                    speedBytesPerSec = speed,
                                ),
                            )
                        }
                    }
                    out.flush()
                }
            }
        } catch (_: Throwable) {
            // Клиент мог закрыть Range-соединение при перемотке — это штатная ситуация
        } finally {
            smbWatchClient.updateStreamTelemetry(SmbStreamTelemetry())
            runCatching { exchange.close() }
        }
    }

    private fun streamLocalOrUncFile(exchange: HttpExchange, file: File, entry: StreamEntry) {
        java.io.RandomAccessFile(file, "r").use { raf ->
            val totalLen = raf.length().takeIf { it > 0L } ?: entry.hintSize
            val mime = guessMime(entry.fileName)
            val headers = exchange.responseHeaders
            headers.set("Content-Type", mime)
            headers.set("Accept-Ranges", "bytes")
            headers.set("Cache-Control", "no-store")

            val method = exchange.requestMethod.uppercase()
            val rangeHeader = exchange.requestHeaders.getFirst("Range")?.trim()

            var startOffset = 0L
            var endOffset = if (totalLen > 0L) totalLen - 1L else -1L
            var isPartial = false

            if (!rangeHeader.isNullOrBlank() && rangeHeader.startsWith("bytes=", ignoreCase = true) && totalLen > 0L) {
                val spec = rangeHeader.substringAfter('=').substringBefore(',').trim()
                val dash = spec.indexOf('-')
                if (dash >= 0) {
                    val sStr = spec.substring(0, dash).trim()
                    val eStr = spec.substring(dash + 1).trim()
                    if (sStr.isNotEmpty()) {
                        startOffset = sStr.toLongOrNull()?.coerceIn(0L, totalLen - 1L) ?: 0L
                        endOffset = if (eStr.isNotEmpty()) {
                            (eStr.toLongOrNull() ?: (totalLen - 1L)).coerceIn(startOffset, totalLen - 1L)
                        } else {
                            totalLen - 1L
                        }
                        isPartial = true
                    } else if (eStr.isNotEmpty()) {
                        val suffix = eStr.toLongOrNull()?.coerceAtLeast(1L) ?: totalLen
                        startOffset = (totalLen - suffix).coerceAtLeast(0L)
                        endOffset = totalLen - 1L
                        isPartial = true
                    }
                }
            }

            val contentLen = if (totalLen > 0L && endOffset >= startOffset) (endOffset - startOffset + 1L) else 0L
            if (isPartial && totalLen > 0L) {
                headers.set("Content-Range", "bytes $startOffset-$endOffset/$totalLen")
            }
            if (method == "HEAD") {
                if (contentLen > 0L) headers.set("Content-Length", contentLen.toString())
                exchange.sendResponseHeaders(if (isPartial) 206 else 200, -1)
                return
            }

            exchange.sendResponseHeaders(if (isPartial) 206 else 200, contentLen)
            if (startOffset > 0L) raf.seek(startOffset)

            val buf = ByteArray(256 * 1024)
            var offset = startOffset
            var remaining = contentLen
            var sessionTransferred = 0L
            val startNs = System.nanoTime()
            var lastTelemetryMs = 0L

            smbWatchClient.updateStreamTelemetry(
                SmbStreamTelemetry(
                    isConnecting = false,
                    isTransferring = true,
                    fileName = entry.fileName,
                    bytesRead = offset,
                    totalBytes = totalLen.coerceAtLeast(0L),
                    speedBytesPerSec = 0L,
                ),
            )

            exchange.responseBody.use { out ->
                while (remaining > 0L) {
                    val chunk = minOf(buf.size.toLong(), remaining).toInt()
                    val read = raf.read(buf, 0, chunk)
                    if (read <= 0) break
                    out.write(buf, 0, read)
                    offset += read
                    remaining -= read
                    sessionTransferred += read
                    val nowMs = System.currentTimeMillis()
                    if (nowMs - lastTelemetryMs >= 220L) {
                        lastTelemetryMs = nowMs
                        val elapsedSec = ((System.nanoTime() - startNs) / 1_000_000_000.0).coerceAtLeast(0.05)
                        smbWatchClient.updateStreamTelemetry(
                            SmbStreamTelemetry(
                                isConnecting = false,
                                isTransferring = true,
                                fileName = entry.fileName,
                                bytesRead = offset,
                                totalBytes = totalLen.coerceAtLeast(0L),
                                speedBytesPerSec = (sessionTransferred / elapsedSec).toLong(),
                            ),
                        )
                    }
                }
                out.flush()
            }
        }
    }

    fun shutdown() {
        synchronized(lock) {
            runCatching { server?.stop(0) }
            server = null
            boundPort = 0
            entries.clear()
        }
    }

    private fun guessMime(fileName: String): String = when (fileName.substringAfterLast('.', "").lowercase()) {
        "mp3" -> "audio/mpeg"
        "m4b", "m4a", "mp4" -> "audio/mp4"
        "aac" -> "audio/aac"
        "wav" -> "audio/wav"
        "flac" -> "audio/flac"
        "ogg" -> "audio/ogg"
        "opus" -> "audio/opus"
        else -> "audio/mpeg"
    }
}
