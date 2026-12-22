package org.schabi.newpipe.update

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class VersionComparatorTest {

    private fun release(tagName: String, versionCode: Int? = null): AppReleaseInfo {
        val versionName = tagName.removePrefix("v").removePrefix("V")
        return AppReleaseInfo(
            tagName = tagName,
            versionName = versionName,
            versionCode = versionCode,
            releaseNotes = "",
            htmlUrl = "https://example.com/release",
            apkUrl = null,
            apkFileName = null,
            apkSizeBytes = 0L,
            sha256Url = null
        )
    }

    @Test
    fun testVersionCodeTakesPrecedence() {
        assertTrue(VersionComparator.isNewer(release("v0.29.4", 1019), "0.29.4", 1018))
        assertFalse(VersionComparator.isNewer(release("v0.29.5", 1018), "0.29.4", 1018))
        assertFalse(VersionComparator.isNewer(release("v9.9.9", 1017), "0.29.4", 1018))
    }

    @Test
    fun testSemverAndForkSuffixOrdering() {
        assertTrue(VersionComparator.isNewer(release("v0.29.4"), "0.29.3", 1017))
        assertFalse(VersionComparator.isNewer(release("v0.29.4"), "0.29.4", 1018))
        assertTrue(VersionComparator.isNewer(release("v0.29.4-fork.1"), "0.29.4", 1018))
        assertTrue(VersionComparator.isNewer(release("v0.29.4-fork.2"), "0.29.4-fork.1", 1018))
        assertFalse(VersionComparator.isNewer(release("v0.29.4"), "0.29.4-fork.1", 1018))
        assertTrue(VersionComparator.isNewer(release("v0.29.5"), "0.29.4-fork.9", 1018))
    }
}
