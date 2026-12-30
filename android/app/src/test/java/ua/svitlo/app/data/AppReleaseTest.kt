package ua.svitlo.app.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class AppReleaseTest {
    @Test
    fun readsVersionFromReleaseRedirect() {
        val base = "https://github.com/StashBank/shotdowns/releases"
        assertEquals("1.2", versionFromReleaseUrl("$base/tag/v1.2"))
        assertEquals("1.10.3", versionFromReleaseUrl("$base/tag/1.10.3"))
    }

    @Test
    fun noVersionWithoutReleases() {
        assertNull(versionFromReleaseUrl("https://github.com/StashBank/shotdowns/releases"))
        assertNull(versionFromReleaseUrl("https://github.com/StashBank/shotdowns/releases/tag/nightly"))
        assertNull(versionFromReleaseUrl(null))
    }

    @Test
    fun comparesVersionsAsNumbers() {
        assertTrue(isNewerVersion("1.10", "1.9"))
        assertTrue(isNewerVersion("1.2.1", "1.2"))
        assertTrue(isNewerVersion("2.0", "1.9"))
        assertFalse(isNewerVersion("1.2", "1.2"))
        assertFalse(isNewerVersion("1.2", "1.2.0"))
        assertFalse(isNewerVersion("1.1", "1.2"))
    }
}
