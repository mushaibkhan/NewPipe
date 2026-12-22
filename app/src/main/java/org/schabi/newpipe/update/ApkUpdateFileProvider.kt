package org.schabi.newpipe.update

import androidx.core.content.FileProvider

/**
 * Dedicated FileProvider for sharing downloaded update APKs from {@code cacheDir/updates/}
 * without modifying the third-party filepicker provider paths.
 */
class ApkUpdateFileProvider : FileProvider()
