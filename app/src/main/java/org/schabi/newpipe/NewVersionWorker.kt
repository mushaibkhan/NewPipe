package org.schabi.newpipe

import android.app.PendingIntent
import android.content.Context
import android.util.Log
import android.widget.Toast
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.app.PendingIntentCompat
import androidx.core.content.ContextCompat
import androidx.core.content.edit
import androidx.preference.PreferenceManager
import androidx.work.Data
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.Worker
import androidx.work.WorkerParameters
import androidx.work.workDataOf
import java.io.IOException
import java.util.UUID
import org.schabi.newpipe.extractor.downloader.Response
import org.schabi.newpipe.extractor.exceptions.ReCaptchaException
import org.schabi.newpipe.update.AppReleaseInfo
import org.schabi.newpipe.update.GitHubReleaseParser
import org.schabi.newpipe.update.UpdateDialogActivity
import org.schabi.newpipe.update.VersionComparator
import org.schabi.newpipe.util.ReleaseVersionUtil

class NewVersionWorker(
    context: Context,
    workerParams: WorkerParameters
) : Worker(context, workerParams) {

    private fun showToastOnMain(resId: Int) {
        ContextCompat.getMainExecutor(applicationContext).execute {
            Toast.makeText(applicationContext, resId, Toast.LENGTH_SHORT).show()
        }
    }

    private fun showUpdateNotification(release: AppReleaseInfo) {
        val intent = UpdateDialogActivity.createIntent(applicationContext, release)
        val pendingIntent = PendingIntentCompat.getActivity(
            applicationContext,
            NOTIFICATION_ID,
            intent,
            PendingIntent.FLAG_UPDATE_CURRENT,
            false
        )
        val channelId = applicationContext.getString(R.string.app_update_notification_channel_id)
        val notificationBuilder = NotificationCompat.Builder(applicationContext, channelId)
            .setSmallIcon(R.drawable.ic_newpipe_update)
            .setVisibility(NotificationCompat.VISIBILITY_PUBLIC)
            .setAutoCancel(true)
            .setContentIntent(pendingIntent)
            .setContentTitle(
                applicationContext.getString(R.string.app_update_available_notification_title)
            )
            .setContentText(
                applicationContext.getString(
                    R.string.app_update_available_notification_text,
                    release.versionName
                )
            )

        val notificationManager = NotificationManagerCompat.from(applicationContext)
        if (notificationManager.areNotificationsEnabled()) {
            notificationManager.notify(NOTIFICATION_ID, notificationBuilder.build())
        }
    }

    @Throws(IOException::class, ReCaptchaException::class)
    private fun checkNewVersion(): Data {
        val isManual = inputData.getBoolean(IS_MANUAL, false)
        if (!isManual && !ReleaseVersionUtil.isReleaseApk) {
            return Data.EMPTY
        }

        if (!isManual) {
            val prefs = PreferenceManager.getDefaultSharedPreferences(applicationContext)
            val expiry = prefs.getLong(applicationContext.getString(R.string.update_expiry_key), 0)
            if (!ReleaseVersionUtil.isLastUpdateCheckExpired(expiry)) {
                return Data.EMPTY
            }
        }

        val response = DownloaderImpl.getInstance().get(
            GITHUB_RELEASES_API_URL,
            mapOf("Accept" to listOf("application/vnd.github+json"))
        )
        return handleResponse(response, isManual)
    }

    private fun handleResponse(response: Response, isManual: Boolean): Data {
        val prefs = PreferenceManager.getDefaultSharedPreferences(applicationContext)
        try {
            val newExpiry = ReleaseVersionUtil.coerceUpdateCheckExpiry(response.getHeader("expires"))
            prefs.edit {
                putLong(applicationContext.getString(R.string.update_expiry_key), newExpiry)
            }
        } catch (e: Exception) {
            if (DEBUG) {
                Log.w(TAG, "Could not extract and save new expiry date", e)
            }
        }

        if (response.responseCode() == 404) {
            if (isManual) {
                showToastOnMain(R.string.app_update_unavailable_toast)
            }
            return Data.EMPTY
        }

        if (response.responseCode() !in 200..299) {
            if (isManual) {
                showToastOnMain(R.string.general_error)
            }
            return Data.EMPTY
        }

        val body = response.responseBody()
        val release = GitHubReleaseParser.parseLatestRelease(body)
        if (release == null) {
            if (DEBUG) {
                Log.w(TAG, "Could not parse GitHub latest release response")
            }
            if (isManual) {
                showToastOnMain(R.string.app_update_unavailable_toast)
            }
            return Data.EMPTY
        }

        if (!VersionComparator.isNewer(release, BuildConfig.VERSION_NAME, BuildConfig.VERSION_CODE)) {
            if (isManual) {
                showToastOnMain(R.string.app_update_unavailable_toast)
            }
            return Data.EMPTY
        }

        showUpdateNotification(release)
        return workDataOf(
            OUT_UPDATE_AVAILABLE to true,
            OUT_RELEASE_JSON to GitHubReleaseParser.toCompactDataJson(release)
        )
    }

    override fun doWork(): Result {
        return try {
            Result.success(checkNewVersion())
        } catch (e: IOException) {
            Log.w(TAG, "Could not fetch GitHub Releases API: probably network problem", e)
            if (inputData.getBoolean(IS_MANUAL, false)) {
                showToastOnMain(R.string.network_error)
            }
            Result.failure()
        } catch (e: ReCaptchaException) {
            Log.e(TAG, "ReCaptchaException should never happen here.", e)
            Result.failure()
        }
    }

    companion object {
        private val DEBUG = MainActivity.DEBUG
        private val TAG = NewVersionWorker::class.java.simpleName
        private const val GITHUB_RELEASES_API_URL =
            "https://api.github.com/repos/mushaibkhan/NewPipe/releases/latest"
        private const val NOTIFICATION_ID = 2000
        private const val IS_MANUAL = "isManual"
        const val OUT_UPDATE_AVAILABLE = "outUpdateAvailable"
        const val OUT_RELEASE_JSON = "outReleaseJson"

        @JvmStatic
        fun enqueueNewVersionCheckingWork(context: Context, isManual: Boolean) {
            enqueueNewVersionCheckingWorkWithId(context, isManual)
        }

        @JvmStatic
        fun enqueueNewVersionCheckingWorkWithId(context: Context, isManual: Boolean): UUID {
            val workRequest = OneTimeWorkRequestBuilder<NewVersionWorker>()
                .setInputData(workDataOf(IS_MANUAL to isManual))
                .build()
            WorkManager.getInstance(context).enqueue(workRequest)
            return workRequest.id
        }
    }
}
