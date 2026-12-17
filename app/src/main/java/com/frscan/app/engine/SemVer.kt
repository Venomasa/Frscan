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
            else -> comparePreRelease(preRelease, other.preRelease)
        }
    }

    companion object {
        private val CORE_SEGMENT_REGEX = Regex("^(0|[1-9][0-9]*)$")
        private val PRE_RELEASE_SEGMENT_REGEX = Regex("^[0-9A-Za-z-]+$")

        private fun comparePreRelease(a: String, b: String): Int {
            val partsA = a.split('.')
            val partsB = b.split('.')
            val len = minOf(partsA.size, partsB.size)
            for (i in 0 until len) {
                val segA = partsA[i]
                val segB = partsB[i]
                val numA = segA.toLongOrNull()
                val numB = segB.toLongOrNull()
                val cmp = when {
                    numA != null && numB != null -> numA.compareTo(numB)
                    numA != null -> -1 // SemVer 2.0.0: numeric identifiers have lower precedence than non-numeric
                    numB != null -> 1
                    else -> segA.compareTo(segB)
                }
                if (cmp != 0) return cmp
            }
            return partsA.size.compareTo(partsB.size)
        }

        fun parse(raw: String): SemVer? {
            val trimmed = raw.trim()
            val strippedPrefix = if (trimmed.startsWith('v') || trimmed.startsWith('V')) {
                trimmed.substring(1)
            } else {
                trimmed
            }
            val cleaned = strippedPrefix.substringBefore("+").trim()
            if (cleaned.isEmpty()) return null

            val dashIdx = cleaned.indexOf('-')
            val corePart = if (dashIdx >= 0) cleaned.substring(0, dashIdx) else cleaned
            val prePart = if (dashIdx >= 0) {
                val candidate = cleaned.substring(dashIdx + 1)
                if (candidate.isBlank()) return null
                // Strict SemVer 2.0.0 dot-separated [0-9A-Za-z-]+ identifiers: blocks '/' and '..'
                val preSegments = candidate.split('.')
                if (preSegments.any { it.isEmpty() || !PRE_RELEASE_SEGMENT_REGEX.matches(it) }) return null
                candidate
            } else {
                null
            }

            val parts = corePart.split('.')
            if (parts.size !in 2..3) return null
            if (parts.any { !CORE_SEGMENT_REGEX.matches(it) }) return null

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
