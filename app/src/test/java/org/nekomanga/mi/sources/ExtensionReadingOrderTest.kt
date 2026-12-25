package org.nekomanga.mi.sources

import eu.kanade.tachiyomi.data.database.models.Chapter
import org.junit.Assert.assertEquals
import org.junit.Test

class ExtensionReadingOrderTest {
    private fun chapters(vararg numbers: Float) = numbers.mapIndexed { index, number ->
        Chapter.create().apply {
            chapter_number = number
            url = "/chapter/$index"
        }
    }

    @Test
    fun bothSourceDirectionsStartAtPrologueAndContinueAfterReadChapters() {
        val sequence = (0..141).map { it.toFloat() }
        for (input in listOf(sequence, sequence.reversed())) {
            val rows = chapters(*input.toFloatArray())
            rows.assignReadingOrder()
            val bySource = rows.sortedBy { it.source_order }
            assertEquals(sequence, bySource.map { it.chapter_number })
            assertEquals(
                sequence,
                rows.sortedByDescending { it.smart_order }.map { it.chapter_number },
            )
            bySource.first().read = true
            rows.assignReadingOrder()
            assertEquals(1f, rows.sortedBy { it.source_order }.first { !it.read }.chapter_number)
        }
    }

    @Test
    fun preservesVolumeResetsAndUnnumberedExtras() {
        val rows = chapters(2f, 1f, -1f, 2.5f, 2f, 1f, 0f)
        rows.assignReadingOrder()
        assertEquals(
            rows.reversed().map { it.url },
            rows.sortedBy { it.source_order }.map { it.url },
        )
    }

    @Test
    fun usesDatesWithoutNumbersAndPreservesSourceOrderWithoutEvidence() {
        val rows = chapters(-1f, -1f, -1f)
        rows.assignReadingOrder()
        assertEquals(listOf(0, 1, 2), rows.map { it.source_order })
        rows.first().date_upload = 200L
        rows.last().date_upload = 100L
        rows.assignReadingOrder()
        assertEquals(listOf(2, 1, 0), rows.map { it.source_order })
    }
}
