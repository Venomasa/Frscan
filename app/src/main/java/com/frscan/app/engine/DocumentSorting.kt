package com.frscan.app.engine

import com.frscan.app.data.db.DocumentWithMeta
import com.frscan.app.data.prefs.DocumentSort
import java.text.Collator
import java.util.Locale

/** Pure ordering of the document list (unit-tested). Pinned documents always come first. */
object DocumentSorting {

    fun sort(
        docs: List<DocumentWithMeta>,
        sort: DocumentSort,
        sizes: Map<Long, Long> = emptyMap(),
        locale: Locale = Locale.getDefault()
    ): List<DocumentWithMeta> {
        val collator = Collator.getInstance(locale).apply { strength = Collator.SECONDARY }
        val byChoice: Comparator<DocumentWithMeta> = when (sort) {
            DocumentSort.UPDATED -> compareByDescending { it.updatedAt }
            DocumentSort.OLDEST -> compareBy { it.createdAt }
            DocumentSort.NAME -> Comparator { a, b -> collator.compare(a.title.trim(), b.title.trim()) }
            DocumentSort.SIZE -> compareByDescending { sizes[it.id] ?: 0L }
        }
        return docs.sortedWith(
            compareByDescending<DocumentWithMeta> { it.isPinned }
                .then(byChoice)
                .thenByDescending { it.updatedAt }
                .thenByDescending { it.id }
        )
    }
}
