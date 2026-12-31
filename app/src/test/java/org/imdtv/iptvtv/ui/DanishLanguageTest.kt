package org.imdtv.iptvtv.ui

import android.app.Application
import android.content.Context
import org.imdtv.iptvtv.R
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28], application = Application::class)
class DanishLanguageTest {
    @Test fun danishIsTheDefaultAndIsOfferedInSettings() {
        val ctx = RuntimeEnvironment.getApplication()
        assertTrue(AppLanguage.TAGS.contains("da"))
        assertEquals("Dansk", AppLanguage.nativeName("da"))
        assertEquals("da", AppLanguage.get(ctx))
        assertEquals("Velkommen til ValhallaTV", AppLanguage.wrap(ctx).getString(R.string.pl_welcome))
    }

    @Test fun explicitSystemLanguageAndEnglishArePreserved() {
        val ctx = RuntimeEnvironment.getApplication()
        val prefs = ctx.getSharedPreferences("app_language", Context.MODE_PRIVATE)
        prefs.edit().putString("tag", "").commit()
        assertEquals("", AppLanguage.get(ctx))
        prefs.edit().putString("tag", "en").commit()
        assertEquals("en", AppLanguage.get(ctx))
        assertEquals("Welcome to ValhallaTV", AppLanguage.wrap(ctx).getString(R.string.pl_welcome))
    }
}
