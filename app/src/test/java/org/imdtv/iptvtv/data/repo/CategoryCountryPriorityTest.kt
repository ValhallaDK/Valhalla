package org.imdtv.iptvtv.data.repo

import org.imdtv.iptvtv.data.db.CategoryEntity
import org.imdtv.iptvtv.data.model.Kind
import org.junit.Assert.assertEquals
import org.junit.Test

class CategoryCountryPriorityTest {
    private fun cat(name: String, country: String? = null) =
        RailItem(RailEntry.Provider(CategoryEntity(providerId = 1, kind = Kind.LIVE,
            remoteId = name, name = name, country = country)), 1)
    private fun keys(items: List<RailItem>) = items.map { (it.entry as? RailEntry.Provider)?.category?.name ?: it.entry.key }

    @Test fun denmarkThenSwedenThenNorwayWithoutLosingOtherCategories() {
        val items = listOf(RailItem(RailEntry.Favourites, 1), cat("US| News", "US"), cat("NO| Sport", "NO"),
            cat("DANSKE KANALER"), RailItem(RailEntry.Recent, 1), cat("SE| Film", "SE"), cat("DK Sport"),
            cat("World"), cat("🇩🇰 Denmark 4K"), cat("Other", "GB"))
        assertEquals(listOf("fav", "DANSKE KANALER", "DK Sport", "🇩🇰 Denmark 4K", "recent",
            "SE| Film", "NO| Sport", "US| News", "World", "Other"),
            keys(providerCategoriesOrdered(items, "DK,SE,NO", false)))
        assertEquals(items, providerCategoriesOrdered(items, "", false))
    }

    @Test fun alphabeticalSortingAppliesWithinEachPriorityAndDoesNotHideAnything() {
        val items = listOf(cat("Z", "GB"), cat("DK Z", "DK"), cat("DK A", "DK"), cat("A", "US"))
        assertEquals(listOf("DK A", "DK Z", "A", "Z"), keys(providerCategoriesOrdered(items, "DK", true)))
        assertEquals(listOf("A", "DK A", "DK Z", "Z"), keys(providerCategoriesOrdered(items, "", true)))
    }

    @Test fun ignoresDuplicatesAndInvalidCodes() {
        assertEquals(listOf("DK", "SE", "NO"), parseCategoryCountryPriority("dk,DK,invalid,SE,NO,FI"))
    }
}
