package org.schabi.newpipe.update

import java.io.Serializable

data class AppReleaseInfo(
    val tagName: String,
    val versionName: String,
    val versionCode: Int?,
    val releaseNotes: String,
    val htmlUrl: String,
    val apkUrl: String?,
    val apkFileName: String?,
    val apkSizeBytes: Long,
    val sha256Url: String?
) : Serializable
