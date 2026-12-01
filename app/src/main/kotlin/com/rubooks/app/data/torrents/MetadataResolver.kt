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
        return title.replace(Regex("\\s*\\[[^\\]]*]\\s*$"), "").trim()
    }

    /**
     * Удаляет префикс "Автор - " в начале названия книги, только если он действительно совпадает с автором,
     * чтобы не повредить названия книг с дефисом (например «Москва - Петушки»).
     */
    internal fun stripLeadingAuthorPrefix(title: String, author: String): String {
        if (title.isBlank() || author.isBlank()) return title
        val dashSep = Regex("^(.{2,90}?)\\s+[-–—]\\s+(.+)$").find(title) ?: return title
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

    private fun tokenizeIdentity(raw: String): Set<String> =
        Regex("[a-zа-яё]{2,}", RegexOption.IGNORE_CASE)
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
        val brackets = Regex("\\[(.*?)\\]").find(rawTitle)?.groupValues?.get(1).orEmpty()
        val bracketYear = Regex("\\b((?:19|20)\\d{2})\\b").find(brackets)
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
        val brackets = Regex("\\[(.*?)\\]").find(rawTitle)?.groupValues?.get(1).orEmpty()
        val token = Regex("\\b(MP3|M4B|M4A|FLAC|OGG|OPUS|AAC|EPUB|FB2|MOBI|PDF|DJVU)\\b", RegexOption.IGNORE_CASE)
            .find(brackets)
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
