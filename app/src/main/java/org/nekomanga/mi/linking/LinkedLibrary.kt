package org.nekomanga.mi.linking

import org.nekomanga.domain.manga.LibraryMangaItem

// Project each filtered category separately. Never move a member into another category.
internal fun List<LibraryMangaItem>.linkedCards(
    byMember: Map<Long, TitleGroup>,
    catalog: Map<Long, LibraryMangaItem>,
): List<LibraryMangaItem> {
    if (byMember.isEmpty()) return this
    val visible = associateBy { it.displayManga.mangaId }
    val shown = mutableSetOf<String>()
    return mapNotNull { item ->
        val group = byMember[item.displayManga.mangaId] ?: return@mapNotNull item
        if (!shown.add(group.key)) return@mapNotNull null
        val owner = visible[group.primary] ?: item
        val cover =
            catalog[group.cover]?.displayManga?.currentArtwork ?: owner.displayManga.currentArtwork
        val title =
            catalog[group.metadata]?.displayManga?.getTitle() ?: owner.displayManga.getTitle()
        owner.copy(
            displayManga = owner.displayManga.copy(currentArtwork = cover, userTitle = title),
        )
    }
}
