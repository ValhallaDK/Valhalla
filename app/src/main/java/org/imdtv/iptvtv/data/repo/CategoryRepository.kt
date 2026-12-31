package org.imdtv.iptvtv.data.repo

import androidx.room.withTransaction
import org.imdtv.iptvtv.data.catalogue.matchesLanguage
import org.imdtv.iptvtv.data.db.AppDatabase
import org.imdtv.iptvtv.data.model.Kind

class CategoryRepository(private val db: AppDatabase) {
    /** "Match TV language": shows that language's categories (and ones with none detected), hides the rest; null shows all. */
    suspend fun matchLanguage(providerId: Long, language: String?) = db.withTransaction {
        val changed = db.categoryDao().allKinds(providerId).mapNotNull { c ->
            val hide = language != null && !matchesLanguage(c.country, language)
            if (c.hidden != hide) c.copy(hidden = hide) else null
        }
        db.categoryDao().update(changed)
    }

    /** Initial playlist organisation. Apply only visibility and order to the live database rows,
     * preserving metadata, parental locks, and categories belonging to any other playlist. */
    suspend fun saveSetup(providerId: Long, draft: List<org.imdtv.iptvtv.data.db.CategoryEntity>, nextPhase: Int? = null) = db.withTransaction {
        val choices = draft.filter { it.providerId == providerId }.associateBy { it.id }
        val changed = db.categoryDao().allKinds(providerId).mapNotNull { current ->
            val choice = choices[current.id]?.takeIf { it.kind == current.kind && it.remoteId == current.remoteId } ?: return@mapNotNull null
            current.copy(hidden = choice.hidden, sortOrder = choice.sortOrder).takeIf { it != current }
        }
        if (changed.isNotEmpty()) db.categoryDao().update(changed)
        // The visibility and the setup gate change in the same durable transaction.
        if (nextPhase != null) db.providerDao().setSetupPhase(providerId, nextPhase)
    }

    /** Moves by [delta] places within the provider and kind, clamped at the ends. */
    suspend fun move(providerId: Long, kind: Kind, categoryId: Long, delta: Int) =
        reorder(providerId, kind, categoryId) { from, last -> (from.toLong() + delta).coerceIn(0L, last.toLong()).toInt() }

    /** Moves directly to [index] in one transaction (0 = top, Int.MAX_VALUE = bottom). */
    suspend fun moveTo(providerId: Long, kind: Kind, categoryId: Long, index: Int) =
        reorder(providerId, kind, categoryId) { _, last -> index.coerceIn(0, last) }

    /** Move each playlist's selected categories as one stable block; the others keep their relative order. */
    suspend fun moveSelectedToTop(kind: Kind, selectedByProvider: Map<Long, Set<Long>>): Int = db.withTransaction {
        var moved = 0
        for ((providerId, ids) in selectedByProvider) {
            if (ids.isEmpty()) continue
            val list = db.categoryDao().all(providerId, kind)
            val (selected, rest) = list.partition { it.id in ids }
            if (selected.isEmpty()) continue
            moved += selected.size
            val changed = (selected + rest).mapIndexedNotNull { i, c ->
                if (c.sortOrder != i) c.copy(sortOrder = i) else null
            }
            if (changed.isNotEmpty()) db.categoryDao().update(changed)
        }
        moved
    }

    private suspend fun reorder(providerId: Long, kind: Kind, categoryId: Long, target: (Int, Int) -> Int): Unit = db.withTransaction {
        val list = db.categoryDao().all(providerId, kind).toMutableList()
        val from = list.indexOfFirst { it.id == categoryId }
        if (from < 0) return@withTransaction
        val to = target(from, list.lastIndex)
        val cat = list.removeAt(from)
        list.add(to, cat)
        val changed = list.mapIndexedNotNull { i, c -> if (c.sortOrder != i) c.copy(sortOrder = i) else null }
        if (changed.isNotEmpty()) db.categoryDao().update(changed)
    }

    /** Renumbers the category's channels (hidden ones too) 0..n−1 in guide order, then moves one [delta] places, clamped. */
    suspend fun moveChannel(categoryId: Long, channelId: Long, delta: Int) = db.withTransaction {
        val list = db.channelDao().allByCategory(categoryId).toMutableList()
        val from = list.indexOfFirst { it.id == channelId }
        if (from < 0) return@withTransaction
        val ch = list.removeAt(from)
        list.add((from + delta).coerceIn(0, list.size), ch)
        list.forEachIndexed { i, c -> if (c.sortOrder != i) db.channelDao().setSortOrder(c.id, i) }
    }
}
