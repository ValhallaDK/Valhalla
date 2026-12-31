package org.imdtv.iptvtv

import org.junit.Assert.assertEquals
import org.junit.Test

class SmokeTest {
    @Test
    fun applicationIdIsCorrect() {
        assertEquals("dk.valhallatv.app", BuildConfig.APPLICATION_ID)
    }
}
