package android.media

import org.jaudiotagger.audio.AudioFileIO
import org.jaudiotagger.tag.FieldKey
import java.io.File
import java.util.logging.Level
import java.util.logging.Logger

class MediaMetadataRetriever {
    private var currentFile: File? = null

    fun setDataSource(path: String) {
        currentFile = File(path)
    }

    val embeddedPicture: ByteArray?
        get() {
            val f = currentFile ?: return null
            if (!f.exists() || !f.isFile) return null
            return runCatching {
                val af = AudioFileIO.read(f)
                af.tag?.firstArtwork?.binaryData
            }.getOrNull()
        }

    fun extractMetadata(keyCode: Int): String? {
        val f = currentFile ?: return null
        if (!f.exists() || !f.isFile) return null
        return runCatching {
            val af = AudioFileIO.read(f)
            if (keyCode == METADATA_KEY_DURATION) {
                val ms = (af.audioHeader.preciseTrackLength * 1000.0).toLong()
                return@runCatching if (ms > 0L) ms.toString() else null
            }
            val tag = af.tag ?: return@runCatching null
            when (keyCode) {
                METADATA_KEY_ALBUMARTIST -> tag.getFirst(FieldKey.ALBUM_ARTIST)?.takeIf { it.isNotBlank() }
                METADATA_KEY_ARTIST -> tag.getFirst(FieldKey.ARTIST)?.takeIf { it.isNotBlank() }
                METADATA_KEY_ALBUM -> tag.getFirst(FieldKey.ALBUM)?.takeIf { it.isNotBlank() }
                METADATA_KEY_TITLE -> tag.getFirst(FieldKey.TITLE)?.takeIf { it.isNotBlank() }
                else -> null
            }
        }.getOrNull()
    }

    fun release() {
        currentFile = null
    }

    companion object {
        const val METADATA_KEY_ALBUM = 1
        const val METADATA_KEY_ARTIST = 2
        const val METADATA_KEY_TITLE = 7
        const val METADATA_KEY_DURATION = 9
        const val METADATA_KEY_ALBUMARTIST = 13

        init {
            // Отключаем шумные INFO-логи JAudioTagger в консоли
            runCatching {
                Logger.getLogger("org.jaudiotagger").level = Level.OFF
            }
        }
    }
}
