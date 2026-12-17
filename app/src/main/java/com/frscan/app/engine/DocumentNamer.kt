package com.frscan.app.engine

import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.TimeZone

/**
 * Names for new documents from a user template (pure Kotlin, unit-tested). Tokens:
 * `{date}` 2026-03-14, `{time}` 09.30, `{year}`, `{month}`, `{day}`, `{n}` the document number.
 * Anything else is kept as typed.
 */
object DocumentNamer {

    const val MAX_LENGTH = 64
    val TOKENS = listOf("{date}", "{time}", "{n}", "{year}", "{month}", "{day}")

    /**
     * Puts [token] in place of the selection [start]..[end] of [text], with a space on each side
     * where it would otherwise touch other text ("{date}{n}" would read as one number). Returns
     * the new text and the cursor position after the token, or null when it would not fit.
     */
    fun insertToken(text: String, start: Int, end: Int, token: String): Pair<String, Int>? {
        val a = start.coerceIn(0, text.length)
        val b = end.coerceIn(a, text.length)
        val before = text.substring(0, a)
        val after = text.substring(b)
        val lead = if (before.isNotEmpty() && !before.last().isWhitespace()) " " else ""
        val trail = if (after.isNotEmpty() && !after.first().isWhitespace()) " " else ""
        val result = before + lead + token + trail + after
        if (result.length > MAX_LENGTH) return null
        return result to (before.length + lead.length + token.length + trail.length)
    }

    /**
     * The name for a document created at [nowMs] that will be document number [number]; null when
     * [template] is blank or gives a blank name (the caller then uses the built-in name).
     */
    fun format(
        template: String,
        nowMs: Long,
        number: Int,
        timeZone: TimeZone = TimeZone.getDefault()
    ): String? {
        if (template.isBlank()) return null
        fun f(pattern: String) = SimpleDateFormat(pattern, Locale.US).apply { this.timeZone = timeZone }.format(Date(nowMs))
        val values = mapOf(
            "{date}" to { f("yyyy-MM-dd") },
            "{time}" to { f("HH.mm") },
            "{year}" to { f("yyyy") },
            "{month}" to { f("MM") },
            "{day}" to { f("dd") },
            "{n}" to { number.coerceAtLeast(1).toString() }
        )
        val sb = StringBuilder()
        var i = 0
        while (i < template.length) {
            val match = if (template[i] == '{') values.keys.firstOrNull { template.startsWith(it, i, ignoreCase = true) } else null
            if (match != null) {
                sb.append(values.getValue(match)())
                i += match.length
            } else {
                val ch = template[i]
                sb.append(if (ch == '\n' || ch == '\r' || ch == '\t') ' ' else ch)
                i++
            }
        }
        return sb.toString().replace(Regex(" {2,}"), " ").trim().take(MAX_LENGTH).trim().ifEmpty { null }
    }
}

/** When automatic backups are due and which old ones to remove (pure Kotlin, unit-tested). */
object AutoBackupPolicy {

    const val PREFIX = "Frscan-auto-backup-"
    const val KEEP = 3
    private const val DAY_MS = 24L * 60 * 60 * 1000

    /** Name of a backup made at [nowMs]; names sort by time. */
    fun fileName(nowMs: Long, timeZone: TimeZone = TimeZone.getDefault()): String =
        PREFIX + SimpleDateFormat("yyyy-MM-dd-HHmm", Locale.US).apply { this.timeZone = timeZone }.format(Date(nowMs)) + ".zip"

    /**
     * True when a backup every [intervalDays] days is due. A clock set backwards (last backup in the
     * future) also counts as due, so backups never stop for good.
     */
    fun isDue(lastMs: Long, nowMs: Long, intervalDays: Int): Boolean {
        if (intervalDays <= 0) return false
        if (lastMs <= 0L || lastMs > nowMs + DAY_MS) return true
        // A little slack so a daily backup does not drift later every day
        return nowMs - lastMs >= intervalDays * DAY_MS - 2 * 60 * 60 * 1000L
    }

    private val AUTO_BACKUP_NAME_REGEX =
        Regex("^${Regex.escape(PREFIX)}(\\d{4}-\\d{2}-\\d{2}-\\d{4})(?: \\((\\d+)\\))?\\.zip$")

    /** Automatic backups among [names] to delete so only the newest [keep] remain; other files are never touched. */
    fun toDelete(names: List<String>, keep: Int = KEEP): List<String> {
        val ours = names.mapNotNull { name ->
            val match = AUTO_BACKUP_NAME_REGEX.matchEntire(name) ?: return@mapNotNull null
            Triple(match.groupValues[1], match.groupValues[2].toIntOrNull() ?: 0, name)
        }.sortedWith(
            compareByDescending<Triple<String, Int, String>> { it.first }
                .thenByDescending { it.second }
                .thenByDescending { it.third }
        ).map { it.third }
        return ours.drop(keep.coerceAtLeast(1))
    }
}
