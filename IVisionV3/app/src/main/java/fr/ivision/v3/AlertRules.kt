package fr.ivision.v3

internal object AlertRules {
    fun decision(words: String): Boolean? = when (words.trim().lowercase().trimEnd('.', '!').trimEnd()) {
        "oui", "oui décroche", "décroche", "oui réponds" -> true
        "non", "refuse", "rejette" -> false
        else -> null
    }
    fun important(category: String?, importance: Int, starred: Boolean): Boolean =
        category in setOf("msg", "email", "event", "reminder") &&
            (importance >= 4 || (starred && importance >= 3))
}
