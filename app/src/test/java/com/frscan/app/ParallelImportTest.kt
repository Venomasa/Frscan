package com.frscan.app

import com.frscan.app.data.storage.ImportParallelism
import com.frscan.app.data.storage.ImportProgress
import com.frscan.app.data.storage.ImportStage
import com.frscan.app.data.storage.LeadPageProgress
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Test

class ParallelImportTest {

    private val gb = 1024L * 1024L * 1024L

    @Test
    fun pagesAtOnce_staysAtOneOnSmallOrOldDevicesAndSinglePhotos() {
        assertEquals(1, ImportParallelism.pagesAtOnce(1, 8, 8 * gb, false, 34))
        assertEquals(1, ImportParallelism.pagesAtOnce(20, 8, 8 * gb, true, 34))
        assertEquals(1, ImportParallelism.pagesAtOnce(20, 8, 8 * gb, false, 25))
        assertEquals(1, ImportParallelism.pagesAtOnce(20, 2, 8 * gb, false, 34))
        assertEquals(1, ImportParallelism.pagesAtOnce(20, 8, 2 * gb, false, 34))
    }

    @Test
    fun pagesAtOnce_growsWithRamAndCores() {
        // 4 GB phone reports about 3.6 GB
        assertEquals(2, ImportParallelism.pagesAtOnce(20, 8, 36 * gb / 10, false, 34))
        // 8 GB phone, 8 cores
        assertEquals(3, ImportParallelism.pagesAtOnce(20, 8, 75 * gb / 10, false, 34))
        // Plenty of RAM but only 4 cores
        assertEquals(2, ImportParallelism.pagesAtOnce(20, 4, 75 * gb / 10, false, 34))
        // Never more than the photos in the batch
        assertEquals(2, ImportParallelism.pagesAtOnce(2, 8, 75 * gb / 10, false, 34))
    }

    @Test
    fun leadPageProgress_onlyShowsTheEarliestUnfinishedPage() = runTest {
        val shown = ArrayList<ImportProgress>()
        val lead = LeadPageProgress({ shown += it }, total = 3)
        lead.reporter(1).report(ImportStage.DETECTING, null) // page 2 runs ahead: hidden
        lead.reporter(0).report(ImportStage.DETECTING, null)
        lead.done(0)
        lead.reporter(0).report(ImportStage.SAVING, null) // a finished page never shows again
        lead.reporter(1).report(ImportStage.SAVING, null)
        lead.done(2) // page 3 finished first; page 2 is still the lead
        lead.reporter(1).report(ImportStage.SAVING, null)
        assertEquals(listOf(0, 1, 1), shown.map { it.index })
        assertEquals(listOf(3, 3, 3), shown.map { it.total })
        assertEquals(ImportStage.DETECTING, shown[0].stage)
    }
}
