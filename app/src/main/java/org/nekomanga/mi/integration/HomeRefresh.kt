package org.nekomanga.mi.integration

import eu.kanade.tachiyomi.ui.source.latest.DisplayScreenType
import org.nekomanga.presentation.screens.browse.HomePageManga

/** Keep only failed portions. A successful empty response must remove old entries. */
internal fun MutableList<HomePageManga>.retainFailedRows(
    previous: List<HomePageManga>,
    dexFailed: Boolean,
    failures: Map<DisplayScreenType, Set<String>>,
) {
    previous.forEach { row ->
        val failed = failures[row.displayScreenType].orEmpty()
        val retained =
            row.displayManga.filter { item ->
                item.catalogKey?.let { it in failed } ?: dexFailed
            }
        if (retained.isEmpty()) return@forEach
        val index = indexOfFirst { it.displayScreenType == row.displayScreenType }
        if (index < 0) add(row.copy(displayManga = retained))
        else this[index] = this[index].copy(displayManga = this[index].displayManga + retained)
    }
}
