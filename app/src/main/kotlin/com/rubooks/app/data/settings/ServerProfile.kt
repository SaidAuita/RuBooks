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
    val username: String = "",
    val password: String = "",
    val domain: String = "",
    val anonymous: Boolean = false,
    val completedPath: String = "",
    val autoCheckCompleted: Boolean = true,
    val exportFormat: WatchExportFormat = WatchExportFormat.MAGNET,
    val setAsActive: Boolean = true,
) {
    val isValid: Boolean
        get() = name.trim().isNotEmpty() && host.trim().isNotEmpty() && share.trim().isNotEmpty()

    fun toSmbConfig(): SmbWatchConfig = SmbWatchConfig(
        host = host.trim(),
        share = share.trim().trim('\\', '/'),
        subPath = inboxSubPath.trim().trim('\\', '/'),
        username = username.trim(),
        password = password,
        domain = domain.trim(),
        anonymous = anonymous,
    )

    fun toCompletedSmbConfig(): SmbWatchConfig? =
        SmbWatchConfig.resolveCompletedTarget(toSmbConfig(), completedPath)

    fun toProfile(
        resolvedId: String,
        lastStatus: ServerConnectionStatus = ServerConnectionStatus.UNKNOWN,
        lastStatusMessage: String = "",
        lastCheckedAtMs: Long = 0L,
    ): ServerProfile = ServerProfile(
        id = resolvedId,
        name = name.trim().ifBlank { host.trim().ifBlank { "Сервер" } },
        type = type,
        host = host.trim(),
        share = share.trim().trim('\\', '/'),
        inboxSubPath = inboxSubPath.trim().trim('\\', '/'),
        username = username.trim(),
        domain = domain.trim(),
        anonymous = anonymous,
        completedPath = completedPath.trim(),
        autoCheckCompleted = autoCheckCompleted,
        exportFormat = exportFormat,
        lastStatus = lastStatus,
        lastStatusMessage = lastStatusMessage,
        lastCheckedAtMs = lastCheckedAtMs,
    )

    companion object {
        fun fromProfile(profile: ServerProfile, password: String, isActive: Boolean): ServerDraft =
            ServerDraft(
                id = profile.id,
                name = profile.name,
                type = profile.type,
                host = profile.host,
                share = profile.share,
                inboxSubPath = profile.inboxSubPath,
                username = profile.username,
                password = password,
                domain = profile.domain,
                anonymous = profile.anonymous,
                completedPath = profile.completedPath,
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
    val isTesting: Boolean = false,
    val inboxOk: Boolean? = null,
    val inboxMessage: String? = null,
    val completedOk: Boolean? = null,
    val completedMessage: String? = null,
) {
    val isOverallSuccess: Boolean?
        get() = when {
            isTesting -> null
            inboxOk == null -> null
            inboxOk == false -> false
            completedOk == false -> false
            else -> true
        }

    fun summaryMessage(): String = buildString {
        if (!inboxMessage.isNullOrBlank()) {
            append(inboxMessage)
        }
        if (!completedMessage.isNullOrBlank()) {
            if (isNotEmpty()) append('\n')
            append("Готовые книги: ").append(completedMessage)
        }
    }
}
