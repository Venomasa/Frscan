package com.frscan.app

import com.frscan.app.engine.ReleaseHistory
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

    @Test
    fun updateChecker_handlesNullJsonFieldsExtractsSha256AndEnforcesHttps() {
        val sampleHash = "a1b2c3d4e5f60718293a4b5c6d7e8f90123456789abcdef0123456789abcdef0"
        val jsonWithNulls = """
            {
              "tag_name": "v1.2.2",
              "name": null,
              "draft": false,
              "prerelease": false,
              "published_at": null,
              "html_url": null,
              "body": null,
              "assets": [
                {
                  "name": "Frscan-v1.2.2.apk",
                  "size": 3012345,
                  "browser_download_url": "http://insecure.example.com/Frscan-v1.2.2.apk"
                }
              ]
            }
        """.trimIndent()

        val parsedNulls = UpdateChecker.parseReleaseJson(jsonWithNulls, currentVersion = "1.2.1")
        assertNotNull(parsedNulls)
        assertEquals("v1.2.2", parsedNulls!!.releaseName)
        assertEquals("", parsedNulls.publishedAt)
        assertEquals(UpdateChecker.REPO_RELEASES_WEB_URL, parsedNulls.htmlUrl)
        assertNull(parsedNulls.notes.summary)
        assertNull(parsedNulls.apkDownloadUrl) // HTTP APK URL rejected

        val bodyWithHash = "Summary: Security update.\n\n### Installation & Integrity\n2. SHA-256: `${sampleHash.uppercase()}`"
        assertEquals(sampleHash, UpdateChecker.extractSha256(bodyWithHash))
        assertNull(UpdateChecker.extractSha256("No checksum here"))

        assertTrue(UpdateChecker.isAllowedHttpsUrl("https://github.com/Venomasa/Frscan/releases"))
        assertFalse(UpdateChecker.isAllowedHttpsUrl("http://github.com/Venomasa/Frscan/releases"))
        assertFalse(UpdateChecker.isAllowedHttpsUrl("file:///etc/passwd"))
        assertFalse(UpdateChecker.isAllowedHttpsUrl("not a url"))
    }

    @Test
    fun semVer_comparesNumericPreReleaseAndRejectsMalformedTags() {
        assertTrue(SemVer.isNewerVersion("1.2.0-beta.2", "1.2.0-beta.10"))
        assertFalse(SemVer.isNewerVersion("1.2.0-beta.10", "1.2.0-beta.2"))
        assertNull(SemVer.parse("vV1.2.3"))
        assertNull(SemVer.parse("1.2.3-"))
    }

    @Test
    fun releaseNotesParser_handlesH1CodeBlocksColonsAndLinks() {
        val markdown = """
            # Frscan 1.2.3
            Summary: Stability & [privacy](https://example.com) release.

            ### Fixed:
            - Fixed *italic* issue and [link](https://example.com)
            ```
            # This comment inside code block is ignored
            ```

            ### SHA-256:
            - deadbeef
        """.trimIndent()

        val parsed = ReleaseNotesParser.parse(markdown)
        assertEquals("Stability & privacy release.", parsed.summary)
        assertEquals(1, parsed.sections.size)
        assertEquals(ReleaseSectionKind.FIXED, parsed.sections[0].kind)
        assertEquals(listOf("Fixed italic issue and link"), parsed.sections[0].items)
    }

    @Test
    fun releaseHistory_isStrictlyDescendingBilingualAndIncludesCurrentVersion() {
        val entries = ReleaseHistory.entries
        assertTrue(entries.isNotEmpty())
        assertEquals(BuildConfig.VERSION_NAME, entries.first().version)

        for (i in entries.indices) {
            val e = entries[i]
            assertNotNull("Invalid SemVer in ReleaseHistory: ${e.version}", SemVer.parse(e.version))
            assertTrue(e.summaryEn.isNotBlank())
            assertTrue(e.summaryAr.isNotBlank())
            assertEquals("Added EN/AR parity mismatch on ${e.version}", e.addedEn.size, e.addedAr.size)
            assertEquals("Improved EN/AR parity mismatch on ${e.version}", e.improvedEn.size, e.improvedAr.size)
            assertEquals("Fixed EN/AR parity mismatch on ${e.version}", e.fixedEn.size, e.fixedAr.size)
            assertTrue(
                "Entry ${e.version} must have at least one changelog item",
                e.addedEn.isNotEmpty() || e.improvedEn.isNotEmpty() || e.fixedEn.isNotEmpty()
            )
            if (i > 0) {
                assertTrue(
                    "Expected ${entries[i - 1].version} > ${e.version}",
                    SemVer.isNewerVersion(e.version, entries[i - 1].version)
                )
            }
        }
    }
}
