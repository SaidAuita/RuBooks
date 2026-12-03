package com.rubooks.app.data.torrents

/**
 * Универсальный движок подстановки переменных каталога в конечный путь сохранения.
 * Независим от конкретного торрент-клиента.
 */
object PathTemplateEngine {
    const val PRESET_AUTHOR_ID = "preset_author"
    const val PRESET_PHONE_AUTHOR_TITLE_READER_ID = "preset_phone_author_reader"
    const val DEFAULT_CUSTOM_TEMPLATE_ID = "tpl_custom"

    val BUILTIN_PRESETS: List<PathTemplate> = listOf(
        PathTemplate(
            id = PRESET_AUTHOR_ID,
            name = "Оптимальная (Автор / Книга)",
            pattern = "{author}/{title}",
            bookType = BookMediaType.AUDIOBOOK,
            isBuiltIn = true,
        ),
        PathTemplate(
            id = PRESET_PHONE_AUTHOR_TITLE_READER_ID,
            name = "Для телефона (Автор / Книга [Чтец])",
            pattern = "{author}/{title} [{reader}]",
            bookType = BookMediaType.AUDIOBOOK,
            isBuiltIn = true,
        ),
    )

    private val PLACEHOLDER_REGEX = Regex("\\{([a-zA-Z0-9_]+)\\}")

    fun findTemplate(
        templateId: String?,
        customTemplates: List<PathTemplate>,
        @Suppress("UNUSED_PARAMETER") bookType: BookMediaType = BookMediaType.AUDIOBOOK,
    ): PathTemplate {
        val all = BUILTIN_PRESETS + customTemplates
        return all.firstOrNull { it.id == templateId } ?: BUILTIN_PRESETS.first()
    }

    fun findPhoneTemplate(
        templateId: String?,
        customTemplates: List<PathTemplate>,
    ): PathTemplate {
        val all = BUILTIN_PRESETS + customTemplates
        return all.firstOrNull { it.id == templateId }
            ?: BUILTIN_PRESETS.first { it.id == PRESET_PHONE_AUTHOR_TITLE_READER_ID }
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
        // Tidy empty bracket pairs and dangling separators around skipped placeholders (e.g. "Book []" or "Author - ")
        val tidy = replaced
            .replace(Regex("\\[\\s*]"), "")
            .replace(Regex("\\(\\s*\\)"), "")
            .replace(Regex("^\\s*[-–—.,•]+\\s*"), "")
            .replace(Regex("\\s*[-–—.,•]+\\s*$"), "")
            .replace(Regex("\\s{2,}"), " ")
        return PathSanitizer.sanitizeSegment(tidy)
    }

    /**
     * Адаптирует путь шаблона под структуру торрента/книги:
     * - Если [hasOwnTopFolder] == true (торрент уже содержит корневую папку книги) и последний
     *   сегмент шаблона является именем книги (`{title}`, `{raw_title}`), лишний дублирующий
     *   уровень удаляется, чтобы файлы не ложились в `Автор/Книга/Книга [Чтец]`.
     * - Если [hasOwnTopFolder] == false (файлы в корне без корневой папки), гарантирует наличие
     *   отдельной папки книги в конце пути, чтобы файлы не смешивались в общем/авторском каталоге.
     */
    fun resolveSaveTargetForContent(
        render: PathRenderResult,
        hasOwnTopFolder: Boolean,
        windowsLibraryRoot: String,
        synologySharedFolderRoot: String,
        fallbackBookFolderName: String,
        existingRelativePaths: Set<String> = emptySet(),
        topicIdForCollision: String = "",
    ): PathRenderResult {
        if (!render.isValid) return render

        val rawSegs = render.templatePattern
            .trim()
            .replace('\\', '/')
            .split('/')
            .filter { it.isNotEmpty() }
        val lastRawSeg = rawSegs.lastOrNull().orEmpty()
        val lastSegVars = PLACEHOLDER_REGEX.findAll(lastRawSeg)
            .mapNotNull { PathVariable.fromToken(it.value) }
            .toSet()
        val lastIsBookIdentitySeg = PathVariable.TITLE in lastSegVars

        val adjustedSegments = if (hasOwnTopFolder) {
            if (lastIsBookIdentitySeg && render.segments.isNotEmpty()) {
                render.segments.dropLast(1)
            } else {
                render.segments
            }
        } else {
            val baseSegs = if (!lastIsBookIdentitySeg || render.segments.isEmpty()) {
                val safeBookLeaf = PathSanitizer.sanitizeSegment(fallbackBookFolderName)
                    .ifBlank { "Audiobook" }
                render.segments + safeBookLeaf
            } else {
                render.segments
            }
            if (existingRelativePaths.isNotEmpty() && topicIdForCollision.isNotBlank()) {
                PathSanitizer.resolveCollisionIfNeeded(baseSegs, existingRelativePaths, topicIdForCollision)
            } else {
                baseSegs
            }
        }

        val relSlash = adjustedSegments.joinToString("/")
        val relBackslash = adjustedSegments.joinToString("\\")
        val winPath = if (adjustedSegments.isEmpty()) {
            windowsLibraryRoot.trim().replace('/', '\\').trimEnd('\\')
        } else {
            PathSanitizer.joinWithinRoot(windowsLibraryRoot, adjustedSegments, windowsStyle = true)
                .getOrElse { relBackslash }
        }
        val synDest = if (adjustedSegments.isEmpty()) {
            synologySharedFolderRoot.trim().replace('\\', '/').trimStart('/').trimEnd('/')
        } else {
            PathSanitizer.joinWithinRoot(synologySharedFolderRoot, adjustedSegments, windowsStyle = false)
                .getOrElse { relSlash }
        }

        return render.copy(
            segments = adjustedSegments,
            relativePath = relSlash,
            smbRelativePath = relBackslash,
            windowsFullPath = winPath,
            synologyDestination = synDest,
        )
    }
}
