package org.schabi.newpipe.util

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ReleaseVersionUtilTest {

    @Test
    fun testReleaseExactPackageIdIsUpdatable() {
        assertTrue(ReleaseVersionUtil.isUpdatableBuild(false, "org.schabi.newpipe", true))
    }

    @Test
    fun testDebugBuildNotAutoUpdatable() {
        assertFalse(ReleaseVersionUtil.isUpdatableBuild(true, "org.schabi.newpipe.debug", true))
        assertFalse(ReleaseVersionUtil.isUpdatableBuild(true, "org.schabi.newpipe", true))
    }

    @Test
    fun testContinuousBuildNotAutoUpdatable() {
        assertFalse(
            ReleaseVersionUtil.isUpdatableBuild(false, "org.schabi.newpipe.continuous", true)
        )
    }

    @Test
    fun testCertMismatchNotAutoUpdatable() {
        assertFalse(ReleaseVersionUtil.isUpdatableBuild(false, "org.schabi.newpipe", false))
    }
}
