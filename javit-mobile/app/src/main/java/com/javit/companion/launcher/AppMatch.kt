package com.javit.companion.launcher

/** Exact name first, otherwise every partial match (the caller asks the user when there are several). */
fun <T> matchApps(apps: List<T>, query: String, label: (T) -> String): List<T> {
    fun key(s: String) = s.lowercase().filterNot { it.isWhitespace() }
    val q = key(query)
    if (q.isEmpty()) return emptyList()
    val exact = apps.filter { key(label(it)) == q }
    return exact.ifEmpty { apps.filter { key(label(it)).contains(q) } }
}
