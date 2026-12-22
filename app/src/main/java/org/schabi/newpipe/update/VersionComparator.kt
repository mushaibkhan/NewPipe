package org.schabi.newpipe.update

object VersionComparator {
    private val VERSION_REGEX = Regex("^(\\d+)\\.(\\d+)\\.(\\d+)(?:-fork\\.(\\d+))?$")

    fun isNewer(
        remote: AppReleaseInfo,
        currentVersionName: String,
        currentVersionCode: Int
    ): Boolean {
        if (remote.versionCode != null) {
            return remote.versionCode > currentVersionCode
        }

        val remoteParsed = parse(remote.versionName) ?: return false
        val currentParsed = parse(currentVersionName) ?: return false
        return remoteParsed > currentParsed
    }

    private fun parse(raw: String): ParsedVersion? {
        val normalized = raw.trim().removePrefix("v").removePrefix("V")
        val match = VERSION_REGEX.matchEntire(normalized) ?: return null
        return ParsedVersion(
            major = match.groupValues[1].toIntOrNull() ?: return null,
            minor = match.groupValues[2].toIntOrNull() ?: return null,
            patch = match.groupValues[3].toIntOrNull() ?: return null,
            forkPatch = match.groupValues[4].toIntOrNull() ?: 0
        )
    }

    private data class ParsedVersion(
        val major: Int,
        val minor: Int,
        val patch: Int,
        val forkPatch: Int
    ) : Comparable<ParsedVersion> {
        override fun compareTo(other: ParsedVersion): Int {
            return compareValuesBy(
                this,
                other,
                ParsedVersion::major,
                ParsedVersion::minor,
                ParsedVersion::patch,
                ParsedVersion::forkPatch
            )
        }
    }
}
