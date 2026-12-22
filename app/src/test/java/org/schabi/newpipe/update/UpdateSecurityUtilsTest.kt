package org.schabi.newpipe.update

import java.io.File
import java.nio.file.Files
import java.security.MessageDigest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class UpdateSecurityUtilsTest {

    @Test
    fun testSanitizeApkFileNameStripsPathTraversal() {
        assertEquals("app.apk", UpdateSecurityUtils.sanitizeApkFileName("../../evil/app.apk"))
        assertEquals("newpipe-update.apk", UpdateSecurityUtils.sanitizeApkFileName(null))
        assertEquals("newpipe-update.apk", UpdateSecurityUtils.sanitizeApkFileName(""))
        assertEquals("release.apk", UpdateSecurityUtils.sanitizeApkFileName("release"))
    }

    @Test
    fun testParseExpectedSha256() {
        val hex = "a1b2c3d4".repeat(8)
        assertEquals(
            hex,
            UpdateSecurityUtils.parseExpectedSha256("${hex.uppercase()}  NewPipe-fork-0.29.4.apk\n")
        )
        assertEquals(hex, UpdateSecurityUtils.parseExpectedSha256(hex))
        assertNull(UpdateSecurityUtils.parseExpectedSha256("not-a-hash"))
        assertNull(UpdateSecurityUtils.parseExpectedSha256(""))
        assertNull(UpdateSecurityUtils.parseExpectedSha256(null))
    }

    @Test
    fun testVerifyFileSha256() {
        val tempFile = Files.createTempFile("update-test", ".apk").toFile()
        try {
            val payload = "hello-newpipe-apk".toByteArray()
            tempFile.writeBytes(payload)
            val digest = MessageDigest.getInstance("SHA-256").digest(payload)
                .joinToString("") { "%02x".format(it) }

            assertTrue(UpdateSecurityUtils.verifyFileSha256(tempFile, digest))
            assertFalse(UpdateSecurityUtils.verifyFileSha256(tempFile, "0".repeat(64)))
        } finally {
            tempFile.delete()
        }
    }

    @Test
    fun testCleanupUpdatesDirDeletesStaleFiles() {
        val dir = Files.createTempDirectory("updates-clean").toFile()
        try {
            val apk = File(dir, "old.apk").apply { writeText("old") }
            val part = File(dir, "partial.apk.part").apply { writeText("part") }
            UpdateSecurityUtils.cleanupUpdatesDir(dir)
            assertFalse(apk.exists())
            assertFalse(part.exists())
        } finally {
            dir.deleteRecursively()
        }
    }
}
