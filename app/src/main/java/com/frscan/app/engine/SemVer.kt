package com.frscan.app.engine

data class SemVer(
    val major: Int,
    val minor: Int,
    val patch: Int,
    val preRelease: String? = null
) : Comparable<SemVer> {

    override fun compareTo(other: SemVer): Int {
        if (major != other.major) return major.compareTo(other.major)
        if (minor != other.minor) return minor.compareTo(other.minor)
        if (patch != other.patch) return patch.compareTo(other.patch)

        // Stable release (preRelease == null) is strictly newer than pre-release of same x.y.z
        return when {
            preRelease == null && other.preRelease == null -> 0
            preRelease == null -> 1
            other.preRelease == null -> -1
            else -> preRelease.compareTo(other.preRelease, ignoreCase = true)
        }
    }

    companion object {
        fun parse(raw: String): SemVer? {
            val cleaned = raw.trim()
                .removePrefix("v")
                .removePrefix("V")
                .substringBefore("+")
                .trim()
            if (cleaned.isEmpty()) return null

            val dashIdx = cleaned.indexOf('-')
            val corePart = if (dashIdx >= 0) cleaned.substring(0, dashIdx) else cleaned
            val prePart = if (dashIdx >= 0) cleaned.substring(dashIdx + 1).ifBlank { null } else null

            val parts = corePart.split('.')
            if (parts.size !in 2..3) return null

            val major = parts[0].toIntOrNull() ?: return null
            val minor = parts[1].toIntOrNull() ?: return null
            val patch = if (parts.size == 3) parts[2].toIntOrNull() ?: return null else 0
            if (major < 0 || minor < 0 || patch < 0) return null

            return SemVer(major = major, minor = minor, patch = patch, preRelease = prePart)
        }

        fun isNewerVersion(current: String, remote: String): Boolean {
            val cur = parse(current) ?: return false
            val rem = parse(remote) ?: return false
            return rem > cur
        }
    }
}
