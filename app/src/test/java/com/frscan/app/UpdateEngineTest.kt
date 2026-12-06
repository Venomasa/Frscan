package com.frscan.app

import com.frscan.app.engine.ReleaseNotesParser
import com.frscan.app.engine.ReleaseSectionKind
import com.frscan.app.engine.SemVer
import com.frscan.app.engine.UpdateChecker
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class UpdateEngineTest {

    @Test
    fun semVer_comparesNumericallyAndHandlesPreReleases() {
        assertTrue(SemVer.isNewerVersion("1.0.0", "v1.1.0"))
        assertTrue(SemVer.isNewerVersion("1.0.9", "v1.0.10"))
        assertTrue(SemVer.isNewerVersion("1.2.0", "1.10.0"))
        assertTrue(SemVer.isNewerVersion("1.1.0-beta.1", "1.1.0"))

        assertFalse(SemVer.isNewerVersion("1.1.0", "v1.1.0"))
        assertFalse(SemVer.isNewerVersion("1.2.0", "v1.1.9"))
        assertFalse(SemVer.isNewerVersion("1.1.0", "v1.1.0-rc.1"))
        assertFalse(SemVer.isNewerVersion("1.0.0", "not-a-version"))
    }

    @Test
    fun releaseNotesParser_extractsSummaryAndStructuredSectionsWithoutFooter() {
        val markdown = """
            Summary: In-app GitHub release updater and structured notes.

            ### Added
            - Full-screen **Update Page** with direct APK install
            - Optional auto-check in `Settings`

            ### Improved
            - Cleaner navigation transition

            ### Fixed
            - Prevented 180-degree portrait flip

            ### Installation & Integrity
            1. Download `Frscan-v1.1.0.apk` below
            2. SHA-256: `abc123`
        """.trimIndent()

        val parsed = ReleaseNotesParser.parse(markdown)
        assertEquals("In-app GitHub release updater and structured notes.", parsed.summary)
        assertEquals(3, parsed.sections.size)

        assertEquals(ReleaseSectionKind.ADDED, parsed.sections[0].kind)
        assertEquals(
            listOf(
                "Full-screen Update Page with direct APK install",
                "Optional auto-check in Settings"
            ),
            parsed.sections[0].items
        )
        assertEquals(ReleaseSectionKind.IMPROVED, parsed.sections[1].kind)
        assertEquals(ReleaseSectionKind.FIXED, parsed.sections[2].kind)
    }

    @Test
    fun updateChecker_parsesValidNewerReleaseAndSkipsDraftPrereleaseOrOlder() {
        val validJson = """
            {
              "tag_name": "v1.2.0",
              "name": "Frscan 1.2.0",
              "draft": false,
              "prerelease": false,
              "published_at": "2026-12-06T12:00:00Z",
              "html_url": "https://github.com/Venomasa/Frscan/releases/tag/v1.2.0",
              "body": "Summary: Faster PDF compression.\n\n### Improved\n- Smaller PDF output",
              "assets": [
                {
                  "name": "Frscan-v1.2.0.apk",
                  "size": 3000000,
                  "browser_download_url": "https://github.com/Venomasa/Frscan/releases/download/v1.2.0/Frscan-v1.2.0.apk"
                }
              ]
            }
        """.trimIndent()

        val parsed = UpdateChecker.parseReleaseJson(validJson, currentVersion = "1.1.0")
        assertNotNull(parsed)
        assertEquals("v1.2.0", parsed!!.versionTag)
        assertEquals("1.2.0", parsed.displayVersion)
        assertEquals(3_000_000L, parsed.apkSizeBytes)
        assertEquals(
            "https://github.com/Venomasa/Frscan/releases/download/v1.2.0/Frscan-v1.2.0.apk",
            parsed.apkDownloadUrl
        )
        assertEquals("Faster PDF compression.", parsed.notes.summary)
        assertEquals(1, parsed.notes.sections.size)

        // Same version -> null
        assertNull(UpdateChecker.parseReleaseJson(validJson, currentVersion = "1.2.0"))

        // Draft or prerelease -> null
        val draftJson = validJson.replace("\"draft\": false", "\"draft\": true")
        assertNull(UpdateChecker.parseReleaseJson(draftJson, currentVersion = "1.0.0"))

        val preJson = validJson.replace("\"prerelease\": false", "\"prerelease\": true")
        assertNull(UpdateChecker.parseReleaseJson(preJson, currentVersion = "1.0.0"))
    }
}
