package com.frscan.app.engine

/**
 * What another app asked for when it opened Frscan to pick a file (GET_CONTENT / PICK), as pure
 * Kotlin (unit-tested): which formats it accepts and whether it takes several files.
 */
data class PickRequest(val acceptsPdf: Boolean, val acceptsJpeg: Boolean, val allowMultiple: Boolean) {

    val acceptsAnything: Boolean get() = acceptsPdf || acceptsJpeg

    /** The format to start with: PDF keeps every page in one file, so prefer it when both work. */
    val defaultFormat: ExportFormat? get() = when {
        acceptsPdf -> ExportFormat.PDF
        acceptsJpeg -> ExportFormat.JPG
        else -> null
    }

    /** How many exported files to hand back: all of them only when the caller takes several. */
    fun filesToReturn(exported: Int): Int = if (allowMultiple) exported else minOf(1, exported)

    companion object {
        private fun matches(pattern: String, mime: String): Boolean {
            val p = pattern.substringBefore(';').trim().lowercase()
            if (p == "*/*" || p == "*") return true
            val (pt, ps) = p.split('/', limit = 2).let { it[0] to it.getOrElse(1) { "*" } }
            val (mt, ms) = mime.split('/', limit = 2).let { it[0] to it[1] }
            return pt == mt && (ps == "*" || ps == ms)
        }

        /** [type] is the intent's MIME type, [extraMimeTypes] its EXTRA_MIME_TYPES when present. */
        fun parse(type: String?, extraMimeTypes: List<String>?, allowMultiple: Boolean): PickRequest {
            val wanted = extraMimeTypes?.filter { it.isNotBlank() }?.takeIf { it.isNotEmpty() }
                ?: listOf(type?.takeIf { it.isNotBlank() } ?: "*/*")
            return PickRequest(
                acceptsPdf = wanted.any { matches(it, "application/pdf") },
                acceptsJpeg = wanted.any { matches(it, "image/jpeg") },
                allowMultiple = allowMultiple
            )
        }
    }
}
