package org.schabi.newpipe.update

import com.grack.nanojson.JsonParser
import com.grack.nanojson.JsonParserException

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
}
