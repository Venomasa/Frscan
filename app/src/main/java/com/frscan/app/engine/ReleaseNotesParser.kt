package com.frscan.app.engine

enum class ReleaseSectionKind {
    ADDED,
    IMPROVED,
    FIXED,
    GENERAL
}

data class ReleaseNoteSection(
    val title: String,
    val kind: ReleaseSectionKind,
    val items: List<String>
)

data class ParsedReleaseNotes(
    val summary: String?,
    val sections: List<ReleaseNoteSection>
)

object ReleaseNotesParser {

    private val skippedHeadingTokens = setOf(
        "installation",
        "install",
        "integrity",
        "installation & integrity",
        "checksum",
        "checksums",
        "sha-256",
        "sha256",
        "downloads",
        "download",
        "assets"
    )

    fun parse(markdown: String): ParsedReleaseNotes {
        val lines = markdown.replace("\r\n", "\n").lines()
        var summary: String? = null
        val sections = mutableListOf<ReleaseNoteSection>()

        var currentTitle: String? = null
        var currentKind = ReleaseSectionKind.GENERAL
        var currentItems = mutableListOf<String>()
        var skipCurrentSection = false
        var inFencedCodeBlock = false

        fun flushSection() {
            if (!skipCurrentSection && currentItems.isNotEmpty() && currentTitle != null) {
                sections += ReleaseNoteSection(
                    title = currentTitle!!,
                    kind = currentKind,
                    items = currentItems.toList()
                )
            }
            currentItems = mutableListOf()
        }

        for (rawLine in lines) {
            val trimmed = rawLine.trim()
            if (trimmed.isEmpty()) continue

            if (trimmed.startsWith("```")) {
                inFencedCodeBlock = !inFencedCodeBlock
                continue
            }
            if (inFencedCodeBlock) continue

            if (trimmed.startsWith("#")) {
                val heading = trimmed.trimStart('#').trim()
                val normalized = heading.lowercase().trimEnd(':').trim()

                // Skip top-level release title lines like "# Frscan 1.1.0" or "## Frscan 1.1.0"
                val isTopHeading = (trimmed.startsWith("# ") || trimmed.startsWith("## ")) && !trimmed.startsWith("### ")
                if (isTopHeading && (normalized.startsWith("frscan") || normalized.startsWith("release"))) {
                    continue
                }

                flushSection()

                if (skippedHeadingTokens.any { normalized == it || normalized.startsWith("$it ") }) {
                    skipCurrentSection = true
                    currentTitle = null
                    continue
                }

                skipCurrentSection = false
                currentTitle = heading.trimEnd(':').trim()
                currentKind = classifyHeading(normalized)
                continue
            }

            if (skipCurrentSection) continue

            if (currentTitle == null) {
                val summaryPrefix = "summary:"
                if (trimmed.lowercase().startsWith(summaryPrefix)) {
                    summary = cleanInlineMarkdown(trimmed.substring(summaryPrefix.length))
                } else if (summary == null && !trimmed.startsWith("-") && !trimmed.startsWith("*")) {
                    summary = cleanInlineMarkdown(trimmed)
                }
                continue
            }

            if (trimmed.startsWith("- ") || trimmed.startsWith("* ") || trimmed.startsWith("• ")) {
                val itemText = cleanInlineMarkdown(trimmed.substring(2))
                if (itemText.isNotEmpty()) {
                    currentItems += itemText
                }
            } else if (trimmed.matches(Regex("^\\d+\\.\\s+.*"))) {
                val itemText = cleanInlineMarkdown(trimmed.replaceFirst(Regex("^\\d+\\.\\s+"), ""))
                if (itemText.isNotEmpty()) {
                    currentItems += itemText
                }
            } else if (currentItems.isNotEmpty()) {
                // Continuation line for the previous bullet item
                val last = currentItems.lastIndex
                currentItems[last] = "${currentItems[last]} ${cleanInlineMarkdown(trimmed)}"
            }
        }

        flushSection()
        return ParsedReleaseNotes(summary = summary, sections = sections)
    }

    private fun classifyHeading(normalizedHeading: String): ReleaseSectionKind {
        return when {
            normalizedHeading.contains("added") ||
                normalizedHeading.contains("new") ||
                normalizedHeading.contains("feature") -> ReleaseSectionKind.ADDED

            normalizedHeading.contains("improv") ||
                normalizedHeading.contains("highlight") ||
                normalizedHeading.contains("chang") ||
                normalizedHeading.contains("enhanc") -> ReleaseSectionKind.IMPROVED

            normalizedHeading.contains("fix") ||
                normalizedHeading.contains("bug") -> ReleaseSectionKind.FIXED

            else -> ReleaseSectionKind.GENERAL
        }
    }

    private fun cleanInlineMarkdown(raw: String): String {
        return raw.trim()
            .replace(Regex("\\[([^\\]]+)]\\([^)]+\\)"), "$1")
            .replace(Regex("\\*\\*(.+?)\\*\\*"), "$1")
            .replace(Regex("__(.+?)__"), "$1")
            .replace(Regex("(?<!\\*)\\*([^*]+?)\\*(?!\\*)"), "$1")
            .replace("`", "")
            .replace(Regex("\\s+"), " ")
            .trim()
    }
}
