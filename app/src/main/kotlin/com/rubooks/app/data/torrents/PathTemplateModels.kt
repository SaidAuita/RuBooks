package com.rubooks.app.data.torrents

import kotlinx.serialization.Serializable

/**
 * Режим работы интеграции с удалёнными торрент-клиентами.
 * После обновления приложения по умолчанию остаётся [LEGACY_WATCH_FOLDER].
 */
@Serializable
enum class DownloadIntegrationMode(
    val titleRu: String,
    val subtitleRu: String,
) {
    LEGACY_WATCH_FOLDER(
        titleRu = "Старая система — SMB Watch Folder",
        subtitleRu = "Классическая отправка .magnet / .torrent файлов в выбранную папку обмена",
    ),
    MANAGED_TORRENT_CLIENT(
        titleRu = "Новая система — Торрент-сервер + папки",
        subtitleRu = "Прямая отправка в qBittorrent / Synology с расчётом конечного пути по шаблону",
    ),
    DISABLED_REMOTE(
        titleRu = "Удалённая отправка отключена",
        subtitleRu = "Новая система остановлена; книги можно скачивать только локально на телефон",
    ),
}

@Serializable
enum class BookMediaType(
    val dirLabel: String,
    val titleRu: String,
) {
    AUDIOBOOK("AudioBooks", "Аудиокниги"),
    EBOOK("EBooks", "Электронные книги"),
}

@Serializable
enum class EmptyValueBehavior(val titleRu: String) {
    SKIP_SEGMENT("Пропускать пустую папку"),
    USE_FALLBACK("Подставлять значение по умолчанию"),
}

enum class PathVariable(
    val token: String,
    val labelRu: String,
    val descriptionRu: String,
    val supportsDefaultFallback: Boolean = true,
    val showInUi: Boolean = true,
) {
    AUTHOR("{author}", "Автор", "Автор произведения"),
    TITLE("{title}", "Название", "Название книги (очищенное от префикса автора)"),
    GENRE("{genre}", "Жанр", "Основной жанр или категория каталога"),
    YEAR_WRITTEN("{year_written}", "Год написания", "Только год написания произведения"),
    YEAR_RELEASE("{year_release}", "Год издания", "Год выпуска аудиокниги или издания"),
    YEAR_TORRENT("{year_torrent}", "Год раздачи", "Год появления раздачи на трекере"),
    READER("{reader}", "Чтец", "Исполнитель / чтец аудиокниги"),
    SERIES("{series}", "Серия", "Цикл / серия книг"),
    SEQUENCE("{sequence}", "№ в серии", "Номер книги в серии"),
    TYPE("{type}", "Тип", "AudioBooks", showInUi = false),
    LANGUAGE("{language}", "Язык", "Язык произведения"),
    PUBLISHER("{publisher}", "Издательство", "Издательство"),
    FORMAT("{format}", "Формат", "Аудиокодек или формат файла (MP3, M4B...)");

    companion object {
        private val byToken = entries.associateBy { it.token.lowercase() }

        val uiEntries: List<PathVariable> = entries.filter { it.showInUi }

        fun fromToken(token: String): PathVariable? = byToken[token.trim().lowercase()]
    }
}

@Serializable
data class MissingValuePolicyConfig(
    val emptyBehavior: EmptyValueBehavior = EmptyValueBehavior.SKIP_SEGMENT,
    val stripAuthorPrefixFromTitle: Boolean = true,
    val defaultAuthor: String = "Неизвестный автор",
    val defaultTitle: String = "Без названия",
    val defaultGenre: String = "Без жанра",
    val defaultYearWritten: String = "Без года написания",
    val defaultYearRelease: String = "Без года издания",
    val defaultYearTorrent: String = "Без года раздачи",
    val defaultReader: String = "Неизвестный чтец",
    val defaultSeries: String = "Без серии",
    val defaultSequence: String = "",
    val defaultLanguage: String = "Русский",
    val defaultPublisher: String = "Без издательства",
    val defaultFormat: String = "MP3",
) {
    fun fallbackFor(variable: PathVariable): String = when (variable) {
        PathVariable.AUTHOR -> defaultAuthor
        PathVariable.TITLE -> defaultTitle
        PathVariable.GENRE -> defaultGenre
        PathVariable.YEAR_WRITTEN -> defaultYearWritten
        PathVariable.YEAR_RELEASE -> defaultYearRelease
        PathVariable.YEAR_TORRENT -> defaultYearTorrent
        PathVariable.READER -> defaultReader
        PathVariable.SERIES -> defaultSeries
        PathVariable.SEQUENCE -> defaultSequence
        PathVariable.TYPE -> BookMediaType.AUDIOBOOK.dirLabel
        PathVariable.LANGUAGE -> defaultLanguage
        PathVariable.PUBLISHER -> defaultPublisher
        PathVariable.FORMAT -> defaultFormat
    }.trim()
}

@Serializable
data class PathTemplate(
    val id: String,
    val name: String,
    val pattern: String,
    val bookType: BookMediaType? = null,
    val isBuiltIn: Boolean = false,
)

data class BookPathMetadata(
    val topicId: String,
    val author: String,
    val title: String,
    val rawTitle: String,
    val genre: String,
    val yearWritten: String,
    val yearRelease: String,
    val yearTorrent: String,
    val reader: String,
    val series: String,
    val sequence: String,
    val bookType: BookMediaType,
    val language: String,
    val publisher: String,
    val format: String,
) {
    fun rawValueFor(variable: PathVariable): String = when (variable) {
        PathVariable.AUTHOR -> author
        PathVariable.TITLE -> title
        PathVariable.GENRE -> genre
        PathVariable.YEAR_WRITTEN -> yearWritten
        PathVariable.YEAR_RELEASE -> yearRelease
        PathVariable.YEAR_TORRENT -> yearTorrent
        PathVariable.READER -> reader
        PathVariable.SERIES -> series
        PathVariable.SEQUENCE -> sequence
        PathVariable.TYPE -> bookType.dirLabel
        PathVariable.LANGUAGE -> language
        PathVariable.PUBLISHER -> publisher
        PathVariable.FORMAT -> format
    }
}

data class PathRenderResult(
    val templatePattern: String,
    val segments: List<String>,
    val relativePath: String,
    val smbRelativePath: String,
    val windowsFullPath: String,
    val synologyDestination: String,
    val missingVariables: List<PathVariable>,
    val usedFallbackVariables: List<PathVariable>,
    val warnings: List<String>,
    val validationError: String? = null,
) {
    val isValid: Boolean
        get() = validationError == null && segments.isNotEmpty()
}
