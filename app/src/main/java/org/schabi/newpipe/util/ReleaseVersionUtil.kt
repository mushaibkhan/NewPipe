package org.schabi.newpipe.util

import android.content.pm.PackageManager
import androidx.core.content.pm.PackageInfoCompat
import java.time.Instant
import java.time.ZonedDateTime
import java.time.format.DateTimeFormatter
import org.schabi.newpipe.App
import org.schabi.newpipe.BuildConfig
import org.schabi.newpipe.error.ErrorInfo
import org.schabi.newpipe.error.ErrorUtil.Companion.createNotification
import org.schabi.newpipe.error.UserAction

object ReleaseVersionUtil {
    private const val RELEASE_PACKAGE_ID = "org.schabi.newpipe"

    // Optional SHA-256 hex fingerprint of your personal release keystore certificate.
    // Leave blank until your keystore is created; once set, auto-checks also verify the signature.
    private const val FORK_RELEASE_CERT_SHA256 = ""

    fun isUpdatableBuild(
        isDebug: Boolean,
        applicationId: String,
        certMatches: Boolean
    ): Boolean {
        return !isDebug && applicationId == RELEASE_PACKAGE_ID && certMatches
    }

    @OptIn(ExperimentalStdlibApi::class)
    val isReleaseApk by lazy {
        val certMatches = if (FORK_RELEASE_CERT_SHA256.isBlank()) {
            true
        } else {
            @Suppress("NewApi")
            val certificates = mapOf(
                FORK_RELEASE_CERT_SHA256.hexToByteArray() to PackageManager.CERT_INPUT_SHA256
            )
            val app = App.instance
            try {
                PackageInfoCompat.hasSignatures(
                    app.packageManager,
                    app.packageName,
                    certificates,
                    false
                )
            } catch (e: PackageManager.NameNotFoundException) {
                createNotification(
                    app,
                    ErrorInfo(
                        e,
                        UserAction.CHECK_FOR_NEW_APP_VERSION,
                        "Could not find package info"
                    )
                )
                false
            }
        }
        isUpdatableBuild(BuildConfig.DEBUG, BuildConfig.APPLICATION_ID, certMatches)
    }

    fun isLastUpdateCheckExpired(expiry: Long): Boolean {
        return Instant.ofEpochSecond(expiry) < Instant.now()
    }

    /**
     * Coerce expiry date time in between 6 hours and 72 hours from now
     *
     * @return Epoch second of expiry date time
     */
    fun coerceUpdateCheckExpiry(expiryString: String?): Long {
        val nowPlus6Hours = ZonedDateTime.now().plusHours(6)
        val expiry = expiryString?.let {
            ZonedDateTime.from(DateTimeFormatter.RFC_1123_DATE_TIME.parse(it))
                .coerceIn(nowPlus6Hours, nowPlus6Hours.plusHours(66))
        } ?: nowPlus6Hours
        return expiry.toEpochSecond()
    }
}
