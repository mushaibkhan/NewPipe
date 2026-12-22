package org.schabi.newpipe.update

import java.nio.file.Files
import java.security.MessageDigest
import okhttp3.Interceptor
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class AppUpdateDownloaderTest {

    private fun release(apkUrl: String, sha256Url: String? = null) = AppReleaseInfo(
        tagName = "v0.29.4-fork.1",
        versionName = "0.29.4-fork.1",
        versionCode = 1019,
        releaseNotes = "",
        htmlUrl = "https://example.com/release",
        apkUrl = apkUrl,
        apkFileName = "NewPipe-fork-0.29.4-fork.1.apk",
        apkSizeBytes = 0L,
        sha256Url = sha256Url
    )

    private fun clientWith(handler: (String) -> Pair<Int, ByteArray>): OkHttpClient {
        val interceptor = Interceptor { chain ->
            val request = chain.request()
            val (code, bytes) = handler(request.url.toString())
            Response.Builder()
                .request(request)
                .protocol(Protocol.HTTP_1_1)
                .code(code)
                .message(if (code in 200..299) "OK" else "Error")
                .body(bytes.toResponseBody("application/octet-stream".toMediaType()))
                .build()
        }
        return OkHttpClient.Builder().addInterceptor(interceptor).build()
    }

    @Test
    fun testNon2xxResponseFailsAndLeavesNoPartFile() {
        val dir = Files.createTempDirectory("dl-502").toFile()
        try {
            val downloader = AppUpdateDownloader(clientWith { 502 to "Bad Gateway".toByteArray() })
            val result = downloader.download(release("https://example.com/app.apk"), dir) { _, _ -> }
            assertTrue(result.isFailure)
            assertTrue(dir.listFiles().isNullOrEmpty())
        } finally {
            dir.deleteRecursively()
        }
    }

    @Test
    fun testSha256MismatchDeletesDownloadedFile() {
        val dir = Files.createTempDirectory("dl-bad-sha").toFile()
        try {
            val client = clientWith { url ->
                if (url.endsWith(".sha256")) {
                    200 to ("0".repeat(64) + "  app.apk\n").toByteArray()
                } else {
                    200 to "apk-binary-bytes".toByteArray()
                }
            }
            val downloader = AppUpdateDownloader(client)
            val result = downloader.download(
                release("https://example.com/app.apk", "https://example.com/app.apk.sha256"),
                dir
            ) { _, _ -> }
            assertTrue(result.isFailure)
            assertTrue(dir.listFiles().isNullOrEmpty())
        } finally {
            dir.deleteRecursively()
        }
    }

    @Test
    fun testSuccessfulDownloadWithMatchingSha256() {
        val dir = Files.createTempDirectory("dl-ok").toFile()
        try {
            val payload = "verified-apk-contents-12345".toByteArray()
            val sha = MessageDigest.getInstance("SHA-256").digest(payload)
                .joinToString("") { "%02x".format(it) }
            val client = clientWith { url ->
                if (url.endsWith(".sha256")) {
                    200 to "$sha  NewPipe-fork-0.29.4-fork.1.apk\n".toByteArray()
                } else {
                    200 to payload
                }
            }
            val progressValues = mutableListOf<Long>()
            val downloader = AppUpdateDownloader(client)
            val result = downloader.download(
                release("https://example.com/app.apk", "https://example.com/app.apk.sha256"),
                dir
            ) { read, _ -> progressValues.add(read) }

            assertTrue(result.isSuccess)
            val file = result.getOrThrow()
            assertTrue(file.exists())
            assertEquals("NewPipe-fork-0.29.4-fork.1.apk", file.name)
            assertEquals(payload.size.toLong(), file.length())
            assertTrue(progressValues.isNotEmpty())
            assertEquals(payload.size.toLong(), progressValues.last())
        } finally {
            dir.deleteRecursively()
        }
    }
}
