package org.imdtv.iptvtv.data

import org.imdtv.iptvtv.BuildConfig
import org.imdtv.iptvtv.data.update.APK_NAME
import org.imdtv.iptvtv.data.update.RELEASES
import org.junit.Assert.assertEquals
import org.junit.Test

class ValhallaIdentityTest {
    @Test fun applicationIdIsIndependent() {
        assertEquals("dk.valhallatv.app", BuildConfig.APPLICATION_ID)
    }

    @Test fun updatesComeFromThisForkOnly() {
        assertEquals("https://api.github.com/repos/ValhallaDK/Valhalla/releases", RELEASES)
        assertEquals("valhallatv.apk", APK_NAME)
    }
}
