package com.rubooks.app.data.model

import com.rubooks.app.data.library.BookProgressRecord
import com.rubooks.app.data.library.ManagedTorrentTaskRecord
import com.rubooks.app.player.PlayerUiState
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import java.io.ByteArrayOutputStream
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.TimeZone
import java.util.zip.GZIPOutputStream

@Serializable
data class BookRatingRecord(
    val ratingKey: String,
    val topicId: String? = null,
    val rating: Int,
    val title: String,
    val author: String = "",
    val performer: String = "",
    val genres: String = "",
    val series: String = "",
    val releaseYear: String = "",
    val duration: String = "",
    val coverPath: String? = null,
    val listenedAtMs: Long = 0L,
    val ratedAtMs: Long = 0L,
    val updatedAtMs: Long = 0L,
)

data class BookRatingTarget(
    val topicId: String? = null,
    val title: String,
    val author: String = "",
    val performer: String = "",
    val genres: String = "",
    val series: String = "",
    val releaseYear: String = "",
    val duration: String = "",
    val coverPath: String? = null,
    val coverModel: Any? = null,
    val suggestedListenedAtMs: Long = 0L,
) {
    companion object {
        fun fromCatalogBook(book: CatalogBook, suggestedListenedAtMs: Long = 0L): BookRatingTarget =
            BookRatingTarget(
                topicId = BookRatingResolver.canonicalTopicId(book.topicId),
                title = book.title,
                author = book.author,
                performer = book.performer,
                genres = book.genres.ifBlank { CatalogCategoryHelper.formatDisplayName(book.category) },
                series = book.series,
                releaseYear = book.releaseYear,
                duration = book.duration,
                coverPath = book.localCoverFile?.absolutePath ?: book.coverUrl,
                coverModel = book.coverModel,
                suggestedListenedAtMs = suggestedListenedAtMs,
            )

        fun fromLocalBook(book: LocalBook): BookRatingTarget {
            val resolvedTopic = BookRatingResolver.canonicalTopicId(book.matchedTopicId)
                ?: BookRatingResolver.canonicalNumericTopicId(book.id)
            val listened = if (book.lastChapterIndex > 0 || book.lastPositionMs > 0L) {
                book.updatedAtMs
            } else {
                0L
            }
            return BookRatingTarget(
                topicId = resolvedTopic,
                title = book.title,
                author = book.author,
                performer = book.performer,
                coverPath = (book.coverModel as? File)?.absolutePath,
                coverModel = book.coverModel,
                suggestedListenedAtMs = listened,
            )
        }

        fun fromRemoteBook(remote: RemoteServerBook, suggestedListenedAtMs: Long = 0L): BookRatingTarget =
            BookRatingTarget(
                topicId = BookRatingResolver.canonicalTopicId(remote.matchedTopicId),
                title = remote.matchedTitle?.takeIf { it.isNotBlank() } ?: remote.name,
                author = remote.matchedAuthor.orEmpty(),
                performer = remote.matchedPerformer.orEmpty(),
                coverModel = remote.coverModel,
                suggestedListenedAtMs = suggestedListenedAtMs,
            )

        fun fromManagedTask(task: ManagedTorrentTaskRecord, suggestedListenedAtMs: Long = 0L): BookRatingTarget =
            BookRatingTarget(
                topicId = BookRatingResolver.canonicalTopicId(task.topicId),
                title = task.title,
                author = task.author,
                genres = task.genre,
                coverPath = task.coverUrl,
                coverModel = task.coverModel ?: task.coverUrl?.takeIf { it.isNotBlank() },
                suggestedListenedAtMs = suggestedListenedAtMs,
            )

        fun fromTorrentDownload(item: TorrentDownloadItem, suggestedListenedAtMs: Long = 0L): BookRatingTarget =
            BookRatingTarget(
                topicId = BookRatingResolver.canonicalTopicId(item.topicId),
                title = item.title,
                author = item.author,
                coverPath = (item.coverModel as? File)?.absolutePath ?: (item.coverModel as? String),
                coverModel = item.coverModel,
                suggestedListenedAtMs = suggestedListenedAtMs,
            )

        fun fromHomeTracked(tracked: HomeTrackedBook, suggestedListenedAtMs: Long = 0L): BookRatingTarget =
            BookRatingTarget(
                topicId = BookRatingResolver.canonicalTopicId(tracked.topicId),
                title = tracked.title,
                author = tracked.author,
                coverModel = tracked.coverModel,
                suggestedListenedAtMs = suggestedListenedAtMs,
            )

        fun fromProgressRecord(record: BookProgressRecord, coverModel: Any? = null): BookRatingTarget =
            BookRatingTarget(
                topicId = BookRatingResolver.canonicalNumericTopicId(record.bookId),
                title = record.title,
                author = record.author,
                coverPath = record.coverPath,
                coverModel = coverModel,
                suggestedListenedAtMs = record.updatedAtMs,
            )

        fun fromPlayerState(state: PlayerUiState, nowMs: Long = System.currentTimeMillis()): BookRatingTarget =
            BookRatingTarget(
                topicId = BookRatingResolver.canonicalNumericTopicId(state.activeBookId),
                title = state.title,
                author = state.author,
                performer = state.performer,
                coverModel = state.coverModel,
                suggestedListenedAtMs = nowMs,
            )

        fun fromRatingRecord(record: BookRatingRecord, coverModel: Any? = null): BookRatingTarget =
            BookRatingTarget(
                topicId = record.topicId,
                title = record.title,
                author = record.author,
                performer = record.performer,
                genres = record.genres,
                series = record.series,
                releaseYear = record.releaseYear,
                duration = record.duration,
                coverPath = record.coverPath,
                coverModel = coverModel,
                suggestedListenedAtMs = record.listenedAtMs,
            )
    }
}

object BookRatingResolver {
    private val nonWordRegex = Regex("[^\\p{L}\\p{N}]+")
    private val dashSplitRegex = Regex("\\s+[-–—]\\s+")

    fun canonicalTopicId(raw: String?): String? {
        val clean = raw?.trim().orEmpty()
        if (clean.isEmpty()) return null
        if (clean.startsWith("local_", ignoreCase = true) || clean.startsWith("smb:", ignoreCase = true)) {
            return null
        }
        return clean
    }

    fun canonicalNumericTopicId(raw: String?): String? {
        val clean = raw?.trim().orEmpty()
        return clean.takeIf { it.isNotEmpty() && it.all(Char::isDigit) }
    }

    fun normalizeToken(raw: String): String =
        raw.trim()
            .lowercase(Locale.ROOT)
            .replace('ё', 'е')
            .replace(nonWordRegex, " ")
            .trim()

    fun metaKey(author: String, title: String): String {
        val normAuthor = normalizeToken(author)
        val normTitle = normalizeToken(title)
        return "meta:$normAuthor|$normTitle"
    }

    fun buildKey(topicId: String?, author: String, title: String): String {
        val cleanTopic = canonicalTopicId(topicId)
        if (cleanTopic != null) return "topic:$cleanTopic"
        return metaKey(author, title)
    }

    internal fun splitAuthorTitleIfCombined(rawTitle: String): Pair<String, String>? {
        val parts = dashSplitRegex.split(rawTitle.trim(), limit = 2)
        if (parts.size != 2) return null
        val left = parts[0].trim()
        val right = parts[1].trim()
        if (left.length < 3 || right.length < 3) return null
        return left to right
    }
}

class BookRatingLookup(
    val records: List<BookRatingRecord>,
) {
    private val byKey: Map<String, BookRatingRecord>
    private val byTopicId: Map<String, BookRatingRecord>
    private val byMetaKey: Map<String, BookRatingRecord>
    private val byUniqueNormTitle: Map<String, BookRatingRecord>

    init {
        val keyMap = HashMap<String, BookRatingRecord>(records.size)
        val topicMap = HashMap<String, BookRatingRecord>(records.size)
        val metaMap = HashMap<String, BookRatingRecord>(records.size)
        val titleCounts = HashMap<String, Int>(records.size)
        val titleFirst = HashMap<String, BookRatingRecord>(records.size)

        for (rec in records) {
            keyMap[rec.ratingKey] = rec
            BookRatingResolver.canonicalTopicId(rec.topicId)?.let { tid ->
                val prev = topicMap[tid]
                if (prev == null || rec.updatedAtMs >= prev.updatedAtMs) {
                    topicMap[tid] = rec
                }
            }
            val mk = BookRatingResolver.metaKey(rec.author, rec.title)
            val prevMeta = metaMap[mk]
            if (prevMeta == null || rec.updatedAtMs >= prevMeta.updatedAtMs) {
                metaMap[mk] = rec
            }
            val normTitle = BookRatingResolver.normalizeToken(rec.title)
            if (normTitle.length >= 6) {
                titleCounts[normTitle] = (titleCounts[normTitle] ?: 0) + 1
                titleFirst[normTitle] = rec
            }
        }

        byKey = keyMap
        byTopicId = topicMap
        byMetaKey = metaMap
        byUniqueNormTitle = buildMap {
            for ((normTitle, count) in titleCounts) {
                if (count == 1) {
                    titleFirst[normTitle]?.let { put(normTitle, it) }
                }
            }
        }
    }

    fun resolve(target: BookRatingTarget): BookRatingRecord? =
        resolve(topicId = target.topicId, author = target.author, title = target.title)

    fun resolve(topicId: String?, author: String, title: String): BookRatingRecord? {
        val cleanTopic = BookRatingResolver.canonicalTopicId(topicId)
        if (cleanTopic != null) {
            byTopicId[cleanTopic]?.let { return it }
            byKey["topic:$cleanTopic"]?.let { return it }
        }
        if (title.isNotBlank()) {
            val mk = BookRatingResolver.metaKey(author, title)
            byMetaKey[mk]?.let { return it }

            if (author.isBlank()) {
                BookRatingResolver.splitAuthorTitleIfCombined(title)?.let { (guessedAuthor, guessedTitle) ->
                    byMetaKey[BookRatingResolver.metaKey(guessedAuthor, guessedTitle)]?.let { return it }
                    val normGuessedTitle = BookRatingResolver.normalizeToken(guessedTitle)
                    byUniqueNormTitle[normGuessedTitle]?.let { return it }
                }
            }
            val normTitle = BookRatingResolver.normalizeToken(title)
            byUniqueNormTitle[normTitle]?.let { return it }
        }
        return null
    }

    companion object {
        val EMPTY = BookRatingLookup(emptyList())
    }
}

enum class BookRatingsExportFormat(
    val id: String,
    val titleRu: String,
    val subtitleRu: String,
    val extension: String,
    val mimeType: String,
) {
    MARKDOWN(
        id = "md",
        titleRu = "Компактный текст (.md)",
        subtitleRu = "Сразу загружается в чат ChatGPT / Claude / Gemini / DeepSeek",
        extension = "md",
        mimeType = "text/markdown",
    ),
    JSON_GZIP(
        id = "json_gz",
        titleRu = "Сжатый архив (.json.gz)",
        subtitleRu = "Минимальный размер файла (GZIP-сжатие JSON со всеми полями)",
        extension = "json.gz",
        mimeType = "application/gzip",
    );

    fun buildFileName(dateTag: String): String = "rubooks-ratings-llm-$dateTag.$extension"
}

enum class BookRatingsSortOrder(val labelRu: String) {
    RECENT_RATED("Недавно оценённые"),
    RECENT_LISTENED("По дате прослушивания"),
    RATING_DESC("Сначала 5★"),
    RATING_ASC("Сначала 1★"),
    AUTHOR("По автору"),
}

data class CatalogBookExportEnrichment(
    val topicId: String,
    val author: String = "",
    val performer: String = "",
    val genres: String = "",
    val series: String = "",
    val releaseYear: String = "",
    val duration: String = "",
    val rawDescription: String = "",
)

@Serializable
data class LlmExportedBookItem(
    @SerialName("r") val rating: Int,
    @SerialName("t") val title: String,
    @SerialName("a") val author: String = "",
    @SerialName("p") val performer: String = "",
    @SerialName("g") val genres: String = "",
    @SerialName("s") val series: String = "",
    @SerialName("y") val year: String = "",
    @SerialName("d") val duration: String = "",
    @SerialName("listened") val listenedDate: String = "",
    @SerialName("rated") val ratedDate: String = "",
    @SerialName("id") val topicId: String = "",
    @SerialName("sum") val summary: String = "",
)

@Serializable
data class LlmTasteProfileSummary(
    val totalRated: Int,
    val averageRating: Double,
    val distribution: Map<String, Int>,
    val favoriteAuthors: List<String>,
    val favoriteGenres: List<String>,
    val favoritePerformers: List<String>,
    val dislikedAuthorsOrGenres: List<String>,
)

@Serializable
data class LlmTasteExportPayload(
    val schema: String = "rubooks_llm_taste_v1",
    val exportedAt: String,
    val promptForLlm: String,
    val profile: LlmTasteProfileSummary,
    val books: List<LlmExportedBookItem>,
)

object BookRatingsLlmExporter {
    private val compactJson = Json {
        encodeDefaults = false
        explicitNulls = false
    }

    private val techLineRegex = Regex(
        "^(?:год выпуска|фамилия автора|имя автора|исполнитель|чтец|цикл/серия|номер книги|жанр|издательство|тип аудиокниги|аудио\\s*кодек|битрейт|время звучания|продолжительность|размер|доп\\.?\\s*информация)\\s*:",
        setOf(RegexOption.IGNORE_CASE),
    )
    private val bbTagRegex = Regex("\\[/?[a-zA-Z0-9_=\\s\"'#*-]+]")
    private val multiSpaceRegex = Regex("\\s+")

    fun extractCleanPlotSnippet(rawDescription: String, maxChars: Int = 165): String {
        if (rawDescription.isBlank()) return ""
        val cleanedLines = rawDescription
            .replace("\r\n", "\n")
            .lineSequence()
            .map { bbTagRegex.replace(it, " ").trim() }
            .filter { line ->
                line.isNotEmpty() && !techLineRegex.containsMatchIn(line)
            }
            .map { line ->
                line.replaceFirst(Regex("^(?:описание|аннотация|о\\s+книге)\\s*:\\s*", RegexOption.IGNORE_CASE), "")
                    .trim()
            }
            .filter { it.length >= 12 }
            .toList()

        val joined = multiSpaceRegex.replace(cleanedLines.joinToString(" "), " ").trim()
        if (joined.isEmpty()) return ""
        if (joined.length <= maxChars) return joined
        val cut = joined.take(maxChars)
        val lastSpace = cut.lastIndexOf(' ')
        return (if (lastSpace >= maxChars / 2) cut.substring(0, lastSpace) else cut).trimEnd('.', ',', ';', ':', '-') + "…"
    }

    fun formatIsoDate(timestampMs: Long): String {
        if (timestampMs <= 0L) return ""
        val fmt = SimpleDateFormat("yyyy-MM-dd", Locale.US).apply {
            timeZone = TimeZone.getDefault()
        }
        return fmt.format(Date(timestampMs))
    }

    fun buildPayload(
        records: List<BookRatingRecord>,
        enrichments: Map<String, CatalogBookExportEnrichment> = emptyMap(),
        nowMs: Long = System.currentTimeMillis(),
    ): LlmTasteExportPayload {
        val sorted = records
            .filter { it.rating in 1..5 }
            .sortedWith(
                compareByDescending<BookRatingRecord> { it.rating }
                    .thenByDescending { if (it.listenedAtMs > 0L) it.listenedAtMs else it.updatedAtMs }
                    .thenBy { it.author.lowercase(Locale.ROOT) }
                    .thenBy { it.title.lowercase(Locale.ROOT) },
            )

        val items = sorted.map { rec ->
            val enr = rec.topicId?.let { enrichments[it] }
            val author = rec.author.ifBlank { enr?.author.orEmpty() }.trim()
            val performer = rec.performer.ifBlank { enr?.performer.orEmpty() }.trim()
            val genres = rec.genres.ifBlank { enr?.genres.orEmpty() }.trim()
            val series = rec.series.ifBlank { enr?.series.orEmpty() }.trim()
            val year = rec.releaseYear.ifBlank { enr?.releaseYear.orEmpty() }.trim()
            val duration = rec.duration.ifBlank { enr?.duration.orEmpty() }.trim()
            val summary = enr?.rawDescription?.let { extractCleanPlotSnippet(it) }.orEmpty()

            LlmExportedBookItem(
                rating = rec.rating,
                title = rec.title.trim(),
                author = author,
                performer = performer,
                genres = genres,
                series = series,
                year = year,
                duration = duration,
                listenedDate = formatIsoDate(rec.listenedAtMs),
                ratedDate = formatIsoDate(rec.ratedAtMs.takeIf { it > 0L } ?: rec.updatedAtMs),
                topicId = rec.topicId.orEmpty(),
                summary = summary,
            )
        }

        val total = items.size
        val avg = if (total > 0) {
            kotlin.math.round((items.sumOf { it.rating }.toDouble() / total) * 100.0) / 100.0
        } else {
            0.0
        }
        val dist = (5 downTo 1).associate { star -> "${star}★" to items.count { it.rating == star } }

        val liked = items.filter { it.rating >= 4 }
        val disliked = items.filter { it.rating <= 2 }

        val favAuthors = topTokens(liked.map { it.author }, limit = 8)
        val favGenres = topTokens(liked.flatMap { splitMultiValues(it.genres) }, limit = 8)
        val favPerformers = topTokens(liked.flatMap { splitMultiValues(it.performer) }, limit = 6)
        val antiPrefs = topTokens(
            disliked.map { it.author } + disliked.flatMap { splitMultiValues(it.genres) },
            limit = 6,
        )

        val prompt = "Ниже мой профиль прочитанных и прослушанных книг с личными оценками от 1 до 5 звёзд " +
            "(5★ — восторг, 4★ — понравилось, 3★ — средне, 1–2★ — не понравилось) и датами прослушивания. " +
            "Проанализируй мои вкусы (жанры, авторов, атмосферу, чтецов и то, что мне НЕ нравится), " +
            "НЕ предлагай книги из этого списка и подбери 10–15 новых книг/аудиокниг по моему вкусу с кратким объяснением, почему каждая подойдёт."

        return LlmTasteExportPayload(
            exportedAt = formatIsoDate(nowMs),
            promptForLlm = prompt,
            profile = LlmTasteProfileSummary(
                totalRated = total,
                averageRating = avg,
                distribution = dist,
                favoriteAuthors = favAuthors,
                favoriteGenres = favGenres,
                favoritePerformers = favPerformers,
                dislikedAuthorsOrGenres = antiPrefs,
            ),
            books = items,
        )
    }

    fun buildMarkdownBytes(
        records: List<BookRatingRecord>,
        enrichments: Map<String, CatalogBookExportEnrichment> = emptyMap(),
        nowMs: Long = System.currentTimeMillis(),
    ): ByteArray {
        val payload = buildPayload(records, enrichments, nowMs)
        val p = payload.profile
        val sb = StringBuilder(payload.books.size * 180 + 1024)
        sb.appendLine("# Мои книжные оценки (RuBooks) — профиль для подбора книг")
        sb.appendLine()
        sb.appendLine("> **Задание для ИИ:** ${payload.promptForLlm}")
        sb.appendLine()
        sb.appendLine("## Сводка профиля (${payload.exportedAt})")
        val distLine = p.distribution.entries.joinToString(", ") { "${it.key}: ${it.value}" }
        sb.appendLine("- Оценено книг: **${p.totalRated}** | Средняя оценка: **${p.averageRating}★** ($distLine)")
        if (p.favoriteAuthors.isNotEmpty()) {
            sb.appendLine("- Любимые авторы (4–5★): ${p.favoriteAuthors.joinToString(", ")}")
        }
        if (p.favoriteGenres.isNotEmpty()) {
            sb.appendLine("- Любимые жанры (4–5★): ${p.favoriteGenres.joinToString(", ")}")
        }
        if (p.favoritePerformers.isNotEmpty()) {
            sb.appendLine("- Любимые чтецы: ${p.favoritePerformers.joinToString(", ")}")
        }
        if (p.dislikedAuthorsOrGenres.isNotEmpty()) {
            sb.appendLine("- Не зашло (1–2★): ${p.dislikedAuthorsOrGenres.joinToString(", ")}")
        }

        for (star in 5 downTo 1) {
            val group = payload.books.filter { it.rating == star }
            if (group.isEmpty()) continue
            sb.appendLine()
            sb.appendLine("## Оценка ${star}★ (${group.size})")
            for (b in group) {
                sb.append("- ")
                if (b.author.isNotBlank()) {
                    sb.append(b.author).append(" — ")
                }
                sb.append(b.title)
                if (b.series.isNotBlank()) {
                    sb.append(" [").append(b.series).append(']')
                }
                val metaParts = buildList {
                    if (b.genres.isNotBlank()) add(b.genres)
                    if (b.performer.isNotBlank()) add("чтец: ${b.performer}")
                    if (b.year.isNotBlank()) add(b.year)
                    if (b.listenedDate.isNotBlank()) add("прослушано: ${b.listenedDate}")
                }
                if (metaParts.isNotEmpty()) {
                    sb.append(" | ").append(metaParts.joinToString(" · "))
                }
                if (b.summary.isNotBlank()) {
                    sb.append(" — ").append(b.summary)
                }
                sb.appendLine()
            }
        }
        return sb.toString().toByteArray(Charsets.UTF_8)
    }

    fun buildGzippedJsonBytes(
        records: List<BookRatingRecord>,
        enrichments: Map<String, CatalogBookExportEnrichment> = emptyMap(),
        nowMs: Long = System.currentTimeMillis(),
    ): ByteArray {
        val payload = buildPayload(records, enrichments, nowMs)
        val rawJson = compactJson.encodeToString(payload).toByteArray(Charsets.UTF_8)
        val bos = ByteArrayOutputStream(rawJson.size / 2 + 128)
        GZIPOutputStream(bos).use { gz ->
            gz.write(rawJson)
        }
        return bos.toByteArray()
    }

    fun buildExportBytes(
        format: BookRatingsExportFormat,
        records: List<BookRatingRecord>,
        enrichments: Map<String, CatalogBookExportEnrichment> = emptyMap(),
        nowMs: Long = System.currentTimeMillis(),
    ): ByteArray = when (format) {
        BookRatingsExportFormat.MARKDOWN -> buildMarkdownBytes(records, enrichments, nowMs)
        BookRatingsExportFormat.JSON_GZIP -> buildGzippedJsonBytes(records, enrichments, nowMs)
    }

    private fun splitMultiValues(raw: String): List<String> =
        raw.split(',', ';', '/')
            .map { CatalogCategoryHelper.formatDisplayName(it).trim() }
            .filter { it.length >= 2 }

    private fun topTokens(values: List<String>, limit: Int): List<String> {
        val counts = LinkedHashMap<String, Pair<String, Int>>()
        for (raw in values) {
            val clean = raw.trim()
            if (clean.length < 2) continue
            val key = clean.lowercase(Locale.ROOT)
            val prev = counts[key]
            counts[key] = (prev?.first ?: clean) to ((prev?.second ?: 0) + 1)
        }
        return counts.values
            .sortedWith(compareByDescending<Pair<String, Int>> { it.second }.thenBy { it.first })
            .take(limit)
            .map { (label, cnt) -> if (cnt > 1) "$label ($cnt)" else label }
    }
}
