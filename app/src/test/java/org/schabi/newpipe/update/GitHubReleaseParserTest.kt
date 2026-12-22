package org.schabi.newpipe.update

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class GitHubReleaseParserTest {

    @Test
    fun testParseValidReleaseWithApkAndChecksum() {
        val json = """
            {
              "tag_name": "v0.29.4-fork.1",
              "name": "NewPipe Fork 0.29.4-fork.1",
              "body": "Bug fixes and cast updates\nversion_code: 1019\nEnjoy!",
              "html_url": "https://github.com/mushaibkhan/NewPipe/releases/tag/v0.29.4-fork.1",
              "assets": [
                {
                  "name": "NewPipe-fork-0.29.4-fork.1.apk",
                  "size": 12345678,
                  "browser_download_url": "https://example.com/NewPipe-fork-0.29.4-fork.1.apk"
                },
                {
                  "name": "NewPipe-fork-0.29.4-fork.1.apk.sha256",
                  "size": 100,
                  "browser_download_url": "https://example.com/NewPipe-fork-0.29.4-fork.1.apk.sha256"
                }
              ]
            }
        """.trimIndent()

        val release = GitHubReleaseParser.parseLatestRelease(json)
        assertNotNull(release)
        assertEquals("v0.29.4-fork.1", release!!.tagName)
        assertEquals("0.29.4-fork.1", release.versionName)
        assertEquals(1019, release.versionCode)
        assertEquals("https://example.com/NewPipe-fork-0.29.4-fork.1.apk", release.apkUrl)
        assertEquals("NewPipe-fork-0.29.4-fork.1.apk", release.apkFileName)
        assertEquals(12345678L, release.apkSizeBytes)
        assertEquals("https://example.com/NewPipe-fork-0.29.4-fork.1.apk.sha256", release.sha256Url)
    }

    @Test
    fun testSkipsUnsignedApkAndHandlesMissingAsset() {
        val json = """
            {
              "tag_name": "v0.29.4",
              "body": "Release notes",
              "html_url": "https://github.com/mushaibkhan/NewPipe/releases/tag/v0.29.4",
              "assets": [
                {
                  "name": "NewPipe-unsigned.apk",
                  "size": 999999,
                  "browser_download_url": "https://example.com/NewPipe-unsigned.apk"
                }
              ]
            }
        """.trimIndent()

        val release = GitHubReleaseParser.parseLatestRelease(json)
        assertNotNull(release)
        assertNull(release!!.apkUrl)
        assertNull(release.apkFileName)
        assertEquals("https://github.com/mushaibkhan/NewPipe/releases/tag/v0.29.4", release.htmlUrl)
    }

    @Test
    fun testMalformedJsonReturnsNull() {
        assertNull(GitHubReleaseParser.parseLatestRelease("{not json"))
        assertNull(GitHubReleaseParser.parseLatestRelease(""))
    }

    @Test
    fun testCompactDataJsonStaysUnderWorkManagerLimit() {
        val hugeBody = "line\n".repeat(12000) + "version_code: 1020\n"
        val release = AppReleaseInfo(
            tagName = "v0.29.4-fork.2",
            versionName = "0.29.4-fork.2",
            versionCode = 1020,
            releaseNotes = hugeBody,
            htmlUrl = "https://github.com/mushaibkhan/NewPipe/releases/tag/v0.29.4-fork.2",
            apkUrl = "https://example.com/NewPipe-fork-0.29.4-fork.2.apk",
            apkFileName = "NewPipe-fork-0.29.4-fork.2.apk",
            apkSizeBytes = 25000000L,
            sha256Url = "https://example.com/NewPipe-fork-0.29.4-fork.2.apk.sha256"
        )

        val compactJson = GitHubReleaseParser.toCompactDataJson(release)
        assertTrue(compactJson.toByteArray(Charsets.UTF_8).size < 8192)
        val roundTripped = GitHubReleaseParser.parseLatestRelease(compactJson)
        assertNotNull(roundTripped)
        assertEquals("v0.29.4-fork.2", roundTripped!!.tagName)
        assertEquals(1020, roundTripped.versionCode)
        assertEquals(release.apkUrl, roundTripped.apkUrl)
        assertEquals(release.sha256Url, roundTripped.sha256Url)
    }
}
