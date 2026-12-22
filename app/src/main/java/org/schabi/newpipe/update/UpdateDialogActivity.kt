package org.schabi.newpipe.update

import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import android.view.View
import android.widget.Button
import android.widget.LinearLayout
import android.widget.ProgressBar
import android.widget.TextView
import android.widget.Toast
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.FileProvider
import androidx.core.content.IntentCompat
import androidx.core.net.toUri
import java.io.File
import java.util.Locale
import java.util.concurrent.Executors
import org.schabi.newpipe.BuildConfig
import org.schabi.newpipe.R
import org.schabi.newpipe.util.ReleaseVersionUtil

class UpdateDialogActivity : AppCompatActivity() {

    private lateinit var release: AppReleaseInfo
    private lateinit var progressContainer: LinearLayout
    private lateinit var progressBar: ProgressBar
    private lateinit var progressText: TextView
    private lateinit var errorText: TextView
    private lateinit var positiveButton: Button
    private lateinit var negativeButton: Button

    private val executor = Executors.newSingleThreadExecutor()
    private val downloader = AppUpdateDownloader()
    private var isDownloading = false
    private var downloadedApk: File? = null
    private var awaitingUnknownSourcesPermission = false

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        if (savedInstanceState != null) {
            awaitingUnknownSourcesPermission = savedInstanceState.getBoolean(
                STATE_AWAITING_UNKNOWN_SOURCES,
                false
            )
            savedInstanceState.getString(STATE_DOWNLOADED_APK_PATH)?.let { path ->
                val file = File(path)
                if (file.exists()) {
                    downloadedApk = file
                }
            }
        }

        val incoming = IntentCompat.getSerializableExtra(
            intent,
            EXTRA_RELEASE_INFO,
            AppReleaseInfo::class.java
        )
        if (incoming == null) {
            finish()
            return
        }
        release = incoming

        setContentView(R.layout.dialog_app_update)
        setFinishOnTouchOutside(false)

        val titleView = findViewById<TextView>(R.id.updateTitle)
        val versionSummary = findViewById<TextView>(R.id.updateVersionSummary)
        val warningView = findViewById<TextView>(R.id.updateWarningText)
        val notesView = findViewById<TextView>(R.id.updateReleaseNotes)
        progressContainer = findViewById(R.id.updateProgressContainer)
        progressBar = findViewById(R.id.updateProgressBar)
        progressText = findViewById(R.id.updateProgressText)
        errorText = findViewById(R.id.updateErrorText)
        positiveButton = findViewById(R.id.updatePositiveButton)
        negativeButton = findViewById(R.id.updateNegativeButton)

        titleView.text = getString(R.string.app_update_available_notification_title)
        val sizeSuffix = if (release.apkSizeBytes > 0L) {
            " (${formatMb(release.apkSizeBytes)})"
        } else {
            ""
        }
        versionSummary.text = getString(
            R.string.app_update_version_summary,
            BuildConfig.VERSION_NAME,
            release.versionName,
            sizeSuffix
        )

        if (!ReleaseVersionUtil.isReleaseApk) {
            warningView.text = getString(R.string.app_update_incompatible_build_warning)
            warningView.visibility = View.VISIBLE
        }

        notesView.text = release.releaseNotes.ifBlank {
            getString(R.string.app_update_no_release_notes)
        }

        negativeButton.text = getString(R.string.app_update_later)
        negativeButton.setOnClickListener {
            if (isDownloading) {
                downloader.cancel()
                isDownloading = false
            }
            finish()
        }

        if (release.apkUrl.isNullOrBlank()) {
            positiveButton.text = getString(R.string.app_update_open_release_page)
            positiveButton.setOnClickListener {
                openReleasePage()
                finish()
            }
        } else {
            positiveButton.text = getString(R.string.app_update_download_and_install)
            positiveButton.setOnClickListener {
                val readyFile = downloadedApk
                if (readyFile != null && readyFile.exists()) {
                    tryInstallApk(readyFile)
                } else if (!isDownloading) {
                    startDownload()
                }
            }
        }
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        outState.putBoolean(STATE_AWAITING_UNKNOWN_SOURCES, awaitingUnknownSourcesPermission)
        downloadedApk?.absolutePath?.let { path ->
            outState.putString(STATE_DOWNLOADED_APK_PATH, path)
        }
    }

    override fun onResume() {
        super.onResume()
        if (awaitingUnknownSourcesPermission) {
            awaitingUnknownSourcesPermission = false
            val readyFile = downloadedApk
            if (readyFile != null && readyFile.exists() && canRequestInstalls()) {
                launchPackageInstaller(readyFile)
            }
        }
    }

    override fun onDestroy() {
        if (isDownloading) {
            downloader.cancel()
        }
        executor.shutdownNow()
        super.onDestroy()
    }

    private fun startDownload() {
        isDownloading = true
        errorText.visibility = View.GONE
        progressContainer.visibility = View.VISIBLE
        progressBar.isIndeterminate = release.apkSizeBytes <= 0L
        progressBar.progress = 0
        progressText.text = getString(R.string.app_update_downloading)
        positiveButton.isEnabled = false
        negativeButton.text = getString(android.R.string.cancel)

        val updatesDir = File(cacheDir, UPDATES_SUBDIR)
        executor.execute {
            var lastPostedPct = -1
            var lastPostedMs = 0L
            val result = downloader.download(release, updatesDir) { bytesRead, totalBytes ->
                val now = android.os.SystemClock.elapsedRealtime()
                val pct = if (totalBytes > 0L) {
                    ((bytesRead * 100L) / totalBytes).toInt().coerceIn(0, 100)
                } else {
                    -1
                }
                val isDone = totalBytes > 0L && bytesRead >= totalBytes
                if (!isDone && pct == lastPostedPct && now - lastPostedMs < 200L) {
                    return@download
                }
                lastPostedPct = pct
                lastPostedMs = now

                runOnUiThread {
                    if (totalBytes > 0L) {
                        progressBar.isIndeterminate = false
                        progressBar.progress = pct
                        progressText.text = getString(
                            R.string.app_update_download_progress,
                            pct,
                            formatMb(bytesRead),
                            formatMb(totalBytes)
                        )
                    } else {
                        progressBar.isIndeterminate = true
                        progressText.text = formatMb(bytesRead)
                    }
                }
            }

            runOnUiThread {
                isDownloading = false
                if (isFinishing || isDestroyed) {
                    return@runOnUiThread
                }
                negativeButton.text = getString(R.string.app_update_later)
                positiveButton.isEnabled = true

                result.onSuccess { file ->
                    downloadedApk = file
                    progressBar.isIndeterminate = false
                    progressBar.progress = 100
                    positiveButton.text = getString(R.string.app_update_install_now)
                    tryInstallApk(file)
                }.onFailure { err ->
                    progressContainer.visibility = View.GONE
                    errorText.text = getString(
                        R.string.app_update_download_failed,
                        err.message ?: getString(R.string.general_error)
                    )
                    errorText.visibility = View.VISIBLE
                }
            }
        }
    }

    private fun tryInstallApk(apkFile: File) {
        if (!canRequestInstalls()) {
            awaitingUnknownSourcesPermission = true
            Toast.makeText(
                this,
                R.string.app_update_install_permission_hint,
                Toast.LENGTH_LONG
            ).show()
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                val settingsIntent = Intent(
                    Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES,
                    "package:$packageName".toUri()
                )
                try {
                    startActivity(settingsIntent)
                } catch (_: ActivityNotFoundException) {
                    Toast.makeText(this, R.string.general_error, Toast.LENGTH_SHORT).show()
                }
            }
            return
        }
        launchPackageInstaller(apkFile)
    }

    private fun canRequestInstalls(): Boolean {
        return Build.VERSION.SDK_INT < Build.VERSION_CODES.O ||
            packageManager.canRequestPackageInstalls()
    }

    private fun launchPackageInstaller(apkFile: File) {
        val uri = FileProvider.getUriForFile(this, "$packageName.update_provider", apkFile)
        val installIntent = Intent(Intent.ACTION_VIEW).apply {
            setDataAndType(uri, APK_MIME_TYPE)
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        try {
            startActivity(installIntent)
        } catch (_: ActivityNotFoundException) {
            Toast.makeText(this, R.string.general_error, Toast.LENGTH_SHORT).show()
        }
    }

    private fun openReleasePage() {
        if (release.htmlUrl.isBlank()) {
            return
        }
        val intent = Intent(Intent.ACTION_VIEW, release.htmlUrl.toUri())
        intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        try {
            startActivity(intent)
        } catch (_: ActivityNotFoundException) {
            Toast.makeText(this, R.string.general_error, Toast.LENGTH_SHORT).show()
        }
    }

    private fun formatMb(bytes: Long): String {
        return String.format(Locale.US, "%.1f MB", bytes / (1024.0 * 1024.0))
    }

    companion object {
        private const val EXTRA_RELEASE_INFO = "extra_release_info"
        private const val STATE_AWAITING_UNKNOWN_SOURCES = "state_awaiting_unknown_sources"
        private const val STATE_DOWNLOADED_APK_PATH = "state_downloaded_apk_path"
        private const val UPDATES_SUBDIR = "updates"
        private const val APK_MIME_TYPE = "application/vnd.android.package-archive"

        @JvmStatic
        fun createIntent(context: Context, release: AppReleaseInfo): Intent {
            return Intent(context, UpdateDialogActivity::class.java).apply {
                putExtra(EXTRA_RELEASE_INFO, release)
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
        }
    }
}
