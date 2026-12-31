package org.imdtv.iptvtv.data.repo

import org.imdtv.iptvtv.data.db.CategoryEntity
import org.imdtv.iptvtv.data.db.CountryCount
import org.imdtv.iptvtv.data.model.Kind

/** Draft-only operations for the setup wizard. No content is deleted and no preferences are written until Save. */
enum class SetupMove { TOP, UP, DOWN, BOTTOM }

fun setupCategoryOrder(rows: List<CategoryEntity>): List<CategoryEntity> =
    rows.sortedWith(compareBy<CategoryEntity>({ it.kind.ordinal }, { it.sortOrder }, { it.name }, { it.id }))

/** Keep per-category exceptions for countries which weren't changed by the bulk country selection. */
fun setupCountries(rows: List<CategoryEntity>, countries: List<CountryCount>, shown: Set<String?>?): List<CategoryEntity> {
    if (shown == null) return rows
    val changed = countries.filter { it.hidden == (it.country in shown) }.mapTo(HashSet()) { it.country }
    return rows.map { if (it.country in changed) it.copy(hidden = it.country !in shown) else it }
}

fun setupVisibility(rows: List<CategoryEntity>, ids: Set<Long>, shown: Boolean): List<CategoryEntity> =
    rows.map { if (it.id in ids && it.hidden == shown) it.copy(hidden = !shown) else it }

private fun withKindOrder(rows: List<CategoryEntity>, kind: Kind, order: List<CategoryEntity>): List<CategoryEntity> {
    val positions = order.mapIndexed { i, c -> c.id to i }.toMap()
    return setupCategoryOrder(rows.map { row ->
        if (row.kind != kind) row else positions[row.id]?.let { if (it == row.sortOrder) row else row.copy(sortOrder = it) } ?: row
    })
}

/** Top/bottom move one stable block; up/down move each selected run past one unselected category. */
fun moveSetupCategories(rows: List<CategoryEntity>, kind: Kind, selected: Set<Long>, move: SetupMove): List<CategoryEntity> {
    val list = setupCategoryOrder(rows).filter { it.kind == kind }
    val chosen = list.filter { it.id in selected }
    if (chosen.isEmpty()) return rows
    val rest = list.filterNot { it.id in selected }
    val ordered = when (move) {
        SetupMove.TOP -> chosen + rest
        SetupMove.BOTTOM -> rest + chosen
        SetupMove.UP -> list.toMutableList().apply {
            for (i in 1 until size) if (this[i].id in selected && this[i - 1].id !in selected) java.util.Collections.swap(this, i, i - 1)
        }
        SetupMove.DOWN -> list.toMutableList().apply {
            for (i in size - 2 downTo 0) if (this[i].id in selected && this[i + 1].id !in selected) java.util.Collections.swap(this, i, i + 1)
        }
    }
    return if (ordered == list) rows else withKindOrder(rows, kind, ordered)
}

/** A–Z within the current filter, leaving other countries in their original slots. */
fun alphabetiseSetupCategories(rows: List<CategoryEntity>, kind: Kind, scope: Set<Long>, locale: java.util.Locale): List<CategoryEntity> {
    val list = setupCategoryOrder(rows).filter { it.kind == kind }
    val comparator = java.text.Collator.getInstance(locale)
    val sorted = list.filter { it.id in scope }.sortedWith { a, b -> comparator.compare(a.customName ?: a.name, b.customName ?: b.name) }.iterator()
    val ordered = list.map { if (it.id in scope) sorted.next() else it }
    return if (ordered == list) rows else withKindOrder(rows, kind, ordered)
}
