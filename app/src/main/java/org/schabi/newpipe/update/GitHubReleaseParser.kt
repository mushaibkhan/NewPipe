package org.schabi.newpipe.update

import com.grack.nanojson.JsonParser
import com.grack.nanojson.JsonParserException
import com.grack.nanojson.JsonWriter

object GitHubReleaseParser {
    private val VERSION_CODE_REGEX = Regex("(?im)^\\s*version_code\\s*:\\s*(\\d+)\\s*$")

    fun parseLatestRelease(json: String): AppReleaseInfo? {
        if (json.isBlank()) {
            return null
        }

        val root = try {
            JsonParser.`object`().from(json)
        } catch (_: JsonParserException) {
            return null
        }

        val tagName = root.getString("tag_name").orEmpty().trim()
        if (tagName.isEmpty()) {
            return null
        }

        val versionName = tagName.removePrefix("v").removePrefix("V")
        val body = root.getString("body").orEmpty()
        val versionCode = VERSION_CODE_REGEX.find(body)?.groupValues?.get(1)?.toIntOrNull()
        val htmlUrl = root.getString("html_url").orEmpty()

        val assets = root.getArray("assets")
        var apkUrl: String? = null
        var apkFileName: String? = null
        var apkSizeBytes = 0L
        var sha256Url: String? = null

        if (assets != null) {
            for (i in 0 until assets.size) {
                val asset = assets.getObject(i) ?: continue
                val name = asset.getString("name").orEmpty()
                val lowerName = name.lowercase()
                val url = asset.getString("browser_download_url").orEmpty()
                if (url.isEmpty()) {
                    continue
                }
                if (apkUrl == null &&
                    lowerName.endsWith(".apk") &&
                    !lowerName.contains("unsigned")
                ) {
                    apkUrl = url
                    apkFileName = name
                    apkSizeBytes = asset.getLong("size", 0L)
                }
            }

            for (i in 0 until assets.size) {
                val asset = assets.getObject(i) ?: continue
                val name = asset.getString("name").orEmpty()
                val lowerName = name.lowercase()
                val url = asset.getString("browser_download_url").orEmpty()
                if (url.isEmpty()) {
                    continue
                }
                if (apkFileName != null && name.equals("$apkFileName.sha256", ignoreCase = true)) {
                    sha256Url = url
                    break
                } else if (sha256Url == null && lowerName.endsWith(".sha256")) {
                    sha256Url = url
                }
            }
        }

        return AppReleaseInfo(
            tagName = tagName,
            versionName = versionName,
            versionCode = versionCode,
            releaseNotes = body,
            htmlUrl = htmlUrl,
            apkUrl = apkUrl,
            apkFileName = apkFileName,
            apkSizeBytes = apkSizeBytes,
            sha256Url = sha256Url
        )
    }

    fun toCompactDataJson(release: AppReleaseInfo): String {
        val notes = if (release.releaseNotes.length > 2000) {
            release.releaseNotes.take(2000) + "…"
        } else {
            release.releaseNotes
        }
        val body = if (release.versionCode != null &&
            VERSION_CODE_REGEX.find(notes) == null
        ) {
            if (notes.isBlank()) {
                "version_code: ${release.versionCode}"
            } else {
                "$notes\n\nversion_code: ${release.versionCode}"
            }
        } else {
            notes
        }

        val writer = JsonWriter.string()
            .`object`()
            .value("tag_name", release.tagName)
            .value("body", body)
            .value("html_url", release.htmlUrl)
            .array("assets")

        if (!release.apkUrl.isNullOrBlank()) {
            writer.`object`()
                .value("name", release.apkFileName ?: "update.apk")
                .value("size", release.apkSizeBytes)
                .value("browser_download_url", release.apkUrl)
                .end()
        }
        if (!release.sha256Url.isNullOrBlank()) {
            val shaName = (release.apkFileName ?: "update.apk") + ".sha256"
            writer.`object`()
                .value("name", shaName)
                .value("size", 0L)
                .value("browser_download_url", release.sha256Url)
                .end()
        }

        return writer.end().end().done()
    }
}
