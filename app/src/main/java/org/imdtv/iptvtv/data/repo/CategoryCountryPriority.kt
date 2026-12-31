package org.imdtv.iptvtv.data.repo

import org.imdtv.iptvtv.data.catalogue.detectCountry
import org.imdtv.iptvtv.data.db.CategoryEntity
import java.util.Locale

private val countryCode = Regex("[A-Z]{2}")

fun parseCategoryCountryPriority(raw: String): List<String> = raw.split(',')
    .map { it.trim().uppercase(Locale.ROOT) }
    .filter { countryCode.matches(it) }.distinct().take(3)

private fun categoryPriorityRank(category: CategoryEntity, priority: List<String>): Int {
    val known = category.country?.uppercase(Locale.ROOT)?.takeIf { countryCode.matches(it) }
        ?: detectCountry(category.name)?.takeIf { countryCode.matches(it) }
    if (known != null) return priority.indexOf(known).takeIf { it >= 0 } ?: priority.size

    // Some IPTV playlists use bare country names, flags or codes rather than the standard DK| prefix.
    val name = category.name.trimStart { it.isWhitespace() || it in "[|(-" }.uppercase(Locale.ROOT)
    for ((rank, code) in priority.withIndex()) {
        val flag = code.map { String(Character.toChars(0x1F1E6 + (it - 'A'))) }.joinToString("")
        val labels = listOf(code, java.util.Locale("", code).getDisplayCountry(Locale.ENGLISH),
            java.util.Locale("", code).getDisplayCountry(Locale.forLanguageTag("da"))) +
            when (code) {
                "DK" -> listOf("DNK", "DANMARK", "DENMARK", "DANISH", "DANSK", "DANSKE")
                "GB" -> listOf("UK", "BRITAIN", "ENGLAND")
                else -> emptyList()
            }
        if (name.startsWith(flag) || labels.any { label ->
                val token = label.uppercase(Locale.ROOT)
                token.isNotBlank() && name.startsWith(token) &&
                    (name.getOrNull(token.length)?.isLetterOrDigit() != true)
            }) return rank
    }
    return priority.size
}

/** Stable ordering: chosen countries first, in their priority order; others stay in their saved order or A-Z. */
fun <T> sortLiveCategories(items: List<T>, rawPriority: String, az: Boolean, category: (T) -> CategoryEntity): List<T> {
    val priority = parseCategoryCountryPriority(rawPriority)
    if (priority.isEmpty() && !az) return items
    val ranked = items.map { it to categoryPriorityRank(category(it), priority) }
    val byCountry = compareBy<Pair<T, Int>> { it.second }
    val comparator = if (az) byCountry.thenBy(String.CASE_INSENSITIVE_ORDER) { category(it.first).name } else byCountry
    return ranked.sortedWith(comparator).map { it.first }
}

/** Preserve every special rail slot (favourites, recent, custom, catch-up); sort the provider entries only. */
fun providerCategoriesOrdered(items: List<RailItem>, rawPriority: String, az: Boolean): List<RailItem> {
    if (rawPriority.isBlank() && !az) return items
    val ordered = sortLiveCategories(items.filter { it.entry is RailEntry.Provider }, rawPriority, az) {
        (it.entry as RailEntry.Provider).category
    }.iterator()
    return items.map { if (it.entry is RailEntry.Provider) ordered.next() else it }
}
