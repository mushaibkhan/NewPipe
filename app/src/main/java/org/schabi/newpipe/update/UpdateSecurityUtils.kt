package org.schabi.newpipe.update

import java.io.File
import java.io.FileInputStream
import java.security.MessageDigest

object UpdateSecurityUtils {
    private val SHA256_REGEX = Regex("(?i)\\b([0-9a-f]{64})\\b")
    private val SAFE_CHARS_REGEX = Regex("[^A-Za-z0-9._-]")
    private const val DEFAULT_APK_NAME = "newpipe-update.apk"

    fun sanitizeApkFileName(rawName: String?): String {
        if (rawName.isNullOrBlank()) {
            return DEFAULT_APK_NAME
        }
        val baseName = rawName.substringAfterLast('/').substringAfterLast('\\')
            .replace(SAFE_CHARS_REGEX, "_")
            .trim('.')
        if (baseName.isEmpty()) {
            return DEFAULT_APK_NAME
        }
        return if (baseName.lowercase().endsWith(".apk")) baseName else "$baseName.apk"
    }

    fun parseExpectedSha256(content: String?): String? {
        if (content.isNullOrBlank()) {
            return null
        }
        return SHA256_REGEX.find(content)?.groupValues?.get(1)?.lowercase()
    }

    fun verifyFileSha256(file: File, expectedHex: String): Boolean {
        val normalizedExpected = expectedHex.trim().lowercase()
        if (!SHA256_REGEX.matches(normalizedExpected) || !file.isFile) {
            return false
        }
        val digest = MessageDigest.getInstance("SHA-256")
        FileInputStream(file).use { input ->
            val buffer = ByteArray(8192)
            while (true) {
                val read = input.read(buffer)
                if (read <= 0) break
                digest.update(buffer, 0, read)
            }
        }
        val actual = digest.digest().joinToString("") { "%02x".format(it) }
        return actual == normalizedExpected
    }

    fun cleanupUpdatesDir(updatesDir: File) {
        if (!updatesDir.exists()) {
            return
        }
        updatesDir.listFiles()?.forEach { file ->
            if (file.isFile) {
                val lower = file.name.lowercase()
                if (lower.endsWith(".apk") || lower.endsWith(".part")) {
                    file.delete()
                }
            }
        }
    }
}
