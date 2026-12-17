package com.frscan.app.data.storage

/**
 * How many photos of one import are processed at the same time. Each page can hold two or three
 * full-size bitmaps (about 40 MB each at the 3600 px storage limit), so this stays at one on
 * small or old devices and only rises with plenty of RAM and cores.
 */
object ImportParallelism {

    private const val GB = 1024L * 1024L * 1024L

    /**
     * Pure function (unit-tested). [totalRamBytes] is the device RAM the system reports (a little
     * under the marketing size), [sdkInt] the Android API level: from API 26 bitmap pixels live
     * outside the Java heap, so several pages at once no longer press on the app's heap limit.
     */
    fun pagesAtOnce(
        pageCount: Int,
        cores: Int,
        totalRamBytes: Long,
        lowRamDevice: Boolean,
        sdkInt: Int,
        availRamBytes: Long = totalRamBytes,
        lowMemory: Boolean = false
    ): Int {
        if (pageCount < 2 || lowRamDevice || lowMemory || sdkInt < 26 || cores < 4) return 1
        if (availRamBytes < GB / 2) return 1
        val byRam = when {
            totalRamBytes >= 11L * GB / 2 && availRamBytes >= GB -> 3 // 6 GB phones and up with headroom
            totalRamBytes >= 14L * GB / 5 -> 2 // 3-4 GB phones
            else -> 1
        }
        val byCores = if (cores >= 8) 3 else 2
        return minOf(byRam, byCores, pageCount)
    }
}
