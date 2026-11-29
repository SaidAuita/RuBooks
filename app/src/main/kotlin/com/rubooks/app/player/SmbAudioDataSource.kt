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
import com.rubooks.app.data.torrent.SmbStreamUri
import com.rubooks.app.data.torrent.SmbWatchClient
import kotlinx.coroutines.runBlocking
import java.io.IOException

/**
 * Random-access Media3 [DataSource] that streams audio files directly from a configured SMB share
 * over Wi-Fi without copying chapters to phone storage.
 */
@OptIn(UnstableApi::class)
class SmbAudioDataSource(
    private val settingsRepository: SettingsRepository,
    private val smbWatchClient: SmbWatchClient,
) : BaseDataSource(/* isNetwork = */ true) {

    private var currentUri: Uri? = null
    private var openedFile: SmbOpenedFile? = null
    private var fileOffset: Long = 0L
    private var bytesRemaining: Long = 0L
    private var isOpened: Boolean = false

    override fun open(dataSpec: DataSpec): Long {
        val uri = dataSpec.uri
        currentUri = uri
        val relativePath = SmbStreamUri.parseRelativePath(uri)
            ?: throw IOException("Не указан SMB-путь к аудиофайлу: $uri")

        transferInitializing(dataSpec)

        val smbCfg = runBlocking { settingsRepository.getSnapshot().toCompletedSmbConfig() }
            ?: throw IOException("Папка готовых книг SMB не настроена")

        val handle = try {
            smbWatchClient.openFileReader(smbCfg, relativePath)
        } catch (t: Throwable) {
            throw IOException("Ошибка SMB при открытии «$relativePath»: ${t.message}", t)
        }
        openedFile = handle

        val hintSize = uri.getQueryParameter("size")?.toLongOrNull() ?: -1L
        val actualLength = if (handle.length > 0L) handle.length else hintSize

        if (actualLength >= 0L && dataSpec.position > actualLength) {
            closeQuietly()
            throw DataSourceException(PlaybackException.ERROR_CODE_IO_READ_POSITION_OUT_OF_RANGE)
        }

        fileOffset = dataSpec.position
        bytesRemaining = when {
            dataSpec.length != C.LENGTH_UNSET.toLong() -> {
                if (actualLength >= 0L) {
                    minOf(dataSpec.length, maxOf(0L, actualLength - dataSpec.position))
                } else {
                    dataSpec.length
                }
            }
            actualLength >= 0L -> maxOf(0L, actualLength - dataSpec.position)
            else -> C.LENGTH_UNSET.toLong()
        }

        isOpened = true
        transferStarted(dataSpec)
        return bytesRemaining
    }

    override fun read(buffer: ByteArray, offset: Int, length: Int): Int {
        if (length == 0) return 0
        if (bytesRemaining == 0L) return C.RESULT_END_OF_INPUT
        val handle = openedFile ?: throw IOException("SMB поток не открыт")

        val toRead = if (bytesRemaining == C.LENGTH_UNSET.toLong()) {
            length
        } else {
            minOf(length.toLong(), bytesRemaining).toInt()
        }.coerceAtMost(256 * 1024)

        val read = try {
            handle.file.read(buffer, fileOffset, offset, toRead)
        } catch (t: Throwable) {
            throw IOException("Ошибка чтения SMB: ${t.message}", t)
        }
        if (read <= 0) {
            if (bytesRemaining != C.LENGTH_UNSET.toLong() && bytesRemaining > 0L) {
                bytesRemaining = 0L
            }
            return C.RESULT_END_OF_INPUT
        }

        fileOffset += read
        if (bytesRemaining != C.LENGTH_UNSET.toLong()) {
            bytesRemaining -= read
        }
        bytesTransferred(read)
        return read
    }

    override fun getUri(): Uri? = currentUri

    override fun close() {
        currentUri = null
        closeQuietly()
        if (isOpened) {
            isOpened = false
            transferEnded()
        }
    }

    private fun closeQuietly() {
        runCatching { openedFile?.close() }
        openedFile = null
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
