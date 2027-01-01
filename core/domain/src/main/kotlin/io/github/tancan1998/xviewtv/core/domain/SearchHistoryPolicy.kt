package io.github.tancan1998.xviewtv.core.domain

/** Pure, bounded local search history: newest first, case-insensitive duplicates collapse. */
object SearchHistoryPolicy {
    const val LIMIT = 10
    const val MAX_QUERY_LENGTH = 500

    fun sanitize(query: String): String =
        query.filterNot { it.isISOControl() }.trim().take(MAX_QUERY_LENGTH)

    fun record(history: List<String>, query: String): List<String> {
        val clean = sanitize(query)
        if (clean.isEmpty()) return history.take(LIMIT)
        return (listOf(clean) + history.filterNot { it.equals(clean, ignoreCase = true) }).take(LIMIT)
    }

    fun decode(serialized: String?): List<String> =
        serialized.orEmpty().split('\n').map(::sanitize).filter { it.isNotEmpty() }.take(LIMIT)

    fun encode(history: List<String>): String = history.take(LIMIT).joinToString("\n")
}
