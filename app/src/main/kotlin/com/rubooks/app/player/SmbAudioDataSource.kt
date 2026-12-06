package com.rubooks.app.player

import android.content.Context
import android.net.Uri
import androidx.annotation.OptIn
import androidx.media3.common.C
import androidx.media3.common.PlaybackException
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.BaseDataSource
import androidx.media3.datasource.DataSource
import androidx.media3.datasource.DataSourceException
import androidx.media3.datasource.DataSpec
import androidx.media3.datasource.DefaultDataSource
import androidx.media3.datasource.TransferListener
import com.rubooks.app.data.settings.SettingsRepository
import com.rubooks.app.data.torrent.SmbOpenedFile
import com.rubooks.app.data.torrent.SmbStreamTelemetry
import com.rubooks.app.data.torrent.SmbStreamUri
import com.rubooks.app.data.torrent.SmbWatchClient
import kotlinx.coroutines.runBlocking
import java.io.IOException

/**
 * Random-access Media3 [DataSource] with a 256 KB read-ahead buffer that streams audio files
 * directly from the pooled SMB session and emits live throughput telemetry.
 */
@OptIn(UnstableApi::class)
class SmbAudioDataSource(
    private val settingsRepository: SettingsRepository,
    private val smbWatchClient: SmbWatchClient,
) : BaseDataSource(/* isNetwork = */ true) {

    private var currentUri: Uri? = null
    private var openedFile: SmbOpenedFile? = null
    private var activeSmbConfig: com.rubooks.app.data.settings.SmbWatchConfig? = null
    private var activeRelativePath: String = ""
    private var fileName: String = ""
    private var fileLength: Long = -1L
    private var fileOffset: Long = 0L
    private var bytesRemaining: Long = 0L
    private var isOpened: Boolean = false

    // Read-ahead RAM buffer avoids tiny SMB2 packet round-trips on sequential reads.
    private val readAheadBuffer = ByteArray(256 * 1024)
    private var bufStartOffset: Long = 0L
    private var bufValidBytes: Int = 0
    private var bufCursor: Int = 0

    private var sessionTransferred: Long = 0L
    private var streamStartNs: Long = 0L
    private var lastTelemetryMs: Long = 0L

    override fun open(dataSpec: DataSpec): Long {
        val uri = dataSpec.uri
        currentUri = uri
        val relativePath = SmbStreamUri.parseRelativePath(uri)
            ?: throw IOException("Не указан SMB-путь к аудиофайлу: $uri")
        val sourceId = SmbStreamUri.parseSourceId(uri)
        fileName = uri.getQueryParameter("name").orEmpty().ifBlank { relativePath.substringAfterLast('\\') }
        val hintSize = uri.getQueryParameter("size")?.toLongOrNull() ?: -1L

        smbWatchClient.updateStreamTelemetry(
            SmbStreamTelemetry(
                isConnecting = true,
                isTransferring = false,
                fileName = fileName,
                bytesRead = 0L,
                totalBytes = hintSize.coerceAtLeast(0L),
            ),
        )
        transferInitializing(dataSpec)

        val smbCfg = runBlocking { settingsRepository.resolveSmbConfigBySourceId(sourceId) }
            ?: run {
                val msg = "SMB-сервер или библиотека не настроены"
                smbWatchClient.updateStreamTelemetry(SmbStreamTelemetry(fileName = fileName, errorMessage = msg))
                throw IOException(msg)
            }

        activeSmbConfig = smbCfg
        activeRelativePath = relativePath
        val handle = try {
            smbWatchClient.openFileReader(smbCfg, relativePath)
        } catch (t: Throwable) {
            val msg = "Ошибка SMB при открытии «$fileName»: ${t.message}"
            smbWatchClient.updateStreamTelemetry(SmbStreamTelemetry(fileName = fileName, errorMessage = msg))
            throw IOException(msg, t)
        }
        openedFile = handle

        fileLength = if (handle.length > 0L) handle.length else hintSize
        if (fileLength >= 0L && dataSpec.position > fileLength) {
            closeQuietly()
            throw DataSourceException(PlaybackException.ERROR_CODE_IO_READ_POSITION_OUT_OF_RANGE)
        }

        fileOffset = dataSpec.position
        bufStartOffset = dataSpec.position
        bufValidBytes = 0
        bufCursor = 0
        sessionTransferred = 0L
        streamStartNs = System.nanoTime()
        lastTelemetryMs = 0L

        bytesRemaining = when {
            dataSpec.length != C.LENGTH_UNSET.toLong() -> {
                if (fileLength >= 0L) {
                    minOf(dataSpec.length, maxOf(0L, fileLength - dataSpec.position))
                } else {
                    dataSpec.length
                }
            }
            fileLength >= 0L -> maxOf(0L, fileLength - dataSpec.position)
            else -> C.LENGTH_UNSET.toLong()
        }

        isOpened = true
        smbWatchClient.updateStreamTelemetry(
            SmbStreamTelemetry(
                isConnecting = false,
                isTransferring = true,
                fileName = fileName,
                bytesRead = fileOffset,
                totalBytes = fileLength.coerceAtLeast(0L),
                speedBytesPerSec = 0L,
            ),
        )
        transferStarted(dataSpec)
        return bytesRemaining
    }

    override fun read(buffer: ByteArray, offset: Int, length: Int): Int {
        if (length == 0) return 0
        if (bytesRemaining == 0L) return C.RESULT_END_OF_INPUT
        val handle = openedFile ?: throw IOException("SMB поток не открыт")

        if (bufCursor >= bufValidBytes) {
            // Refill read-ahead buffer from SMB (with one transparent reconnect attempt on stale session)
            val toFetch = if (bytesRemaining == C.LENGTH_UNSET.toLong()) {
                readAheadBuffer.size
            } else {
                minOf(bytesRemaining, readAheadBuffer.size.toLong()).toInt()
            }.coerceAtLeast(1)

            val fetched = try {
                handle.file.read(readAheadBuffer, fileOffset, 0, toFetch)
            } catch (firstErr: Throwable) {
                val cfg = activeSmbConfig
                val rel = activeRelativePath
                if (cfg != null && rel.isNotEmpty()) {
                    try {
                        runCatching { handle.close() }
                        openedFile = null
                        smbWatchClient.invalidatePooledSession()
                        val reopened = smbWatchClient.openFileReader(cfg, rel)
                        openedFile = reopened
                        reopened.file.read(readAheadBuffer, fileOffset, 0, toFetch)
                    } catch (retryErr: Throwable) {
                        val msg = "Ошибка чтения SMB: ${retryErr.message ?: firstErr.message}"
                        smbWatchClient.updateStreamTelemetry(SmbStreamTelemetry(fileName = fileName, errorMessage = msg))
                        throw IOException(msg, retryErr)
                    }
                } else {
                    val msg = "Ошибка чтения SMB: ${firstErr.message}"
                    smbWatchClient.updateStreamTelemetry(SmbStreamTelemetry(fileName = fileName, errorMessage = msg))
                    throw IOException(msg, firstErr)
                }
            }
            if (fetched <= 0) {
                if (bytesRemaining != C.LENGTH_UNSET.toLong()) {
                    bytesRemaining = 0L
                }
                return C.RESULT_END_OF_INPUT
            }
            bufStartOffset = fileOffset
            bufValidBytes = fetched
            bufCursor = 0
        }

        val availInBuf = bufValidBytes - bufCursor
        val maxWanted = if (bytesRemaining == C.LENGTH_UNSET.toLong()) {
            length
        } else {
            minOf(length.toLong(), bytesRemaining).toInt()
        }
        val toCopy = minOf(availInBuf, maxWanted)
        System.arraycopy(readAheadBuffer, bufCursor, buffer, offset, toCopy)
        bufCursor += toCopy
        fileOffset += toCopy
        sessionTransferred += toCopy
        if (bytesRemaining != C.LENGTH_UNSET.toLong()) {
            bytesRemaining -= toCopy
        }

        val nowMs = System.currentTimeMillis()
        if (nowMs - lastTelemetryMs >= 200L) {
            lastTelemetryMs = nowMs
            val elapsedSec = ((System.nanoTime() - streamStartNs) / 1_000_000_000.0).coerceAtLeast(0.05)
            val speed = (sessionTransferred / elapsedSec).toLong()
            smbWatchClient.updateStreamTelemetry(
                SmbStreamTelemetry(
                    isConnecting = false,
                    isTransferring = true,
                    fileName = fileName,
                    bytesRead = fileOffset,
                    totalBytes = fileLength.coerceAtLeast(0L),
                    speedBytesPerSec = speed,
                ),
            )
        }

        bytesTransferred(toCopy)
        return toCopy
    }

    override fun getUri(): Uri? = currentUri

    override fun close() {
        currentUri = null
        activeSmbConfig = null
        activeRelativePath = ""
        closeQuietly()
        if (isOpened) {
            isOpened = false
            smbWatchClient.updateStreamTelemetry(SmbStreamTelemetry())
            transferEnded()
        }
    }

    private fun closeQuietly() {
        runCatching { openedFile?.close() }
        openedFile = null
        bufValidBytes = 0
        bufCursor = 0
    }
}

@OptIn(UnstableApi::class)
class RoutingMediaDataSource(
    private val defaultDataSource: DataSource,
    private val smbDataSource: SmbAudioDataSource,
) : DataSource {
    private var activeDataSource: DataSource? = null

    override fun addTransferListener(transferListener: TransferListener) {
        defaultDataSource.addTransferListener(transferListener)
        smbDataSource.addTransferListener(transferListener)
    }

    override fun open(dataSpec: DataSpec): Long {
        val chosen = if (dataSpec.uri.scheme == SmbStreamUri.SCHEME) {
            smbDataSource
        } else {
            defaultDataSource
        }
        activeDataSource = chosen
        return chosen.open(dataSpec)
    }

    override fun read(buffer: ByteArray, offset: Int, length: Int): Int {
        return (activeDataSource ?: defaultDataSource).read(buffer, offset, length)
    }

    override fun getUri(): Uri? = activeDataSource?.uri

    override fun getResponseHeaders(): Map<String, List<String>> =
        activeDataSource?.responseHeaders ?: emptyMap()

    override fun close() {
        try {
            activeDataSource?.close()
        } finally {
            activeDataSource = null
        }
    }

    class Factory(
        context: Context,
        private val settingsRepository: SettingsRepository,
        private val smbWatchClient: SmbWatchClient,
    ) : DataSource.Factory {
        private val defaultFactory = DefaultDataSource.Factory(context.applicationContext)

        override fun createDataSource(): DataSource = RoutingMediaDataSource(
            defaultDataSource = defaultFactory.createDataSource(),
            smbDataSource = SmbAudioDataSource(settingsRepository, smbWatchClient),
        )
    }
}
