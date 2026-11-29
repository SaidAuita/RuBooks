package com.rubooks.app.player

import android.content.ComponentName
import android.content.Context
import android.net.Uri
import androidx.core.content.ContextCompat
import androidx.media3.common.MediaItem
import androidx.media3.common.MediaMetadata
import androidx.media3.common.Player
import androidx.media3.session.MediaController
import androidx.media3.session.SessionToken
import com.rubooks.app.data.library.UserDatabase
import com.rubooks.app.data.model.LocalBook
import com.rubooks.app.data.model.LocalChapter
import com.rubooks.app.data.model.TorrentDownloadItem
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import java.io.File

data class PlayerUiState(
    val activeBookId: String? = null,
    val title: String = "",
    val author: String = "",
    val coverModel: Any? = null,
    val chapters: List<LocalChapter> = emptyList(),
    val currentChapterIndex: Int = 0,
    val positionMs: Long = 0L,
    val durationMs: Long = 0L,
    val isPlaying: Boolean = false,
    val playbackSpeed: Float = 1.0f,
    val isIncompleteTorrent: Boolean = false,
) {
    val hasActiveBook: Boolean get() = activeBookId != null && chapters.isNotEmpty()
    val currentChapterTitle: String
        get() = chapters.getOrNull(currentChapterIndex)?.title ?: ""
}

class AudioPlayerController(
    private val context: Context,
    private val userDatabase: UserDatabase,
) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)
    private var controller: MediaController? = null
    private var activeBook: LocalBook? = null

    private val _state = MutableStateFlow(PlayerUiState())
    val state: StateFlow<PlayerUiState> = _state.asStateFlow()

    init {
        connectController()
        scope.launch {
            while (isActive) {
                syncFromPlayer()
                delay(1000L)
            }
        }
    }

    private fun connectController(onReady: (() -> Unit)? = null) {
        if (controller != null) {
            onReady?.invoke()
            return
        }
        val token = SessionToken(context, ComponentName(context, PlaybackService::class.java))
        val future = MediaController.Builder(context, token).buildAsync()
        future.addListener(
            {
                runCatching {
                    val mc = future.get()
                    controller = mc
                    mc.addListener(
                        object : Player.Listener {
                            override fun onIsPlayingChanged(isPlaying: Boolean) {
                                syncFromPlayer()
                                if (!isPlaying) persistCurrentPosition()
                            }

                            override fun onMediaItemTransition(mediaItem: MediaItem?, reason: Int) {
                                syncFromPlayer()
                                persistCurrentPosition()
                            }
                        },
                    )
                    onReady?.invoke()
                }
            },
            ContextCompat.getMainExecutor(context),
        )
    }

    fun playLocalBook(book: LocalBook, startChapter: Int = book.lastChapterIndex, startPositionMs: Long = book.lastPositionMs) {
        if (book.chapters.isEmpty()) return
        activeBook = book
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
            val safeIdx = startChapter.coerceIn(0, items.lastIndex)
            mc.setMediaItems(items, safeIdx, startPositionMs.coerceAtLeast(0L))
            mc.prepare()
            mc.play()
            _state.value = _state.value.copy(
                activeBookId = book.id,
                title = book.title,
                author = book.author,
                coverModel = book.coverModel,
                chapters = book.chapters,
                currentChapterIndex = safeIdx,
                isPlaying = true,
                isIncompleteTorrent = book.isIncompleteTorrent,
            )
        }
    }

    /**
     * Plays an actively downloading torrent as soon as at least 1 audio file has completed.
     * Also appends newly downloaded chapters seamlessly if the same book is already playing.
     */
    fun playOrUpdateFromTorrent(item: TorrentDownloadItem) {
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
            // Dynamically append any newly completed chapters without interrupting playback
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

        val book = LocalBook(
            id = bookId,
            title = item.title,
            author = item.author,
            folderPath = item.savePath,
            coverModel = item.coverModel,
            chapters = chapters,
            isIncompleteTorrent = item.progress < 0.999f,
        )
        playLocalBook(book, startChapter = 0, startPositionMs = 0L)
    }

    fun togglePlayPause() {
        val mc = controller ?: return
        if (mc.isPlaying) {
            mc.pause()
        } else {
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
    }

    fun selectChapter(index: Int) {
        val mc = controller ?: return
        if (index in 0 until mc.mediaItemCount) {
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

    private fun syncFromPlayer() {
        val mc = controller ?: return
        val book = activeBook ?: return
        val idx = mc.currentMediaItemIndex.coerceIn(0, (book.chapters.size - 1).coerceAtLeast(0))
        val pos = mc.currentPosition.coerceAtLeast(0L)
        val dur = mc.duration.takeIf { it > 0L } ?: 0L
        _state.value = _state.value.copy(
            currentChapterIndex = idx,
            positionMs = pos,
            durationMs = dur,
            isPlaying = mc.isPlaying,
        )
        if (mc.isPlaying && (pos / 1000L) % 5L == 0L) {
            persistCurrentPosition()
        }
    }

    private fun persistCurrentPosition() {
        val book = activeBook ?: return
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
        }
    }
}
