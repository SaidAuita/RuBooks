package com.rubooks.app.data.torrents

/**
 * Безопасная очистка и проверка путей хранения книг:
 * - поддержка кириллицы и пробелов;
 * - удаление запрещённых символов Windows/Linux/SMB;
 * - защита от traversal (`../`), абсолютных путей и дисков (`C:`);
 * - контроль длины сегментов и итогового пути;
 * - защита от зарезервированных имён Windows.
 */
object PathSanitizer {
    const val MAX_SEGMENT_LENGTH = 85
    const val WINDOWS_WARNING_PATH_LENGTH = 200
    const val WINDOWS_HARD_PATH_LIMIT = 248

    private val FORBIDDEN_CHARS_REGEX = Regex("[<>:\"/\\\\|?*\\u0000-\\u001F]")
    private val MULTI_SPACE_REGEX = Regex("\\s+")
    private val WINDOWS_RESERVED_NAMES = setOf(
        "CON", "PRN", "AUX", "NUL",
        "COM1", "COM2", "COM3", "COM4", "COM5", "COM6", "COM7", "COM8", "COM9",
        "LPT1", "LPT2", "LPT3", "LPT4", "LPT5", "LPT6", "LPT7", "LPT8", "LPT9",
    )

    fun sanitizeSegment(raw: String, maxLength: Int = MAX_SEGMENT_LENGTH): String {
        var cleaned = raw
            .replace(FORBIDDEN_CHARS_REGEX, " ")
            .replace(MULTI_SPACE_REGEX, " ")
            .trim()
            .trimEnd('.', ' ')
            .trimStart('.')
            .trim()

        if (cleaned.isEmpty() || cleaned == "." || cleaned == "..") {
            return ""
        }
        if (cleaned.length > maxLength) {
            cleaned = cleaned.substring(0, maxLength).trimEnd('.', ' ')
        }
        val baseUpper = cleaned.substringBefore('.').uppercase()
        if (baseUpper in WINDOWS_RESERVED_NAMES) {
            cleaned = "_$cleaned"
        }
        return cleaned
    }

    /**
     * Проверяет сам шаблон на попытку выхода за пределы корневой директории или абсолютные пути.
     */
    fun validatePatternSecurity(rawPattern: String): String? {
        val trimmed = rawPattern.trim()
        if (trimmed.isEmpty()) return "Шаблон пути пуст"
        if (trimmed.startsWith("/") || trimmed.startsWith("\\")) {
            return "Шаблон не должен начинаться с / или \\ (путь всегда относительный к корню библиотеки)"
        }
        if (Regex("^[A-Za-z]:").containsMatchIn(trimmed)) {
            return "Шаблон не должен содержать букву диска (например C:)"
        }
        val rawSegments = trimmed.replace('\\', '/').split('/')
        for (seg in rawSegments) {
            val s = seg.trim()
            if (s == ".." || s.contains("../") || s.contains("..\\")) {
                return "Запрещён выход на уровень выше (..)"
            }
            if (s == ".") {
                return "Сегмент '.' в шаблоне недопустим"
            }
        }
        val placeholderRegex = Regex("\\{([^}]*)\\}")
        var idx = 0
        while (idx < trimmed.length) {
            val open = trimmed.indexOf('{', idx)
            if (open < 0) break
            val close = trimmed.indexOf('}', open + 1)
            if (close < 0) {
                return "Незакрытая фигурная скобка '{' в шаблоне"
            }
            idx = close + 1
        }
        val closingBeforeOpen = Regex("^[^{]*\\}").find(trimmed)
        if (closingBeforeOpen != null) {
            return "Лишняя закрывающая скобка '}' в шаблоне"
        }
        for (m in placeholderRegex.findAll(trimmed)) {
            val full = m.value
            if (PathVariable.fromToken(full) == null) {
                return "Неизвестная переменная: $full"
            }
        }
        return null
    }

    /**
     * Строит безопасный путь внутри [rootPath] (Windows или POSIX/Synology) и гарантирует,
     * что результат строго лежит внутри корня (без `..` и без выхода за пределы корня).
     */
    fun joinWithinRoot(
        rootPath: String,
        segments: List<String>,
        windowsStyle: Boolean,
    ): Result<String> {
        val cleanRoot = rootPath.trim()
        if (cleanRoot.isEmpty()) {
            return Result.failure(IllegalArgumentException("Не задана корневая папка библиотеки"))
        }
        if (segments.isEmpty()) {
            return Result.failure(IllegalArgumentException("Относительный путь книги пуст"))
        }
        val safeSegments = segments.map { sanitizeSegment(it) }
        if (safeSegments.any { it.isEmpty() || it == "." || it == ".." || it.contains('/') || it.contains('\\') }) {
            return Result.failure(IllegalArgumentException("Обнаружен недопустимый сегмент пути"))
        }
        val sep = if (windowsStyle) "\\" else "/"
        val normalizedRoot = if (windowsStyle) {
            cleanRoot.replace('/', '\\').trimEnd('\\')
        } else {
            cleanRoot.replace('\\', '/').trimEnd('/')
        }
        val rel = safeSegments.joinToString(sep)
        val joined = if (normalizedRoot.isEmpty()) rel else "$normalizedRoot$sep$rel"
        return Result.success(joined)
    }

    /**
     * Определяет, не совпадают ли два пути и добавляет короткий суффикс `(topicId)` при конфликте имён.
     */
    fun resolveCollisionIfNeeded(
        segments: List<String>,
        existingRelativePaths: Set<String>,
        topicId: String,
    ): List<String> {
        if (segments.isEmpty()) return segments
        val candidate = segments.joinToString("/")
        if (existingRelativePaths.none { it.equals(candidate, ignoreCase = true) }) {
            return segments
        }
        val lastIdx = segments.lastIndex
        val suffixedLast = sanitizeSegment("${segments[lastIdx]} [$topicId]")
            .ifEmpty { sanitizeSegment(topicId) }
        return segments.toMutableList().apply { set(lastIdx, suffixedLast) }
    }
}
