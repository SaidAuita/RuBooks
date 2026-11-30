package com.rubooks.app.data.settings

import kotlinx.serialization.Serializable

/**
 * Шаги мастера первоначальной настройки.
 */
@Serializable
enum class OnboardingStep {
    WELCOME,
    FOLDERS,
    SERVER_CHOICE,
    SERVER_SETUP,
    SUMMARY,
}

@Serializable
enum class ServerConnectionType(val title: String) {
    SMB("SMB"),
}

@Serializable
enum class ServerConnectionStatus {
    UNKNOWN,
    CONNECTED,
    ERROR,
}

/**
 * Профиль удалённого торрент-сервера / NAS с раздельными путями
 * для входящих раздач (.torrent/.magnet) и готовых аудиокниг.
 */
@Serializable
data class ServerProfile(
    val id: String,
    val name: String,
    val type: ServerConnectionType = ServerConnectionType.SMB,
    val host: String = "",
    val share: String = "",
    val inboxSubPath: String = "",
    val username: String = "",
    val domain: String = "",
    val anonymous: Boolean = false,
    val completedPath: String = "",
    val autoCheckCompleted: Boolean = true,
    val exportFormat: WatchExportFormat = WatchExportFormat.MAGNET,
    val lastStatus: ServerConnectionStatus = ServerConnectionStatus.UNKNOWN,
    val lastStatusMessage: String = "",
    val lastCheckedAtMs: Long = 0L,
) {
    val isValid: Boolean
        get() = name.trim().isNotEmpty() && host.trim().isNotEmpty() && share.trim().isNotEmpty()

    fun toInboxSmbConfig(password: String): SmbWatchConfig = SmbWatchConfig(
        host = host.trim(),
        share = share.trim().trim('\\', '/'),
        subPath = inboxSubPath.trim().trim('\\', '/'),
        username = username.trim(),
        password = password,
        domain = domain.trim(),
        anonymous = anonymous,
    )

    fun toCompletedSmbConfig(password: String): SmbWatchConfig? =
        SmbWatchConfig.resolveCompletedTarget(toInboxSmbConfig(password), completedPath)

    fun displayInboxUnc(): String = toInboxSmbConfig("").formattedUncPath()

    fun displayCompletedUnc(): String =
        toCompletedSmbConfig("")?.formattedUncPath() ?: completedPath.trim()

    fun inboxRelativeDisplay(): String {
        val sub = inboxSubPath.trim().trim('\\', '/').replace('/', '\\')
        return if (sub.isEmpty()) "\\${share.trim()}" else "\\$sub"
    }

    fun completedRelativeDisplay(): String =
        completedPath.trim().ifBlank { "Не задана" }
}

/**
 * Мутабельный черновик для формы добавления/редактирования сервера (в Настройках и в Мастере).
 */
data class ServerDraft(
    val id: String? = null,
    val name: String = "Дом",
    val type: ServerConnectionType = ServerConnectionType.SMB,
    val host: String = "",
    val share: String = "",
    val inboxSubPath: String = "",
    val inboxPath: String = "",
    val username: String = "",
    val password: String = "",
    val domain: String = "",
    val anonymous: Boolean = false,
    val completedPath: String = "",
    val autoCheckCompleted: Boolean = true,
    val exportFormat: WatchExportFormat = WatchExportFormat.MAGNET,
    val setAsActive: Boolean = true,
) {
    fun parsedInbox(): Triple<String, String, String>? {
        val raw = inboxPath.trim()
        if (raw.isNotEmpty()) {
            return SmbWatchConfig.parsePath(raw)
        }
        val h = host.trim()
        val s = share.trim().trim('\\', '/')
        if (h.isNotEmpty() && s.isNotEmpty()) {
            return Triple(h, s, inboxSubPath.trim().trim('\\', '/'))
        }
        return null
    }

    val isValid: Boolean
        get() = name.trim().isNotEmpty() && parsedInbox() != null

    val isInboxSyntaxValid: Boolean
        get() = inboxPath.isBlank() || SmbWatchConfig.parsePath(inboxPath) != null

    val isCompletedSyntaxValid: Boolean
        get() = completedPath.isBlank() || toCompletedSmbConfig() != null

    fun toSmbConfig(): SmbWatchConfig {
        val parsed = parsedInbox()
        return SmbWatchConfig(
            host = parsed?.first ?: host.trim(),
            share = parsed?.second ?: share.trim().trim('\\', '/'),
            subPath = parsed?.third ?: inboxSubPath.trim().trim('\\', '/'),
            username = username.trim(),
            password = password,
            domain = domain.trim(),
            anonymous = anonymous,
        )
    }

    fun toCompletedSmbConfig(): SmbWatchConfig? =
        SmbWatchConfig.resolveCompletedTarget(toSmbConfig(), completedPath)

    fun toProfile(
        resolvedId: String,
        lastStatus: ServerConnectionStatus = ServerConnectionStatus.UNKNOWN,
        lastStatusMessage: String = "",
        lastCheckedAtMs: Long = 0L,
    ): ServerProfile {
        val parsed = parsedInbox()
        val finalHost = parsed?.first ?: host.trim()
        val finalShare = parsed?.second ?: share.trim().trim('\\', '/')
        val finalSub = parsed?.third ?: inboxSubPath.trim().trim('\\', '/')
        val normalizedCompleted = completedPath.trim().let { raw ->
            if (raw.isEmpty()) "" else toCompletedSmbConfig()?.formattedUncPath() ?: raw
        }
        return ServerProfile(
            id = resolvedId,
            name = name.trim().ifBlank { finalHost.ifBlank { "Сервер" } },
            type = type,
            host = finalHost,
            share = finalShare,
            inboxSubPath = finalSub,
            username = username.trim(),
            domain = domain.trim(),
            anonymous = anonymous,
            completedPath = normalizedCompleted,
            autoCheckCompleted = autoCheckCompleted,
            exportFormat = exportFormat,
            lastStatus = lastStatus,
            lastStatusMessage = lastStatusMessage,
            lastCheckedAtMs = lastCheckedAtMs,
        )
    }

    companion object {
        fun fromProfile(profile: ServerProfile, password: String, isActive: Boolean): ServerDraft =
            ServerDraft(
                id = profile.id,
                name = profile.name,
                type = profile.type,
                host = profile.host,
                share = profile.share,
                inboxSubPath = profile.inboxSubPath,
                inboxPath = profile.displayInboxUnc(),
                username = profile.username,
                password = password,
                domain = profile.domain,
                anonymous = profile.anonymous,
                completedPath = profile.displayCompletedUnc(),
                autoCheckCompleted = profile.autoCheckCompleted,
                exportFormat = profile.exportFormat,
                setAsActive = isActive,
            )
    }
}

/**
 * Результат проверки подключения к серверу и обеих папок (входящих раздач и готовых книг).
 */
data class ServerVerificationState(
    val isTestingInbox: Boolean = false,
    val isTestingCompleted: Boolean = false,
    val inboxOk: Boolean? = null,
    val inboxMessage: String? = null,
    val completedOk: Boolean? = null,
    val completedMessage: String? = null,
    val hasCompletedTarget: Boolean = false,
) {
    val isTesting: Boolean
        get() = isTestingInbox || isTestingCompleted

    val isOverallSuccess: Boolean?
        get() = when {
            isTesting -> null
            inboxOk == false || completedOk == false -> false
            inboxOk == true && (!hasCompletedTarget || completedOk == true) -> true
            else -> null
        }

    fun summaryMessage(): String = buildString {
        if (!inboxMessage.isNullOrBlank()) {
            append("Входящие: ").append(inboxMessage)
        }
        if (!completedMessage.isNullOrBlank()) {
            if (isNotEmpty()) append('\n')
            append("Готовые: ").append(completedMessage)
        }
    }
}

/**
 * Профиль сетевой библиотеки аудиокниг («Полка», только чтение/воспроизведение/копирование на телефон).
 */
@Serializable
data class RemoteLibraryProfile(
    val id: String,
    val name: String = "Полка",
    val uncPath: String = "",
    val username: String = "",
    val domain: String = "",
    val anonymous: Boolean = false,
    val enabled: Boolean = true,
    val lastStatus: ServerConnectionStatus = ServerConnectionStatus.UNKNOWN,
    val lastStatusMessage: String = "",
    val lastCheckedAtMs: Long = 0L,
) {
    val isValid: Boolean
        get() = name.trim().isNotEmpty() && SmbWatchConfig.parsePath(uncPath) != null

    fun toSmbConfig(password: String): SmbWatchConfig? {
        val parsed = SmbWatchConfig.parsePath(uncPath) ?: return null
        return SmbWatchConfig(
            host = parsed.first,
            share = parsed.second,
            subPath = parsed.third,
            username = username.trim(),
            password = password,
            domain = domain.trim(),
            anonymous = anonymous,
        )
    }

    fun formattedUnc(): String = toSmbConfig("")?.formattedUncPath() ?: uncPath.trim()

    fun displayHost(): String = SmbWatchConfig.parsePath(uncPath)?.first ?: uncPath.trim()
}

data class RemoteLibraryDraft(
    val id: String? = null,
    val name: String = "Полка",
    val uncPath: String = "",
    val username: String = "",
    val password: String = "",
    val domain: String = "",
    val anonymous: Boolean = false,
    val enabled: Boolean = true,
) {
    val isValid: Boolean
        get() = name.trim().isNotEmpty() && SmbWatchConfig.parsePath(uncPath) != null

    val isUncSyntaxValid: Boolean
        get() = uncPath.isBlank() || SmbWatchConfig.parsePath(uncPath) != null

    fun toSmbConfig(): SmbWatchConfig? {
        val parsed = SmbWatchConfig.parsePath(uncPath) ?: return null
        return SmbWatchConfig(
            host = parsed.first,
            share = parsed.second,
            subPath = parsed.third,
            username = username.trim(),
            password = password,
            domain = domain.trim(),
            anonymous = anonymous,
        )
    }

    fun toProfile(
        resolvedId: String,
        lastStatus: ServerConnectionStatus = ServerConnectionStatus.UNKNOWN,
        lastStatusMessage: String = "",
        lastCheckedAtMs: Long = 0L,
    ): RemoteLibraryProfile {
        val formatted = toSmbConfig()?.formattedUncPath() ?: uncPath.trim()
        return RemoteLibraryProfile(
            id = resolvedId,
            name = name.trim().ifBlank { "Полка" },
            uncPath = formatted,
            username = username.trim(),
            domain = domain.trim(),
            anonymous = anonymous,
            enabled = enabled,
            lastStatus = lastStatus,
            lastStatusMessage = lastStatusMessage,
            lastCheckedAtMs = lastCheckedAtMs,
        )
    }

    companion object {
        fun fromProfile(profile: RemoteLibraryProfile, password: String): RemoteLibraryDraft =
            RemoteLibraryDraft(
                id = profile.id,
                name = profile.name,
                uncPath = profile.formattedUnc(),
                username = profile.username,
                password = password,
                domain = profile.domain,
                anonymous = profile.anonymous,
                enabled = profile.enabled,
            )
    }
}

data class RemoteLibraryVerificationState(
    val isTesting: Boolean = false,
    val isOk: Boolean? = null,
    val message: String? = null,
)
