package org.imdtv.iptvtv.data.repo

import org.imdtv.iptvtv.data.db.CategoryEntity
import org.imdtv.iptvtv.data.db.CountryCount
import org.imdtv.iptvtv.data.model.Kind
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.Locale

class CategorySetupTest {
    private fun c(id: Long, country: String?, kind: Kind = Kind.LIVE, hidden: Boolean = false) =
        CategoryEntity(id = id, providerId = 1, kind = kind, remoteId = id.toString(), name = "Category $id",
            country = country, sortOrder = id.toInt(), hidden = hidden)

    @Test fun countryChoicePreservesAnUnchangedCountrysHiddenExceptions() {
        val rows = listOf(c(1, "DK"), c(2, "DK", hidden = true), c(3, "GB", Kind.SERIES),
            c(4, "GB", Kind.MOVIE), c(5, null, Kind.MOVIE, true))
        val countries = listOf(CountryCount("DK", 10, false), CountryCount("GB", 0, false), CountryCount(null, 0, true))
        val draft = setupCountries(rows, countries, setOf("DK", null))
        assertEquals(listOf(1L, 5L), draft.filterNot { it.hidden }.map { it.id })
        assertEquals(rows, setupCountries(rows, countries, null))
        assertEquals(listOf(1L, 2L, 5L), setupVisibility(draft, setOf(2L), true).filterNot { it.hidden }.map { it.id })
    }

    @Test fun moveSelectedCategoriesAsStableBlockAndOnlyWithinTheSelectedKind() {
        val rows = listOf(c(1, "GB"), c(2, "DK"), c(3, "GB"), c(4, "DK"), c(5, "DK", Kind.MOVIE))
        val moved = moveSetupCategories(rows, Kind.LIVE, setOf(2L, 4L, 5L), SetupMove.TOP)
        assertEquals(listOf(2L, 4L, 1L, 3L), moved.filter { it.kind == Kind.LIVE }.map { it.id })
        assertEquals(listOf(0, 1, 2, 3), moved.filter { it.kind == Kind.LIVE }.map { it.sortOrder })
        assertEquals(rows.last(), moved.single { it.kind == Kind.MOVIE })
        val down = moveSetupCategories(moved, Kind.LIVE, setOf(2L, 4L), SetupMove.DOWN)
        assertEquals(listOf(1L, 2L, 4L, 3L), down.filter { it.kind == Kind.LIVE }.map { it.id })
        val up = moveSetupCategories(down, Kind.LIVE, setOf(2L, 4L), SetupMove.UP)
        assertEquals(moved, up)
        val bottom = moveSetupCategories(up, Kind.LIVE, setOf(2L, 4L), SetupMove.BOTTOM)
        assertEquals(listOf(1L, 3L, 2L, 4L), bottom.filter { it.kind == Kind.LIVE }.map { it.id })
    }

    @Test fun alphabeticalSortOnlyChangesFilteredSlotsAndUsesDanishAlphabet() {
        val rows = listOf(c(1, "DK").copy(name = "Århus"), c(2, "GB").copy(name = "BBC"), c(3, "DK").copy(name = "Aalborg"), c(4, "DK").copy(name = "Ærø"))
        val result = alphabetiseSetupCategories(rows, Kind.LIVE, setOf(1L, 3L, 4L), Locale.forLanguageTag("da"))
        assertEquals(2L, result[1].id)
        assertTrue(result.indexOfFirst { it.id == 4L } < result.indexOfFirst { it.id == 1L })
    }
}
