package com.rubooks.app.player

import android.content.ComponentName
import android.content.Context
import android.media.AudioManager
import android.net.Uri
import android.os.SystemClock
import androidx.core.content.ContextCompat
import androidx.media3.common.MediaItem
import androidx.media3.common.MediaMetadata
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.common.Tracks
import androidx.media3.session.MediaController
import androidx.media3.session.SessionToken
import com.rubooks.app.data.library.EmbeddedCoverExtractor
import com.rubooks.app.data.library.UserDatabase
import com.rubooks.app.data.model.CatalogBook
import com.rubooks.app.data.model.LocalBook
import com.rubooks.app.data.model.LocalChapter
import com.rubooks.app.data.model.SmbCoverKey
import com.rubooks.app.data.model.TorrentDownloadItem
import com.rubooks.app.data.torrent.SmbStreamTelemetry
import com.rubooks.app.data.torrent.SmbStreamUri
import com.rubooks.app.data.torrent.SmbWatchClient
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import kotlin.math.abs

data class BookProgressStats(
    val percent: Int = 0,
    val estimatedReadMs: Long = 0L,
    val estimatedTotalMs: Long = 0L,
) {
    val estimatedRemainingMs: Long
        get() = (estimatedTotalMs - estimatedReadMs).coerceAtLeast(0L)
}

object BookProgressHelper {
    val SPEED_PRESETS = listOf(0.8f, 1.0f, 1.25f, 1.5f, 1.75f, 2.0f)

    fun nextSpeed(current: Float): Float {
        val idx = SPEED_PRESETS.indexOfFirst { abs(it - current) < 0.05f }
        return if (idx >= 0) SPEED_PRESETS[(idx + 1) % SPEED_PRESETS.size] else 1.0f
    }

    fun formatCodecFromMime(mimeType: String?, bitrate: Int, fallbackFileName: String): String {
        val extFallback = fallbackFileName.substringBefore('?').substringAfterLast('.', "").uppercase()
        val codec = when {
            mimeType == null -> extFallback
            mimeType.contains("mpeg", ignoreCase = true) -> "MP3"
            mimeType.contains("opus", ignoreCase = true) -> "OPUS"
            mimeType.contains("vorbis", ignoreCase = true) -> "OGG"
            mimeType.contains("mp4a", ignoreCase = true) || mimeType.contains("aac", ignoreCase = true) -> "AAC"
            mimeType.contains("flac", ignoreCase = true) -> "FLAC"
            else -> extFallback
        }.ifBlank { "AUDIO" }
        return if (bitrate > 0) "$codec ${bitrate / 1000}k" else codec
    }

    fun compute(
        chapters: List<LocalChapter>,
        currentIndex: Int,
        positionMs: Long,
        durationMs: Long,
    ): BookProgressStats {
        if (chapters.isEmpty()) return BookProgressStats()
        val safeIdx = currentIndex.coerceIn(0, chapters.lastIndex)
        val totalBytes = chapters.sumOf { it.sizeBytes.coerceAtLeast(1L) }.coerceAtLeast(1L)
        val currentSize = chapters[safeIdx].sizeBytes.coerceAtLeast(1L)
        val beforeBytes = chapters.take(safeIdx).sumOf { it.sizeBytes.coerceAtLeast(1L) }
        val chapterFrac = if (durationMs > 0L) (positionMs.toDouble() / durationMs.toDouble()).coerceIn(0.0, 1.0) else 0.0
        val currentReadBytes = beforeBytes + (currentSize * chapterFrac)
        val pct = ((currentReadBytes / totalBytes.toDouble()) * 100.0).toInt().coerceIn(0, 100)

        val estTotalMs = if (durationMs > 0L && currentSize > 0L) {
            ((totalBytes.toDouble() / currentSize.toDouble()) * durationMs.toDouble()).toLong()
        } else {
            0L
        }
        val estReadMs = if (estTotalMs > 0L) {
            ((currentReadBytes / totalBytes.toDouble()) * estTotalMs.toDouble()).toLong()
        } else {
            positionMs.coerceAtLeast(0L)
        }
        return BookProgressStats(percent = pct, estimatedReadMs = estReadMs, estimatedTotalMs = estTotalMs)
    }

    /**
     * Возвращает пару `(durationMs, isExact)` для отображения времени главы в окне «Выбор главы».
     * Для активной главы и локальных файлов с прочитанным заголовком — точное время;
     * для остальных глав (включая SMB) — мгновенная оценка по реальному битрейту активной главы.
     */
    fun estimateChapterDurationMs(
        chapter: LocalChapter,
        chapterIndex: Int,
        chapters: List<LocalChapter>,
        currentIndex: Int,
        currentDurationMs: Long,
        exactDurationsMs: Map<Int, Long> = emptyMap(),
    ): Pair<Long, Boolean> {
        if (chapterIndex == currentIndex && currentDurationMs > 0L) {
            return currentDurationMs to true
        }
        exactDurationsMs[chapterIndex]?.takeIf { it > 0L }?.let { return it to true }
        if (chapter.durationMs > 0L) {
            return chapter.durationMs to true
        }
        val activeSize = chapters.getOrNull(currentIndex)?.sizeBytes ?: 0L
        if (currentDurationMs > 0L && activeSize > 0L && chapter.sizeBytes > 0L) {
            val est = ((chapter.sizeBytes.toDouble() / activeSize.toDouble()) * currentDurationMs.toDouble())
                .toLong()
                .coerceAtLeast(1_000L)
            return est to false
        }
        return 0L to false
    }

    internal fun shouldPersistPeriodically(
        isPlaying: Boolean,
        nowElapsedMs: Long,
        lastPersistedElapsedMs: Long,
        intervalMs: Long = 5_000L,
    ): Boolean = isPlaying && (nowElapsedMs - lastPersistedElapsedMs >= intervalMs)
}

data class PlayerUiState(
    val activeBookId: String? = null,
    val title: String = "",
    val author: String = "",
    val performer: String = "",
    val coverModel: Any? = null,
    val chapters: List<LocalChapter> = emptyList(),
    val currentChapterIndex: Int = 0,
    val positionMs: Long = 0L,
    val durationMs: Long = 0L,
    val isPlaying: Boolean = false,
    val isBuffering: Boolean = false,
    val bufferedPositionMs: Long = 0L,
    val bufferedFraction: Float = 0f,
    val playbackSpeed: Float = 1.0f,
    val isIncompleteTorrent: Boolean = false,
    val isSmbStream: Boolean = false,
    val codecLabel: String = "",
    val smbTelemetry: SmbStreamTelemetry = SmbStreamTelemetry(),
    val playerError: String? = null,
    val sleepRemainingSec: Int = 0,
    val sleepEndOfChapter: Boolean = false,
    val volumePercent: Int = 80,
) {
    val hasActiveBook: Boolean get() = activeBookId != null && chapters.isNotEmpty()
    val currentChapterTitle: String
        get() = chapters.getOrNull(currentChapterIndex)?.title ?: ""

    fun bookProgress(): BookProgressStats =
        BookProgressHelper.compute(chapters, currentChapterIndex, positionMs, durationMs)
}

class AudioPlayerController(
    private val context: Context,
    private val userDatabase: UserDatabase,
    private val smbWatchClient: SmbWatchClient,
    private val smbCoverLookup: (suspend (folderRelPath: String, sourceId: String?) -> SmbCoverKey?)? = null,
    private val catalogBookLookup: (suspend (LocalBook) -> CatalogBook?)? = null,
) {
    var onCoverResolved: (suspend (book: LocalBook, topicId: String?, coverModel: Any) -> Unit)? = null
    var onPlaybackPausedOrPersisted: (() -> Unit)? = null
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)
    private val audioManager = context.getSystemService(Context.AUDIO_SERVICE) as AudioManager
    private var controller: MediaController? = null
    private var activeBook: LocalBook? = null
    private var sleepJob: Job? = null
    private var coverResolveJob: Job? = null
    private var lastPeriodicPersistElapsedMs: Long = 0L
    private var idlePollTickCounter: Int = 0

    private val _state = MutableStateFlow(PlayerUiState(volumePercent = readSystemVolumePercent()))
    val state: StateFlow<PlayerUiState> = _state.asStateFlow()

    init {
        connectController()
        scope.launch {
            while (isActive) {
                syncFromPlayer()
                delay(500L)
            }
        }
        scope.launch {
            smbWatchClient.streamTelemetry.collect { telemetry ->
                _state.value = _state.value.copy(smbTelemetry = telemetry)
            }
        }
    }

    private fun readSystemVolumePercent(): Int {
        val max = audioManager.getStreamMaxVolume(AudioManager.STREAM_MUSIC).coerceAtLeast(1)
        val cur = audioManager.getStreamVolume(AudioManager.STREAM_MUSIC).coerceIn(0, max)
        return ((cur.toFloat() / max.toFloat()) * 100f).toInt()
    }

    fun refreshVolume() {
        _state.value = _state.value.copy(volumePercent = readSystemVolumePercent())
    }

    fun setVolumePercent(percent: Int) {
        val clamped = percent.coerceIn(0, 100)
        val max = audioManager.getStreamMaxVolume(AudioManager.STREAM_MUSIC).coerceAtLeast(1)
        val target = ((clamped / 100f) * max).toInt().coerceIn(0, max)
        runCatching { audioManager.setStreamVolume(AudioManager.STREAM_MUSIC, target, 0) }
        _state.value = _state.value.copy(volumePercent = readSystemVolumePercent())
    }

    private fun connectController(onReady: (() -> Unit)? = null) {
        val existing = controller
        if (existing != null && existing.isConnected) {
            onReady?.invoke()
            return
        }
        controller = null
        val token = SessionToken(context, ComponentName(context, PlaybackService::class.java))
        val future = MediaController.Builder(context, token)
            .setListener(
                object : MediaController.Listener {
                    override fun onDisconnected(controller: MediaController) {
                        if (this@AudioPlayerController.controller === controller) {
                            this@AudioPlayerController.controller = null
                        }
                    }
                },
            )
            .buildAsync()
        future.addListener(
            {
                runCatching {
                    val mc = future.get()
                    controller = mc
                    var wasActuallyPlaying = mc.isPlaying
                    mc.addListener(
                        object : Player.Listener {
                            override fun onIsPlayingChanged(isPlaying: Boolean) {
                                syncFromPlayer()
                                if (isPlaying) {
                                    wasActuallyPlaying = true
                                } else if (wasActuallyPlaying) {
                                    wasActuallyPlaying = false
                                    persistCurrentPosition(triggerSync = true)
                                }
                            }

                            override fun onPlaybackStateChanged(playbackState: Int) {
                                syncFromPlayer()
                            }

                            override fun onTracksChanged(tracks: Tracks) {
                                updateCodecFromTracks(tracks)
                            }

                            override fun onMediaItemTransition(mediaItem: MediaItem?, reason: Int) {
                                if (_state.value.sleepEndOfChapter && reason == Player.MEDIA_ITEM_TRANSITION_REASON_AUTO) {
                                    mc.pause()
                                    _state.value = _state.value.copy(sleepEndOfChapter = false, isPlaying = false)
                                }
                                syncFromPlayer()
                                persistCurrentPosition()
                            }

                            override fun onPlayerError(error: PlaybackException) {
                                _state.value = _state.value.copy(
                                    isBuffering = false,
                                    isPlaying = false,
                                    playerError = error.localizedMessage ?: "Ошибка воспроизведения (${error.errorCodeName})",
                                )
                            }
                        },
                    )
                    onReady?.invoke()
                }
            },
            ContextCompat.getMainExecutor(context),
        )
    }

    private fun updateCodecFromTracks(tracks: Tracks) {
        val book = activeBook ?: return
        val curFile = book.chapters.getOrNull(_state.value.currentChapterIndex)?.filePath.orEmpty()
        var mime: String? = null
        var bitrate = -1
        for (group in tracks.groups) {
            if (!group.isSelected) continue
            for (i in 0 until group.length) {
                val fmt = group.getTrackFormat(i)
                if (fmt.sampleMimeType?.startsWith("audio/") == true) {
                    mime = fmt.sampleMimeType
                    if (fmt.bitrate > 0) bitrate = fmt.bitrate
                    break
                }
            }
        }
        val label = BookProgressHelper.formatCodecFromMime(mime, bitrate, curFile)
        _state.value = _state.value.copy(codecLabel = label)
    }

    private fun sanitizeCoverModel(model: Any?): Any? =
        model?.takeUnless { it is File && (!it.exists() || it.length() <= 0L) }

    fun playLocalBook(
        book: LocalBook,
        startChapter: Int = book.lastChapterIndex,
        startPositionMs: Long = book.lastPositionMs,
        autoPlay: Boolean = true,
    ) {
        if (book.chapters.isEmpty()) return
        val initialCover = sanitizeCoverModel(book.coverModel)
        val sanitizedBook = if (initialCover != book.coverModel) book.copy(coverModel = initialCover) else book
        activeBook = sanitizedBook
        val isSmb = sanitizedBook.chapters.firstOrNull()?.filePath?.let { SmbStreamUri.isSmbUri(it) } == true
        val safeIdx = startChapter.coerceIn(0, sanitizedBook.chapters.lastIndex)
        val initialPos = startPositionMs.coerceAtLeast(0L)
        val initialCodec = BookProgressHelper.formatCodecFromMime(null, -1, sanitizedBook.chapters[safeIdx].filePath)
        _state.value = _state.value.copy(
            activeBookId = sanitizedBook.id,
            title = sanitizedBook.title,
            author = sanitizedBook.author,
            performer = sanitizedBook.performer,
            coverModel = initialCover,
            chapters = sanitizedBook.chapters,
            currentChapterIndex = safeIdx,
            positionMs = initialPos,
            isPlaying = false,
            isBuffering = isSmb && autoPlay,
            bufferedPositionMs = 0L,
            bufferedFraction = 0f,
            isIncompleteTorrent = sanitizedBook.isIncompleteTorrent,
            isSmbStream = isSmb,
            codecLabel = initialCodec,
            playerError = null,
            volumePercent = readSystemVolumePercent(),
        )
        coverResolveJob?.cancel()
        if (initialCover == null || sanitizedBook.author.isBlank() || sanitizedBook.performer.isBlank()) {
            coverResolveJob = scope.launch(Dispatchers.IO) {
                var foundCover: Any? = initialCover
                if (!isSmb && foundCover == null) {
                    foundCover = EmbeddedCoverExtractor.resolveLocalOrEmbeddedCover(
                        context = context,
                        bookDir = sanitizedBook.folderPath.takeIf { it.isNotBlank() }?.let { File(it) },
                        firstAudioPath = sanitizedBook.chapters.firstOrNull()?.filePath,
                        bookKey = sanitizedBook.id,
                    )
                }
                val needCatalog = foundCover == null ||
                    sanitizedBook.author.isBlank() ||
                    sanitizedBook.performer.isBlank() ||
                    sanitizedBook.matchedTopicId.isNullOrBlank()
                val matchedCatalog = if (needCatalog) {
                    catalogBookLookup?.invoke(sanitizedBook)
                } else {
                    null
                }
                val fastCover = sanitizeCoverModel(foundCover ?: matchedCatalog?.coverModel)
                val resolvedAuthor = sanitizedBook.author.ifBlank { matchedCatalog?.author.orEmpty() }
                val resolvedPerformer = sanitizedBook.performer.ifBlank { matchedCatalog?.performer.orEmpty() }
                if ((fastCover != null || resolvedAuthor.isNotBlank() || resolvedPerformer.isNotBlank()) &&
                    activeBook?.id == sanitizedBook.id
                ) {
                    pushResolvedMetadataToState(
                        expectedBookId = sanitizedBook.id,
                        resolvedCover = fastCover,
                        resolvedAuthor = resolvedAuthor,
                        resolvedPerformer = resolvedPerformer,
                        resolvedTopicId = matchedCatalog?.topicId,
                    )
                }
                // Only hit slow SMB folder scan if fast local/DB catalog lookup did not yield a cover
                val finalCover = fastCover ?: if (isSmb) {
                    val srcId = sanitizedBook.chapters.firstOrNull()?.filePath?.let { SmbStreamUri.parseSourceId(it) }
                    smbCoverLookup?.invoke(sanitizedBook.folderPath, srcId)
                } else {
                    null
                }
                val resolvedTopicId = sanitizedBook.matchedTopicId
                    ?: sanitizedBook.id.takeIf { it.all(Char::isDigit) }
                    ?: matchedCatalog?.topicId
                if (finalCover != null && !resolvedTopicId.isNullOrBlank()) {
                    runCatching { onCoverResolved?.invoke(sanitizedBook, resolvedTopicId, finalCover) }
                }
                if (finalCover != null && finalCover != fastCover && activeBook?.id == sanitizedBook.id) {
                    pushResolvedMetadataToState(
                        expectedBookId = sanitizedBook.id,
                        resolvedCover = finalCover,
                        resolvedAuthor = resolvedAuthor,
                        resolvedPerformer = resolvedPerformer,
                        resolvedTopicId = resolvedTopicId,
                    )
                }
            }
        } else {
            val existingCover = initialCover
            val existingTopicId = sanitizedBook.matchedTopicId ?: sanitizedBook.id.takeIf { it.all(Char::isDigit) }
            if (existingTopicId != null) {
                coverResolveJob = scope.launch(Dispatchers.IO) {
                    runCatching { onCoverResolved?.invoke(sanitizedBook, existingTopicId, existingCover) }
                }
            }
        }
        val book = sanitizedBook
        connectController {
            val mc = controller ?: return@connectController
            val items = book.chapters.map { chapter ->
                val itemUri = if (chapter.filePath.contains("://")) {
                    Uri.parse(chapter.filePath)
                } else {
                    Uri.fromFile(File(chapter.filePath))
                }
                MediaItem.Builder()
                    .setMediaId(chapter.filePath)
                    .setUri(itemUri)
                    .setMediaMetadata(
                        MediaMetadata.Builder()
                            .setTitle(chapter.title)
                            .setAlbumTitle(book.title)
                            .setArtist(book.author.ifBlank { "Аудиокнига" })
                            .build(),
                    )
                    .build()
            }
            mc.setMediaItems(items, safeIdx, initialPos)
            mc.prepare()
            if (autoPlay) {
                mc.play()
            } else {
                mc.pause()
            }
        }
    }

    suspend fun playOrUpdateFromTorrent(item: TorrentDownloadItem, performer: String = "") {
        val ready = item.readyAudioFiles
        if (ready.isEmpty()) return

        val chapters = ready.mapIndexed { idx, file ->
            LocalChapter(
                index = idx,
                title = file.name.substringBeforeLast('.'),
                filePath = file.absolutePath,
                sizeBytes = file.sizeBytes,
            )
        }

        val bookId = item.topicId ?: item.infoHash
        val existing = activeBook
        val mc = controller
        if (existing != null && existing.id == bookId && mc != null && mc.mediaItemCount > 0) {
            val existingPaths = existing.chapters.map { it.filePath }.toSet()
            val newChapters = chapters.filter { it.filePath !in existingPaths }
            if (newChapters.isNotEmpty()) {
                val newItems = newChapters.map { ch ->
                    MediaItem.Builder()
                        .setMediaId(ch.filePath)
                        .setUri(Uri.fromFile(File(ch.filePath)))
                        .setMediaMetadata(
                            MediaMetadata.Builder()
                                .setTitle(ch.title)
                                .setAlbumTitle(item.title)
                                .setArtist(item.author.ifBlank { "Аудиокнига" })
                                .build(),
                        )
                        .build()
                }
                mc.addMediaItems(newItems)
                val updatedBook = existing.copy(chapters = chapters, isIncompleteTorrent = item.progress < 0.999f)
                activeBook = updatedBook
                _state.value = _state.value.copy(
                    chapters = chapters,
                    isIncompleteTorrent = updatedBook.isIncompleteTorrent,
                )
            }
            return
        }

        val saved = runCatching {
            val all = userDatabase.getAllProgress()
            com.rubooks.app.data.library.PlaybackProgressMigrationHelper.findProgressForTorrent(
                topicId = item.topicId,
                infoHash = item.infoHash,
                savePath = item.savePath,
                allProgress = all,
            )
        }.getOrNull()
        val startChapter = saved?.lastChapterIndex?.coerceIn(0, chapters.lastIndex) ?: 0
        val startPositionMs = if (saved != null && startChapter == saved.lastChapterIndex) {
            saved.lastPositionMs.coerceAtLeast(0L)
        } else {
            0L
        }

        val book = LocalBook(
            id = bookId,
            title = item.title,
            author = item.author,
            performer = performer,
            folderPath = item.savePath,
            coverModel = item.coverModel,
            chapters = chapters,
            lastChapterIndex = startChapter,
            lastPositionMs = startPositionMs,
            isIncompleteTorrent = item.progress < 0.999f,
            matchedTopicId = item.topicId,
        )
        playLocalBook(book, startChapter = startChapter, startPositionMs = startPositionMs)
    }

    private fun pushResolvedMetadataToState(
        expectedBookId: String,
        resolvedCover: Any?,
        resolvedAuthor: String,
        resolvedPerformer: String,
        resolvedTopicId: String?,
        forceCoverReplace: Boolean = false,
    ) {
        scope.launch(Dispatchers.Main) {
            val active = activeBook ?: return@launch
            if (active.id != expectedBookId) return@launch
            val cur = _state.value
            val currentHealthyCover = sanitizeCoverModel(cur.coverModel)
            val nextCover = if (forceCoverReplace && resolvedCover != null) {
                resolvedCover
            } else {
                currentHealthyCover ?: resolvedCover
            }
            val nextAuthor = cur.author.ifBlank { resolvedAuthor }
            val nextPerformer = cur.performer.ifBlank { resolvedPerformer }
            val nextTopicId = active.matchedTopicId ?: resolvedTopicId
            if (nextCover != cur.coverModel || nextAuthor != cur.author || nextPerformer != cur.performer || nextTopicId != active.matchedTopicId) {
                activeBook = active.copy(
                    coverModel = nextCover,
                    author = nextAuthor,
                    performer = nextPerformer,
                    matchedTopicId = nextTopicId,
                )
                _state.value = cur.copy(
                    coverModel = nextCover,
                    author = nextAuthor,
                    performer = nextPerformer,
                )
            }
        }
    }

    fun updateActiveBookCoverIfMatches(
        matchingIdsOrPaths: Set<String>,
        topicId: String?,
        coverModel: Any?,
        author: String = "",
        performer: String = "",
    ) {
        val active = activeBook ?: return
        val hits = active.id in matchingIdsOrPaths ||
            (active.folderPath.isNotBlank() && active.folderPath in matchingIdsOrPaths) ||
            (!topicId.isNullOrBlank() && active.matchedTopicId == topicId)
        if (!hits) return
        val healthyCover = sanitizeCoverModel(coverModel) ?: return
        val forceReplace = sanitizeCoverModel(_state.value.coverModel) == null
        pushResolvedMetadataToState(
            expectedBookId = active.id,
            resolvedCover = healthyCover,
            resolvedAuthor = author,
            resolvedPerformer = performer,
            resolvedTopicId = topicId,
            forceCoverReplace = forceReplace,
        )
    }

    fun refreshActiveBookFromLibrary(books: List<LocalBook>) {
        val active = activeBook ?: return
        val matched = books.firstOrNull {
            it.id == active.id ||
                (active.folderPath.isNotBlank() && it.folderPath == active.folderPath)
        } ?: return
        val cur = _state.value
        val curHealthy = sanitizeCoverModel(cur.coverModel)
        val matchedHealthy = sanitizeCoverModel(matched.coverModel)
        val nextCover = curHealthy ?: matchedHealthy
        val nextAuthor = cur.author.ifBlank { matched.author }
        val nextPerformer = cur.performer.ifBlank { matched.performer }
        if (nextCover != cur.coverModel || nextAuthor != cur.author || nextPerformer != cur.performer) {
            activeBook = active.copy(
                coverModel = nextCover,
                author = nextAuthor,
                performer = nextPerformer,
            )
            _state.value = cur.copy(
                coverModel = nextCover,
                author = nextAuthor,
                performer = nextPerformer,
            )
        }
    }

    fun togglePlayPause() {
        val mc = controller ?: return
        if (mc.isPlaying) {
            mc.pause()
        } else {
            _state.value = _state.value.copy(playerError = null)
            if (mc.playbackState == Player.STATE_IDLE) {
                mc.prepare()
            }
            mc.play()
        }
        syncFromPlayer()
    }

    fun seekTo(positionMs: Long) {
        controller?.seekTo(positionMs.coerceAtLeast(0L))
        syncFromPlayer()
    }

    fun seekRelative(deltaMs: Long) {
        val mc = controller ?: return
        mc.seekTo((mc.currentPosition + deltaMs).coerceAtLeast(0L))
        syncFromPlayer()
        if (!mc.isPlaying) {
            persistCurrentPosition(triggerSync = true)
        }
    }

    fun selectChapter(index: Int) {
        val mc = controller ?: return
        if (index in 0 until mc.mediaItemCount) {
            // Сохраняем текущую позицию перед ручной сменой главы
            persistCurrentPosition()
            _state.value = _state.value.copy(playerError = null)
            mc.seekTo(index, 0L)
            mc.play()
            syncFromPlayer()
        }
    }

    fun setPlaybackSpeed(speed: Float) {
        val clamped = speed.coerceIn(0.5f, 3.0f)
        controller?.setPlaybackSpeed(clamped)
        _state.value = _state.value.copy(playbackSpeed = clamped)
    }

    fun cyclePlaybackSpeed(): Float {
        val next = BookProgressHelper.nextSpeed(_state.value.playbackSpeed)
        setPlaybackSpeed(next)
        return next
    }

    fun setSleepTimerMinutes(minutes: Int) {
        sleepJob?.cancel()
        if (minutes <= 0) {
            _state.value = _state.value.copy(sleepRemainingSec = 0, sleepEndOfChapter = false)
            return
        }
        val totalSec = minutes * 60
        _state.value = _state.value.copy(sleepRemainingSec = totalSec, sleepEndOfChapter = false)
        sleepJob = scope.launch {
            var left = totalSec
            while (left > 0 && isActive) {
                delay(1000L)
                left--
                _state.value = _state.value.copy(sleepRemainingSec = left)
            }
            if (left <= 0 && isActive) {
                controller?.pause()
                persistCurrentPosition()
                _state.value = _state.value.copy(sleepRemainingSec = 0, isPlaying = false)
            }
        }
    }

    fun setSleepEndOfChapter(enabled: Boolean) {
        sleepJob?.cancel()
        _state.value = _state.value.copy(sleepRemainingSec = 0, sleepEndOfChapter = enabled)
    }

    fun clearError() {
        _state.value = _state.value.copy(playerError = null)
    }

    fun stopPlaybackForDelete() {
        runCatching {
            controller?.pause()
            controller?.stop()
            controller?.clearMediaItems()
        }
        activeBook = null
        _state.value = PlayerUiState(volumePercent = readSystemVolumePercent())
    }

    private fun syncFromPlayer() {
        val mc = controller ?: return
        if (!mc.isConnected) {
            controller = null
            return
        }
        val book = activeBook ?: return
        val idx = mc.currentMediaItemIndex.coerceIn(0, (book.chapters.size - 1).coerceAtLeast(0))
        val pos = mc.currentPosition.coerceAtLeast(0L)
        val dur = mc.duration.takeIf { it > 0L } ?: 0L
        val bufPos = mc.bufferedPosition.coerceAtLeast(0L)
        val bufFrac = if (dur > 0L) (bufPos.toFloat() / dur.toFloat()).coerceIn(0f, 1f) else (mc.bufferedPercentage / 100f).coerceIn(0f, 1f)
        val buffering = mc.playbackState == Player.STATE_BUFFERING
        val playing = mc.isPlaying
        val curState = _state.value
        val vol = if (playing || (++idlePollTickCounter % 4 == 0)) {
            readSystemVolumePercent()
        } else {
            curState.volumePercent
        }
        val nextState = curState.copy(
            currentChapterIndex = idx,
            positionMs = pos,
            durationMs = dur,
            isPlaying = playing,
            isBuffering = buffering,
            bufferedPositionMs = bufPos,
            bufferedFraction = bufFrac,
            volumePercent = vol,
        )
        if (nextState != curState) {
            _state.value = nextState
        }
        val nowElapsed = SystemClock.elapsedRealtime()
        if (BookProgressHelper.shouldPersistPeriodically(playing, nowElapsed, lastPeriodicPersistElapsedMs)) {
            persistCurrentPosition()
        }
    }

    /**
     * Если открытая в плеере книга сейчас стоит НА ПАУЗЕ, а по синхронизации прилетела более свежая позиция —
     * тихо переставляем главу и время в плеере без автостарта и без ложного пуша обратно.
     */
    fun applySyncedPositionIfPaused(
        matchesBook: (LocalBook) -> Boolean,
        chapterIndex: Int,
        positionMs: Long,
    ) {
        val book = activeBook ?: return
        if (_state.value.isPlaying) return
        if (!matchesBook(book) || book.chapters.isEmpty()) return
        val safeIdx = chapterIndex.coerceIn(0, book.chapters.lastIndex)
        val safePos = positionMs.coerceAtLeast(0L)
        val cur = _state.value
        if (cur.currentChapterIndex == safeIdx && kotlin.math.abs(cur.positionMs - safePos) < 1_500L) return

        activeBook = book.copy(lastChapterIndex = safeIdx, lastPositionMs = safePos)
        _state.value = cur.copy(
            currentChapterIndex = safeIdx,
            positionMs = safePos,
        )
        scope.launch(Dispatchers.Main) {
            val mc = controller
            if (mc != null && !mc.isPlaying && safeIdx in 0 until mc.mediaItemCount) {
                mc.seekTo(safeIdx, safePos)
            }
        }
    }

    fun shouldPersistOnExit(): Boolean = _state.value.isPlaying

    private fun persistCurrentPosition(triggerSync: Boolean = false) {
        val book = activeBook ?: return
        lastPeriodicPersistElapsedMs = SystemClock.elapsedRealtime()
        val st = _state.value
        scope.launch(Dispatchers.IO) {
            userDatabase.savePlaybackProgress(
                bookId = book.id,
                title = book.title,
                author = book.author,
                folderPath = book.folderPath,
                coverPath = (book.coverModel as? File)?.absolutePath,
                chapterIndex = st.currentChapterIndex,
                positionMs = st.positionMs,
                totalChapters = book.chapters.size,
            )
            if (triggerSync) {
                onPlaybackPausedOrPersisted?.invoke()
            }
        }
    }

    /**
     * Синхронно сбрасывает текущую позицию активной книги в базу (например, перед переносом на сервер).
     */
    suspend fun persistCurrentPositionNow() {
        val book = activeBook ?: return
        val (idx, pos) = withContext(Dispatchers.Main) {
            val mc = controller
            if (mc != null) {
                syncFromPlayer()
                val curIdx = mc.currentMediaItemIndex.coerceIn(0, (book.chapters.size - 1).coerceAtLeast(0))
                val curPos = mc.currentPosition.coerceAtLeast(0L)
                curIdx to curPos
            } else {
                val st = _state.value
                st.currentChapterIndex to st.positionMs
            }
        }
        withContext(Dispatchers.IO) {
            userDatabase.savePlaybackProgress(
                bookId = book.id,
                title = book.title,
                author = book.author,
                folderPath = book.folderPath,
                coverPath = (book.coverModel as? File)?.absolutePath,
                chapterIndex = idx,
                positionMs = pos,
                totalChapters = book.chapters.size,
            )
        }
    }
}
