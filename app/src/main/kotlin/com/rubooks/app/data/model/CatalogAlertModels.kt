package com.rubooks.app.data.model

import kotlinx.serialization.Serializable

@Serializable
enum class CatalogAlertRuleType(val labelRu: String) {
    AUTHOR("Автор"),
    PERFORMER("Чтец"),
    GENRE("Жанр"),
}

@Serializable
data class CatalogAlertRule(
    val id: String,
    val type: CatalogAlertRuleType,
    val value: String,
    val enabled: Boolean = true,
)

data class CatalogAlertHit(
    val topicId: String,
    val matchedRuleLabel: String,
    val updateTag: String,
    val detectedAtMs: Long,
    val isSeen: Boolean,
)

object CatalogAlertMatcher {
    fun normalize(raw: String): String =
        raw.trim()
            .lowercase()
            .replace('ё', 'е')
            .replace(Regex("\\s+"), " ")

    fun matchesRule(
        rule: CatalogAlertRule,
        author: String,
        performer: String,
        category: String,
        genres: String,
    ): Boolean {
        if (!rule.enabled) return false
        val needle = normalize(rule.value)
        if (needle.isEmpty()) return false
        return when (rule.type) {
            CatalogAlertRuleType.AUTHOR -> normalize(author).contains(needle)
            CatalogAlertRuleType.PERFORMER -> normalize(performer).contains(needle)
            CatalogAlertRuleType.GENRE -> {
                val cleanCat = normalize(CatalogCategoryHelper.formatDisplayName(category))
                cleanCat.contains(needle) || normalize(genres).contains(needle)
            }
        }
    }

    fun findMatchingRuleLabel(
        rules: List<CatalogAlertRule>,
        author: String,
        performer: String,
        category: String,
        genres: String,
    ): String? {
        val hit = rules.firstOrNull { rule ->
            matchesRule(rule, author = author, performer = performer, category = category, genres = genres)
        } ?: return null
        return "${hit.type.labelRu}: ${hit.value}"
    }

    fun ruleMatchesExactValue(rule: CatalogAlertRule, type: CatalogAlertRuleType, value: String): Boolean =
        rule.type == type && normalize(rule.value) == normalize(value)
}
