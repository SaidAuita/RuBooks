package com.rubooks.app.data.torrents

import com.rubooks.app.data.catalog.CatalogRawFields
import com.rubooks.app.data.catalog.RichDescriptionParser
import com.rubooks.app.data.model.CatalogBook
import com.rubooks.app.data.model.CatalogCategoryHelper

/**
 * Извлекает строго разделённые метаданные книги из каталога RuBooks.
 * Не смешивает год написания произведения, год издания/выпуска и год раздачи на трекере.
 */
object MetadataResolver {
    private val FIELD_BOUNDARY_LOOKAHEAD =
        "(?=\\s+(?:Год|Автор|Фамилия|Имя|Исполнитель|Чтец|Жанр|Цикл|Серия|Номер|Издательство|ISBN|Категория|Язык|Перевод|Режисс[её]р|В\\s+ролях|Аудиокодек|Битрейт|Вид|Частота|Количество|Время|Описание)(?:\\s*[:\\-])|$)"

    private val YEAR_WRITTEN_REGEX = Regex(
        "(?:Год\\s+написания|Написан[ао]?)\\s*[:\\-]?\\s*((?:1[0-9]|20)\\d{2})\\b",
        RegexOption.IGNORE_CASE,
    )
    private val YEAR_RELEASE_REGEX = Regex(
        "Год(?:\\s+выпуска|\\s+издания)?\\s*[:\\-]\\s*((?:19|20)\\d{2})\\b",
        RegexOption.IGNORE_CASE,
    )
    private val YEAR_RELEASE_2DIGIT_REGEX = Regex(
        "Год(?:\\s+выпуска|\\s+издания)?\\s*[:\\-]\\s*'?(\\d{2})\\b",
        RegexOption.IGNORE_CASE,
    )
    private val YEAR_TORRENT_REG_REGEX = Regex("\\d{1,2}-[А-Яа-яA-Za-z]+-(\\d{2,4})")
    private val YEAR_TORRENT_AGE_REGEX = Regex("(\\d{1,2})\\s+(?:год|года|лет)")
    private val SEQUENCE_DESC_REGEX = Regex(
        "Номер\\s+книги(?:\\s+в\\s+серии)?\\s*[:\\-]\\s*([0-9]+(?:\\.[0-9]+)?)",
        RegexOption.IGNORE_CASE,
    )
    private val PUBLISHER_REGEX = Regex(
        "(?:\\*\\*)?Издательство(?:\\*\\*)?\\s*[:\\-]\\s*(.+?)$FIELD_BOUNDARY_LOOKAHEAD",
        RegexOption.IGNORE_CASE,
    )
    private val LANGUAGE_REGEX = Regex(
        "(?:\\*\\*)?Язык(?:\\*\\*)?\\s*[:\\-]\\s*(.+?)$FIELD_BOUNDARY_LOOKAHEAD",
        RegexOption.IGNORE_CASE,
    )
    private val TRAILING_TECH_BRACKETS_REGEX = Regex("\\s*\\[[^\\]]*]\\s*$")
    private val AUTHOR_DASH_SPLIT_REGEX = Regex("^(.{2,90}?)\\s+[-–—]\\s+(.+)$")
    private val IDENTITY_TOKEN_REGEX = Regex("[a-zа-яё]{2,}", RegexOption.IGNORE_CASE)
    private val BRACKETS_CAPTURE_REGEX = Regex("\\[(.*?)\\]")
    private val FOUR_DIGIT_YEAR_REGEX = Regex("\\b((?:19|20)\\d{2})\\b")
    private val FORMAT_TOKEN_REGEX = Regex(
        "\\b(MP3|M4B|M4A|FLAC|OGG|OPUS|AAC|EPUB|FB2|MOBI|PDF|DJVU)\\b",
        RegexOption.IGNORE_CASE,
    )
    private val EBOOK_EXTENSIONS = setOf("fb2", "epub", "mobi", "azw3", "pdf", "djvu", "txt", "rtf")

    fun resolve(
        book: CatalogBook,
        rawFields: CatalogRawFields? = null,
        stripAuthorPrefixFromTitle: Boolean = true,
        currentYear: Int = java.util.Calendar.getInstance().get(java.util.Calendar.YEAR),
    ): BookPathMetadata {
        val rawTitle = rawFields?.rawTitle?.ifBlank { null } ?: book.title
        val rawDesc = RichDescriptionParser.normalizeForDisplay(
            rawFields?.rawDescription?.ifBlank { null } ?: book.description,
        )
        val registered = rawFields?.registered?.ifBlank { null } ?: book.registered
        val performer = (rawFields?.performer?.ifBlank { null } ?: book.performer).trim()
        val series = (rawFields?.series?.ifBlank { null } ?: book.series).trim()
        val genresRaw = (rawFields?.genres?.ifBlank { null } ?: book.genres).trim()
        val codecRaw = (rawFields?.audioCodec?.ifBlank { null } ?: book.audioCodec).trim()

        val cleanAuthor = book.author.trim()
        val baseTitle = stripTrailingTechBrackets(book.title.trim().ifBlank { rawTitle.trim() })
        val resolvedTitle = if (stripAuthorPrefixFromTitle) {
            stripLeadingAuthorPrefix(baseTitle, cleanAuthor)
        } else {
            baseTitle
        }

        val primaryGenre = pickPrimaryGenre(genresRaw, book.category)
        val yearWritten = extractYearWritten(rawDesc)
        val yearRelease = extractYearRelease(rawTitle, rawDesc)
        val yearTorrent = extractYearTorrent(registered, currentYear)
        val sequence = extractSequence(rawDesc, resolvedTitle, series)
        val publisher = extractPublisher(rawDesc)
        val language = extractLanguage(rawDesc)
        val format = resolveFormat(codecRaw, rawTitle)
        val mediaType = detectMediaType(book.category, format)

        return BookPathMetadata(
            topicId = book.topicId,
            author = cleanAuthor,
            title = resolvedTitle.ifBlank { baseTitle },
            rawTitle = rawTitle,
            genre = primaryGenre,
            yearWritten = yearWritten,
            yearRelease = yearRelease,
            yearTorrent = yearTorrent,
            reader = performer,
            series = series,
            sequence = sequence,
            bookType = mediaType,
            language = language,
            publisher = publisher,
            format = format,
        )
    }

    internal fun stripTrailingTechBrackets(title: String): String {
        return title.replace(TRAILING_TECH_BRACKETS_REGEX, "").trim()
    }

    /**
     * Удаляет префикс "Автор - " в начале названия книги, только если он действительно совпадает с автором,
     * чтобы не повредить названия книг с дефисом (например «Москва - Петушки»).
     */
    internal fun stripLeadingAuthorPrefix(title: String, author: String): String {
        if (title.isBlank() || author.isBlank()) return title
        val dashSep = AUTHOR_DASH_SPLIT_REGEX.find(title) ?: return title
        val prefix = dashSep.groupValues[1].trim()
        val rest = dashSep.groupValues[2].trim()
        if (rest.length < 2) return title

        val authorTokens = tokenizeIdentity(author)
        val prefixTokens = tokenizeIdentity(prefix)
        if (authorTokens.isEmpty() || prefixTokens.isEmpty()) return title

        val overlap = prefixTokens.count { it in authorTokens }
        val minNeeded = if (prefixTokens.size == 1) 1 else (prefixTokens.size * 2 + 2) / 3
        val looksLikeAuthorPrefix = overlap >= minNeeded ||
            prefixTokens.all { pt -> authorTokens.any { at -> at.startsWith(pt) || pt.startsWith(at) } }
        return if (looksLikeAuthorPrefix) rest else title
    }

    internal fun tokenizeIdentity(raw: String): Set<String> =
        IDENTITY_TOKEN_REGEX
            .findAll(raw.lowercase().replace('ё', 'е'))
            .map { it.value }
            .toSet()

    internal fun pickPrimaryGenre(genresRaw: String, category: String): String {
        val cleanGenre = genresRaw
            .split(',', ';', '/')
            .map { it.trim() }
            .firstOrNull { it.isNotEmpty() }
        if (!cleanGenre.isNullOrEmpty()) return cleanGenre
        return CatalogCategoryHelper.formatDisplayName(category)
    }

    internal fun extractYearWritten(rawDesc: String): String {
        val match = YEAR_WRITTEN_REGEX.find(rawDesc) ?: return ""
        return match.groupValues[1]
    }

    internal fun extractYearRelease(rawTitle: String, rawDesc: String): String {
        // Explicit "Год выпуска / Год издания" must not match "Год написания".
        for (m in YEAR_RELEASE_REGEX.findAll(rawDesc)) {
            val full = m.value.lowercase()
            if (!full.contains("написания")) {
                return m.groupValues[1]
            }
        }
        val m2 = YEAR_RELEASE_2DIGIT_REGEX.find(rawDesc)
        if (m2 != null && !m2.value.lowercase().contains("написания")) {
            m2.groupValues[1].toIntOrNull()?.let { return expandTwoDigitYear(it) }
        }
        val brackets = BRACKETS_CAPTURE_REGEX.find(rawTitle)?.groupValues?.get(1).orEmpty()
        val bracketYear = FOUR_DIGIT_YEAR_REGEX.find(brackets)
        return bracketYear?.groupValues?.get(1).orEmpty()
    }

    internal fun extractYearTorrent(registered: String, currentYear: Int): String {
        val reg = registered.trim()
        if (reg.isEmpty()) return ""
        val regMatch = YEAR_TORRENT_REG_REGEX.find(reg)
        if (regMatch != null) {
            val y = regMatch.groupValues[1]
            if (y.length == 4) return y
            y.toIntOrNull()?.let { return expandTwoDigitYear(it) }
        }
        val ageYears = YEAR_TORRENT_AGE_REGEX.find(reg)?.groupValues?.get(1)?.toIntOrNull()
        if (ageYears != null) {
            val approx = currentYear - ageYears
            if (approx in 1995..2035) return approx.toString()
        }
        return ""
    }

    internal fun extractSequence(rawDesc: String, title: String, series: String): String {
        val descMatch = SEQUENCE_DESC_REGEX.find(rawDesc)
        if (descMatch != null) {
            return descMatch.groupValues[1].trimStart('0').ifEmpty { "0" }
        }
        if (series.isNotBlank()) {
            val escapedSeries = Regex.escape(series.trim())
            val titleMatch = Regex("$escapedSeries\\s*[-#,№\\s]*(\\d{1,3})\\b", RegexOption.IGNORE_CASE).find(title)
            if (titleMatch != null) {
                return titleMatch.groupValues[1].trimStart('0').ifEmpty { "0" }
            }
        }
        return ""
    }

    private fun extractLabeledField(regex: Regex, rawDesc: String): String {
        val m = regex.find(rawDesc) ?: return ""
        return m.groupValues[1]
            .lineSequence()
            .firstOrNull()
            ?.trim()
            ?.trimEnd(',', ';', '.')
            .orEmpty()
    }

    internal fun extractPublisher(rawDesc: String): String =
        extractLabeledField(PUBLISHER_REGEX, rawDesc)

    internal fun extractLanguage(rawDesc: String): String =
        extractLabeledField(LANGUAGE_REGEX, rawDesc).replaceFirstChar { it.uppercaseChar() }

    internal fun resolveFormat(audioCodec: String, rawTitle: String): String {
        val clean = audioCodec.trim()
        if (clean.isNotEmpty()) return clean.uppercase()
        val brackets = BRACKETS_CAPTURE_REGEX.find(rawTitle)?.groupValues?.get(1).orEmpty()
        val token = FORMAT_TOKEN_REGEX.find(brackets)
        return token?.groupValues?.get(1)?.uppercase().orEmpty()
    }

    internal fun detectMediaType(category: String, format: String): BookMediaType {
        val lowCat = category.lowercase()
        val lowFmt = format.lowercase()
        if (lowFmt in EBOOK_EXTENSIONS ||
            lowCat.contains("электрон") ||
            lowCat.contains("ebook") ||
            lowCat.contains("книги]")
        ) {
            return BookMediaType.EBOOK
        }
        return BookMediaType.AUDIOBOOK
    }

    private fun expandTwoDigitYear(twoDigits: Int): String {
        val full = if (twoDigits <= 35) 2000 + twoDigits else 1900 + twoDigits
        return full.toString()
    }
}

/**
 * Resolves destination folder segments inside the phone's download root
 * according to the configured [PathTemplate] without adding a numeric topicId prefix.
 */
object PhoneBookPathHelper {
    private val TRAILING_PARENS_REGEX = Regex("\\s*\\(([^)]{2,80})\\)\\s*$")
    private val TRAILING_BRACKETS_REGEX = Regex("\\s*\\[([^\\]]{2,80})]\\s*$")
    private val TECH_HINT_REGEX = Regex("\\b(?:mp3|m4b|m4a|flac|ogg|opus|aac|kbps|кбит|vbr|cbr|20\\d{2}|19\\d{2})\\b", RegexOption.IGNORE_CASE)
    private val TOPIC_ID_PREFIX_REGEX = Regex("^\\d{5,9}_")
    private val DASH_SPLIT_REGEX = Regex("^(.{2,90}?)\\s+[-–—]\\s+(.+)$")

    fun resolveDirectory(
        rootDir: java.io.File,
        phoneTemplateId: String,
        customTemplates: List<PathTemplate>,
        missingPolicy: MissingValuePolicyConfig,
        catalogBook: CatalogBook? = null,
        rawFields: CatalogRawFields? = null,
        fallbackTopicId: String? = null,
        fallbackTitle: String = "",
        fallbackAuthor: String? = null,
        fallbackPerformer: String? = null,
    ): java.io.File {
        val segments = resolveSegments(
            phoneTemplateId = phoneTemplateId,
            customTemplates = customTemplates,
            missingPolicy = missingPolicy,
            catalogBook = catalogBook,
            rawFields = rawFields,
            fallbackTopicId = fallbackTopicId,
            fallbackTitle = fallbackTitle,
            fallbackAuthor = fallbackAuthor,
            fallbackPerformer = fallbackPerformer,
        )
        return segments.fold(rootDir) { acc, seg -> java.io.File(acc, seg) }
    }

    fun resolveSegments(
        phoneTemplateId: String,
        customTemplates: List<PathTemplate>,
        missingPolicy: MissingValuePolicyConfig,
        catalogBook: CatalogBook? = null,
        rawFields: CatalogRawFields? = null,
        fallbackTopicId: String? = null,
        fallbackTitle: String = "",
        fallbackAuthor: String? = null,
        fallbackPerformer: String? = null,
    ): List<String> {
        val template = PathTemplateEngine.findPhoneTemplate(phoneTemplateId, customTemplates)
        var meta = if (catalogBook != null) {
            MetadataResolver.resolve(
                book = catalogBook,
                rawFields = rawFields,
                stripAuthorPrefixFromTitle = missingPolicy.stripAuthorPrefixFromTitle,
            )
        } else {
            buildFallbackMetadata(
                topicId = fallbackTopicId.orEmpty(),
                rawTitle = fallbackTitle,
                explicitAuthor = fallbackAuthor,
                explicitPerformer = fallbackPerformer,
                stripAuthorPrefix = missingPolicy.stripAuthorPrefixFromTitle,
            )
        }
        if (meta.reader.isNotBlank() && template.pattern.contains("{reader}", ignoreCase = true)) {
            val trimmedTitle = stripDuplicateReaderSuffix(meta.title, meta.reader)
            if (trimmedTitle != meta.title && trimmedTitle.isNotBlank()) {
                meta = meta.copy(title = trimmedTitle)
            }
        }
        val rendered = PathTemplateEngine.render(
            pattern = template.pattern,
            metadata = meta,
            missingPolicy = missingPolicy,
        )
        if (rendered.isValid && rendered.segments.isNotEmpty()) {
            return rendered.segments
        }
        val safeTitle = PathSanitizer.sanitizeSegment(meta.title.ifBlank { fallbackTitle })
            .ifEmpty { "book" }
        return listOf(safeTitle)
    }

    private fun buildFallbackMetadata(
        topicId: String,
        rawTitle: String,
        explicitAuthor: String?,
        explicitPerformer: String?,
        stripAuthorPrefix: Boolean,
    ): BookPathMetadata {
        var workingTitle = rawTitle.trim().replace(TOPIC_ID_PREFIX_REGEX, "").trim()
        var reader = explicitPerformer?.trim().orEmpty()

        // Peel trailing [brackets] or (parens) as reader hint when performer is not known yet.
        while (true) {
            val bracketMatch = TRAILING_BRACKETS_REGEX.find(workingTitle)
            val parensMatch = if (bracketMatch == null) TRAILING_PARENS_REGEX.find(workingTitle) else null
            val match = bracketMatch ?: parensMatch ?: break
            val inner = match.groupValues[1].trim()
            if (TECH_HINT_REGEX.containsMatchIn(inner)) {
                workingTitle = workingTitle.removeRange(match.range).trim()
                continue
            }
            if (reader.isBlank()) {
                reader = inner
                workingTitle = workingTitle.removeRange(match.range).trim()
                continue
            }
            break
        }

        var author = explicitAuthor?.trim().orEmpty()
        if (author.isBlank()) {
            val dashSplit = DASH_SPLIT_REGEX.find(workingTitle)
            if (dashSplit != null) {
                author = dashSplit.groupValues[1].trim()
                if (stripAuthorPrefix) {
                    workingTitle = dashSplit.groupValues[2].trim()
                }
            }
        } else if (stripAuthorPrefix) {
            workingTitle = MetadataResolver.stripLeadingAuthorPrefix(workingTitle, author)
        }

        return BookPathMetadata(
            topicId = topicId,
            author = author,
            title = workingTitle.ifBlank { rawTitle.trim() },
            rawTitle = rawTitle.trim(),
            genre = "",
            yearWritten = "",
            yearRelease = "",
            yearTorrent = "",
            reader = reader,
            series = "",
            sequence = "",
            bookType = BookMediaType.AUDIOBOOK,
            language = "",
            publisher = "",
            format = "",
        )
    }

    internal fun stripDuplicateReaderSuffix(title: String, reader: String): String {
        val readerTokens = MetadataResolver.tokenizeIdentity(reader)
        if (readerTokens.isEmpty()) return title
        val match = TRAILING_PARENS_REGEX.find(title) ?: return title
        val innerTokens = MetadataResolver.tokenizeIdentity(match.groupValues[1])
        if (innerTokens.isEmpty()) return title
        val overlap = innerTokens.count { it in readerTokens }
        return if (overlap >= innerTokens.size || overlap >= readerTokens.size) {
            title.removeRange(match.range).trim()
        } else {
            title
        }
    }

    /**
     * Если целевая папка [candidateDir] уже занята другой книгой/озвучкой, добавляет суффикс
     * `[Чтец]` или `[topicId]`, чтобы файлы разных раздач одной книги не смешивались.
     */
    fun disambiguateExistingDirectoryIfNeeded(
        candidateDir: java.io.File,
        topicId: String?,
        performer: String?,
        isSameBookDirectory: (java.io.File) -> Boolean,
        isOccupiedByAnotherRecord: (java.io.File) -> Boolean = { false },
    ): java.io.File {
        fun hasAnyAudio(dir: java.io.File, depth: Int = 0): Boolean {
            if (depth > 2 || !dir.exists() || !dir.isDirectory) return false
            val entries = dir.listFiles() ?: return false
            if (entries.any { it.isFile && com.rubooks.app.data.library.AudioFileFormats.isAudioFile(it.name) && it.length() > 0L }) {
                return true
            }
            if (depth == 2) return false
            return entries.any { it.isDirectory && !it.name.startsWith(".") && hasAnyAudio(it, depth + 1) }
        }

        fun isOccupied(dir: java.io.File): Boolean {
            if (isSameBookDirectory(dir)) return false
            if (isOccupiedByAnotherRecord(dir)) return true
            return hasAnyAudio(dir)
        }

        if (!isOccupied(candidateDir)) return candidateDir
        val parent = candidateDir.parentFile ?: return candidateDir
        val cleanReader = performer?.trim().orEmpty()
        if (cleanReader.isNotEmpty() && !candidateDir.name.contains(cleanReader, ignoreCase = true)) {
            val withReaderName = PathSanitizer.sanitizeSegment("${candidateDir.name} [$cleanReader]")
            if (withReaderName.isNotEmpty()) {
                val withReaderDir = java.io.File(parent, withReaderName)
                if (!isOccupied(withReaderDir)) return withReaderDir
            }
        }
        val cleanTopic = topicId?.trim().orEmpty()
        if (cleanTopic.isNotEmpty()) {
            val withTopicName = PathSanitizer.sanitizeSegment("${candidateDir.name} [$cleanTopic]")
            if (withTopicName.isNotEmpty()) {
                val withTopicDir = java.io.File(parent, withTopicName)
                if (!isOccupied(withTopicDir)) return withTopicDir
            }
        }
        for (idx in 2..99) {
            val numberedName = PathSanitizer.sanitizeSegment("${candidateDir.name} ($idx)")
            if (numberedName.isNotEmpty()) {
                val numberedDir = java.io.File(parent, numberedName)
                if (!isOccupied(numberedDir)) return numberedDir
            }
        }
        return candidateDir
    }
}
