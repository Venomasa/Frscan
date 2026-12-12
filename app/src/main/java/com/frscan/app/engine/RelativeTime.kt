package com.frscan.app.engine

/** Pure helper for the "updated ..." line on document cards (unit-tested). */
object RelativeTime {
    const val JUST_NOW_MILLIS = 60_000L

    /**
     * True when [updatedAt] is less than a minute before [now] (or slightly in the future after a
     * clock change): the card says "Just now" instead of "0 minutes ago".
     */
    fun isJustNow(updatedAt: Long, now: Long): Boolean = now - updatedAt < JUST_NOW_MILLIS
}
