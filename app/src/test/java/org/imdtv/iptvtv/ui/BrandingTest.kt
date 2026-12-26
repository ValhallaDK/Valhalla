package org.imdtv.iptvtv.ui

import android.content.res.Configuration
import org.imdtv.iptvtv.R
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import java.util.Locale

/** All supported localizations must greet users as ValhallaTV. */
@RunWith(RobolectricTestRunner::class)
class BrandingTest {
    @Test fun welcomeAndCrashStringsUseTheForkName() {
        val app = RuntimeEnvironment.getApplication()
        val languages = listOf("da", "en", "de", "el", "es", "fr", "it", "ja", "nl", "pl", "pt", "ro", "sq", "sv", "tr")
        for (language in languages) {
            val config = Configuration(app.resources.configuration).apply {
                setLocale(Locale.forLanguageTag(language))
            }
            val context = app.createConfigurationContext(config)
            val name = context.getString(R.string.app_name)
            assertEquals("ValhallaTV", name)
            for (resource in listOf(R.string.pl_welcome, R.string.crash_title)) {
                val text = context.getString(resource)
                assertTrue("$language: $text", text.contains(name))
                assertFalse("$language: $text", text.contains("IMD TV", ignoreCase = true))
            }
        }
    }
}
