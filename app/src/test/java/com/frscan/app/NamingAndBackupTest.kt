package com.frscan.app

import com.frscan.app.engine.AutoBackupPolicy
import com.frscan.app.engine.DocumentNamer
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.TimeZone

class NamingAndBackupTest {

    private val utc = TimeZone.getTimeZone("UTC")
    // 2026-03-14 09:05 UTC
    private val t = 1773479100000L

    @Test
    fun namer_fillsTokensAndKeepsOtherText() {
        assertEquals("Receipt 2026-03-14 09.05", DocumentNamer.format("Receipt {date} {time}", t, 7, utc))
        assertEquals("Doc 7 (14/03/2026)", DocumentNamer.format("Doc {n} ({day}/{month}/{year})", t, 7, utc))
        assertEquals("فاتورة 2026-03-14", DocumentNamer.format("فاتورة {DATE}", t, 1, utc))
        assertEquals("{unknown} 1", DocumentNamer.format("{unknown} {n}", t, 0, utc))
        assertEquals("a b", DocumentNamer.format("  a \n\t b  ", t, 1, utc))
        assertNull(DocumentNamer.format("   ", t, 1, utc))
        assertNull(DocumentNamer.format("", t, 1, utc))
        assertEquals(DocumentNamer.MAX_LENGTH, DocumentNamer.format("x".repeat(100), t, 1, utc)!!.length)
    }

    @Test
    fun autoBackup_isDueOnSchedule() {
        val day = 24L * 60 * 60 * 1000
        assertFalse(AutoBackupPolicy.isDue(0L, t, 0))
        assertTrue(AutoBackupPolicy.isDue(0L, t, 7))
        assertFalse(AutoBackupPolicy.isDue(t - 3 * day, t, 7))
        assertTrue(AutoBackupPolicy.isDue(t - 7 * day, t, 7))
        // A daily backup made a little later yesterday is still due today
        assertTrue(AutoBackupPolicy.isDue(t - day + 60 * 60 * 1000L, t, 1))
        assertFalse(AutoBackupPolicy.isDue(t - 6 * 60 * 60 * 1000L, t, 1))
        // Clock moved backwards: back up again rather than never
        assertTrue(AutoBackupPolicy.isDue(t + 30 * day, t, 7))
    }

    @Test
    fun autoBackup_keepsOnlyTheNewestOwnFiles() {
        val names = listOf(
            AutoBackupPolicy.fileName(t, utc),
            "Frscan-auto-backup-2026-01-01-0800.zip",
            "Frscan-auto-backup-2026-02-01-0800.zip",
            "Frscan-auto-backup-2025-12-01-0800.zip",
            "Frscan-backup-2020-01-01.zip",
            "Invoice.pdf",
            "Frscan-auto-backup-notes.txt"
        )
        assertEquals("Frscan-auto-backup-2026-03-14-0905.zip", names[0])
        assertEquals(
            listOf("Frscan-auto-backup-2025-12-01-0800.zip"),
            AutoBackupPolicy.toDelete(names)
        )
        assertEquals(emptyList<String>(), AutoBackupPolicy.toDelete(names.take(2)))
    }

    @Test
    fun insertToken_goesAtTheCursorWithSpacesAroundIt() {
        assertEquals("Contract {n}" to 12, DocumentNamer.insertToken("Contract", 8, 8, "{n}"))
        assertEquals("Contract {n} {date}" to 12, DocumentNamer.insertToken("Contract {date}", 8, 8, "{n}"))
        assertEquals("Contract {n} {date}" to 13, DocumentNamer.insertToken("Contract {date}", 9, 9, "{n}"))
        assertEquals("{date} x" to 7, DocumentNamer.insertToken("x", 0, 0, "{date}"))
        // A selection is replaced; out-of-range cursors are clamped
        assertEquals("A {year}" to 8, DocumentNamer.insertToken("A B", 2, 3, "{year}"))
        assertEquals("A {n}" to 5, DocumentNamer.insertToken("A", 9, 99, "{n}"))
        assertEquals(null, DocumentNamer.insertToken("x".repeat(DocumentNamer.MAX_LENGTH - 2), 0, 0, "{date}"))
    }
}
