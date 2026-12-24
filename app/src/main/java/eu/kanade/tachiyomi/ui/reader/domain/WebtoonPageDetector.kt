package eu.kanade.tachiyomi.ui.reader.domain

import android.graphics.BitmapFactory
import eu.kanade.tachiyomi.source.model.Page
import eu.kanade.tachiyomi.ui.reader.model.ReaderPage
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.firstOrNull
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.merge

/** Count original pages, never viewer slices or repeated loads of the same page. */
internal class WebtoonPageDetector(private val required: Int) {
    private val tallPages = mutableSetOf<Int>()

    fun record(index: Int, width: Int, height: Int, pageCount: Int = SAMPLE_SIZE): Boolean {
        if (index in 0 until minOf(pageCount, SAMPLE_SIZE) && width > 0 && height >= 3L * width) {
            tallPages.add(index)
        }
        return pageCount > 0 && tallPages.size >= minOf(required, pageCount)
    }

    suspend fun detect(pages: List<ReaderPage>): Boolean {
        // Only observe the loader. Never enqueue a page for detection.
        val ready =
            pages.take(SAMPLE_SIZE).mapIndexed { index, page ->
                flow {
                    page.statusFlow.first { it == Page.State.READY }
                    emit(index to page)
                }
            }
        return ready.merge().firstOrNull { (index, page) ->
            val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            try {
                page.stream?.invoke()?.use { BitmapFactory.decodeStream(it, null, bounds) }
                record(index, bounds.outWidth, bounds.outHeight, pages.size)
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                // A chapter change can close the archive or evict the cached image.
                false
            }
        } != null
    }

    private companion object {
        const val SAMPLE_SIZE = 5
    }
}
