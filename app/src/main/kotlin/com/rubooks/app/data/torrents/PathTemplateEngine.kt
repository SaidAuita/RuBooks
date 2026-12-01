package com.rubooks.app.data.torrents

/**
 * Универсальный движок подстановки переменных каталога в конечный путь сохранения.
 * Независим от конкретного торрент-клиента.
 */
object PathTemplateEngine {
    const val PRESET_AUTHOR_ID = "preset_author"
    const val PRESET_GENRE_AUTHOR_ID = "preset_genre_author"
    const val PRESET_YEAR_WRITTEN_ID = "preset_year_written"
    const val PRESET_YEAR_AUTHOR_ID = "preset_year_author"
    const val PRESET_SERIES_ID = "preset_series"
    const val PRESET_TYPE_GENRE_ID = "preset_type_genre"
    const val PRESET_AUTHOR_READER_ID = "preset_author_reader"
    const val PRESET_FLAT_ID = "preset_flat"
    const val PRESET_EBOOKS_ID = "preset_ebooks"

    val BUILTIN_PRESETS: List<PathTemplate> = listOf(
        PathTemplate(
            id = PRESET_AUTHOR_ID,
            name = "1. По автору",
            pattern = "AudioBooks/{author}/{title}",
            bookType = BookMediaType.AUDIOBOOK,
            isBuiltIn = true,
        ),
        PathTemplate(
            id = PRESET_GENRE_AUTHOR_ID,
            name = "2. По жанру и автору",
            pattern = "AudioBooks/{genre}/{author}/{title}",
            bookType = BookMediaType.AUDIOBOOK,
            isBuiltIn = true,
        ),
        PathTemplate(
            id = PRESET_YEAR_WRITTEN_ID,
            name = "3. По году написания",
            pattern = "AudioBooks/{year_written}/{title}",
            bookType = BookMediaType.AUDIOBOOK,
            isBuiltIn = true,
        ),
        PathTemplate(
            id = PRESET_YEAR_AUTHOR_ID,
            name = "4. По году и автору",
            pattern = "AudioBooks/{year_written}/{author}/{title}",
            bookType = BookMediaType.AUDIOBOOK,
            isBuiltIn = true,
        ),
        PathTemplate(
            id = PRESET_SERIES_ID,
            name = "5. По серии",
            pattern = "AudioBooks/{author}/{series}/{title}",
            bookType = BookMediaType.AUDIOBOOK,
            isBuiltIn = true,
        ),
        PathTemplate(
            id = PRESET_TYPE_GENRE_ID,
            name = "6. По типу и жанру",
            pattern = "{type}/{genre}/{author}/{title}",
            bookType = null,
            isBuiltIn = true,
        ),
        PathTemplate(
            id = PRESET_AUTHOR_READER_ID,
            name = "7. По автору и чтецу",
            pattern = "AudioBooks/{author}/{reader}/{title}",
            bookType = BookMediaType.AUDIOBOOK,
            isBuiltIn = true,
        ),
        PathTemplate(
            id = PRESET_FLAT_ID,
            name = "8. Плоская структура",
            pattern = "AudioBooks/{author} - {title}",
            bookType = BookMediaType.AUDIOBOOK,
            isBuiltIn = true,
        ),
        PathTemplate(
            id = PRESET_EBOOKS_ID,
            name = "9. Электронные книги",
            pattern = "EBooks/{genre}/{author}/{title}",
            bookType = BookMediaType.EBOOK,
            isBuiltIn = true,
        ),
    )

    private val PLACEHOLDER_REGEX = Regex("\\{([a-zA-Z0-9_]+)\\}")

    fun findTemplate(
        templateId: String?,
        customTemplates: List<PathTemplate>,
        bookType: BookMediaType = BookMediaType.AUDIOBOOK,
    ): PathTemplate {
        val all = BUILTIN_PRESETS + customTemplates
        return all.firstOrNull { it.id == templateId }
            ?: if (bookType == BookMediaType.EBOOK) BUILTIN_PRESETS.last() else BUILTIN_PRESETS.first()
    }

    fun render(
        pattern: String,
        metadata: BookPathMetadata,
        missingPolicy: MissingValuePolicyConfig = MissingValuePolicyConfig(),
        windowsLibraryRoot: String = "D:\\Books",
        synologySharedFolderRoot: String = "books",
        existingRelativePaths: Set<String> = emptySet(),
    ): PathRenderResult {
        val securityErr = PathSanitizer.validatePatternSecurity(pattern)
        if (securityErr != null) {
            return PathRenderResult(
                templatePattern = pattern,
                segments = emptyList(),
                relativePath = "",
                smbRelativePath = "",
                windowsFullPath = "",
                synologyDestination = "",
                missingVariables = emptyList(),
                usedFallbackVariables = emptyList(),
                warnings = emptyList(),
                validationError = securityErr,
            )
        }

        val rawSegments = pattern.trim().replace('\\', '/').split('/').filter { it.isNotEmpty() }
        val resolvedSegments = mutableListOf<String>()
        val missingVars = linkedSetOf<PathVariable>()
        val usedFallbacks = linkedSetOf<PathVariable>()
        val warnings = mutableListOf<String>()

        for (rawSeg in rawSegments) {
            val varsInSeg = PLACEHOLDER_REGEX.findAll(rawSeg).mapNotNull { PathVariable.fromToken(it.value) }.toList()
            if (varsInSeg.isEmpty()) {
                val cleanLiteral = PathSanitizer.sanitizeSegment(rawSeg)
                if (cleanLiteral.isNotEmpty()) {
                    resolvedSegments += cleanLiteral
                }
                continue
            }

            // Is this segment just a single placeholder (like `{series}` or `{author}`)?
            val isPureSingleVar = varsInSeg.size == 1 && rawSeg.trim() == varsInSeg[0].token
            val rendered = renderSegment(
                rawSeg = rawSeg,
                isPureSingleVar = isPureSingleVar,
                metadata = metadata,
                missingPolicy = missingPolicy,
                missingVarsOut = missingVars,
                usedFallbacksOut = usedFallbacks,
            )
            if (rendered.isNotEmpty()) {
                resolvedSegments += rendered
            }
        }

        if (resolvedSegments.isEmpty()) {
            return PathRenderResult(
                templatePattern = pattern,
                segments = emptyList(),
                relativePath = "",
                smbRelativePath = "",
                windowsFullPath = "",
                synologyDestination = "",
                missingVariables = missingVars.toList(),
                usedFallbackVariables = usedFallbacks.toList(),
                warnings = warnings,
                validationError = "Итоговый путь пуст после обработки пропущенных полей",
            )
        }

        val finalSegments = if (existingRelativePaths.isNotEmpty()) {
            PathSanitizer.resolveCollisionIfNeeded(resolvedSegments, existingRelativePaths, metadata.topicId)
        } else {
            resolvedSegments
        }

        if (PathVariable.YEAR_WRITTEN in missingVars) {
            warnings += "Год написания отсутствует в карточке (редко заполняется в базе трекера)"
        }
        if (PathVariable.LANGUAGE in missingVars) {
            warnings += "Язык не указан в описании раздачи"
        }

        val relSlash = finalSegments.joinToString("/")
        val relBackslash = finalSegments.joinToString("\\")

        val winFullRes = PathSanitizer.joinWithinRoot(windowsLibraryRoot, finalSegments, windowsStyle = true)
        val synRes = PathSanitizer.joinWithinRoot(synologySharedFolderRoot, finalSegments, windowsStyle = false)

        val winPath = winFullRes.getOrElse { relBackslash }
        if (winPath.length > PathSanitizer.WINDOWS_WARNING_PATH_LENGTH) {
            warnings += "Длинный путь для Windows (${winPath.length} симв.) — учитывайте вложенную папку торрента"
        }

        return PathRenderResult(
            templatePattern = pattern,
            segments = finalSegments,
            relativePath = relSlash,
            smbRelativePath = relBackslash,
            windowsFullPath = winPath,
            synologyDestination = synRes.getOrElse { relSlash },
            missingVariables = missingVars.toList(),
            usedFallbackVariables = usedFallbacks.toList(),
            warnings = warnings.distinct(),
            validationError = null,
        )
    }

    private fun renderSegment(
        rawSeg: String,
        isPureSingleVar: Boolean,
        metadata: BookPathMetadata,
        missingPolicy: MissingValuePolicyConfig,
        missingVarsOut: MutableSet<PathVariable>,
        usedFallbacksOut: MutableSet<PathVariable>,
    ): String {
        val replaced = PLACEHOLDER_REGEX.replace(rawSeg) { match ->
            val variable = PathVariable.fromToken(match.value) ?: return@replace ""
            val rawVal = PathSanitizer.sanitizeSegment(metadata.rawValueFor(variable))
            if (rawVal.isNotEmpty()) {
                return@replace rawVal
            }
            missingVarsOut += variable
            val mustAlwaysFallback = variable == PathVariable.AUTHOR || variable == PathVariable.TITLE
            val shouldUseFallback = mustAlwaysFallback ||
                (isPureSingleVar && missingPolicy.emptyBehavior == EmptyValueBehavior.USE_FALLBACK) ||
                (!isPureSingleVar && variable == PathVariable.LANGUAGE)
            if (shouldUseFallback) {
                val fb = PathSanitizer.sanitizeSegment(missingPolicy.fallbackFor(variable))
                if (fb.isNotEmpty()) {
                    usedFallbacksOut += variable
                    return@replace fb
                }
            }
            ""
        }
        // Tidy dangling separators around skipped placeholders inside composite segments (e.g. "Author - " or "01. ")
        val tidy = replaced
            .replace(Regex("^\\s*[-–—.,•]+\\s*"), "")
            .replace(Regex("\\s*[-–—.,•]+\\s*$"), "")
            .replace(Regex("\\s{2,}"), " ")
        return PathSanitizer.sanitizeSegment(tidy)
    }
}
