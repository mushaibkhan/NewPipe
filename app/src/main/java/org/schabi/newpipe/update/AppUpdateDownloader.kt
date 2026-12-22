package org.schabi.newpipe.update

import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.util.concurrent.TimeUnit
import okhttp3.Call
import okhttp3.OkHttpClient
import okhttp3.Request

class AppUpdateDownloader(
    private val client: OkHttpClient = defaultClient()
) {
    @Volatile
    private var activeCall: Call? = null

    @Volatile
    private var cancelled = false

    fun download(
        release: AppReleaseInfo,
        updatesDir: File,
        onProgress: (bytesRead: Long, totalBytes: Long) -> Unit
    ): Result<File> {
        val apkUrl = release.apkUrl
            ?: return Result.failure(IOException("Release does not include an APK asset"))

        cancelled = false
        if (!updatesDir.exists() && !updatesDir.mkdirs()) {
            return Result.failure(IOException("Could not create updates directory"))
        }
        UpdateSecurityUtils.cleanupUpdatesDir(updatesDir)

        val fileName = UpdateSecurityUtils.sanitizeApkFileName(release.apkFileName)
        val partFile = File(updatesDir, "$fileName.part")
        val finalFile = File(updatesDir, fileName)

        return try {
            val request = Request.Builder()
                .url(apkUrl)
                .header("User-Agent", USER_AGENT)
                .build()
            val call = client.newCall(request)
            activeCall = call

            call.execute().use { response ->
                if (!response.isSuccessful) {
                    throw IOException("Unexpected HTTP ${response.code} while downloading APK")
                }
                val body = response.body
                val totalBytes = if (body.contentLength() > 0L) {
                    body.contentLength()
                } else {
                    release.apkSizeBytes
                }

                var bytesRead = 0L
                body.byteStream().use { input ->
                    FileOutputStream(partFile).use { output ->
                        val buffer = ByteArray(8192)
                        while (true) {
                            if (cancelled) {
                                throw IOException("Download cancelled")
                            }
                            val count = input.read(buffer)
                            if (count <= 0) break
                            output.write(buffer, 0, count)
                            bytesRead += count
                            onProgress(bytesRead, totalBytes)
                        }
                        output.flush()
                    }
                }

                if (bytesRead <= 0L) {
                    throw IOException("Downloaded APK is empty")
                }
            }

            if (cancelled) {
                throw IOException("Download cancelled")
            }

            val shaUrl = release.sha256Url
            if (!shaUrl.isNullOrBlank()) {
                val expectedSha = fetchExpectedSha256(shaUrl)
                    ?: throw IOException("Invalid SHA-256 checksum file")
                if (!UpdateSecurityUtils.verifyFileSha256(partFile, expectedSha)) {
                    throw IOException("APK SHA-256 checksum mismatch")
                }
            }

            if (finalFile.exists()) {
                finalFile.delete()
            }
            if (!partFile.renameTo(finalFile)) {
                partFile.copyTo(finalFile, overwrite = true)
                partFile.delete()
            }

            Result.success(finalFile)
        } catch (e: Exception) {
            partFile.delete()
            finalFile.delete()
            Result.failure(e)
        } finally {
            activeCall = null
        }
    }

    fun cancel() {
        cancelled = true
        activeCall?.cancel()
    }

    private fun fetchExpectedSha256(shaUrl: String): String? {
        val request = Request.Builder()
            .url(shaUrl)
            .header("User-Agent", USER_AGENT)
            .build()
        val call = client.newCall(request)
        activeCall = call
        call.execute().use { response ->
            if (!response.isSuccessful) {
                throw IOException("Unexpected HTTP ${response.code} while downloading checksum")
            }
            return UpdateSecurityUtils.parseExpectedSha256(response.body.string())
        }
    }

    companion object {
        private const val USER_AGENT = "NewPipe-Fork-Updater"

        private fun defaultClient(): OkHttpClient = OkHttpClient.Builder()
            .connectTimeout(30, TimeUnit.SECONDS)
            .readTimeout(60, TimeUnit.SECONDS)
            .followRedirects(true)
            .build()
    }
}
