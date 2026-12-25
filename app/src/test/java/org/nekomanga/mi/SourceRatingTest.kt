package org.nekomanga.mi

import eu.kanade.tachiyomi.source.model.SManga
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class SourceRatingTest {
    private fun entry() = SManga.create().apply { title = "Title" }

    @Test
    fun extensionRatingSurvivesCopyWithoutReplacingFollowers() {
        val parsed =
            entry().apply {
                users = "400"
                setRating(SManga.Rating(87, 105))
            }
        val manga = entry().apply { copyFrom(parsed) }
        assertEquals("8.7", manga.rating)
        assertEquals(87, manga.getRating()?.score)
        assertEquals(105, manga.getRating()?.votes)
        assertEquals("400", manga.users)
        manga.setRating(null)
        assertNull(manga.rating)
        assertNull(manga.getRating())
    }

    @Test
    fun mangaDexCopyPreservesPrecisionAndClearsPreviousSourceVotes() {
        val manga = entry().apply { setRating(SManga.Rating(75, 12)) }
        manga.copyFrom(entry().apply { rating = "8.639" })
        assertEquals("8.639", manga.rating)
        assertNull(manga.getRating())
    }
}
