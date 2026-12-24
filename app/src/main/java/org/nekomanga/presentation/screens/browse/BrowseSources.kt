package org.nekomanga.presentation.screens.browse

import android.content.Context
import eu.kanade.tachiyomi.source.ResolvableSource
import eu.kanade.tachiyomi.source.Source
import eu.kanade.tachiyomi.source.model.Filter
import eu.kanade.tachiyomi.source.model.FilterList
import eu.kanade.tachiyomi.source.model.MangasPage
import eu.kanade.tachiyomi.source.online.utils.MdSort
import kotlinx.coroutines.CancellationException
import org.nekomanga.data.extensions.ExtensionInstaller
import org.nekomanga.data.extensions.ExtensionTitles
import org.nekomanga.data.extensions.ExtensionTrust
import org.nekomanga.data.extensions.SourceOptions
import org.nekomanga.data.extensions.sourceKey

internal const val DEX = "MangaDex"

internal data class BrowseSource(
    val key: String,
    val label: String,
    val version: String,
    val source: Source,
    val generation: Long = ExtensionTitles.generation(source.id).value,
)

internal fun Context.activeCatalogs(previous: List<BrowseSource>): List<BrowseSource> {
    val installer = ExtensionInstaller(this)
    val trust = ExtensionTrust(this)
    val installed = installer.installed()
    trust.reconcile(installed)
    return installed
        .filter(trust::allows)
        .flatMap { entry ->
            try {
                val version = entry.installKey.toString()
                val cached = previous.filter {
                    it.version == version && it.key == entry.sourceKey(it.source.id)
                }
                val sources =
                    if (cached.isNotEmpty()) {
                        val replacements by lazy { installer.discover(entry).associateBy { it.id } }
                        cached.map { existing ->
                            val id = existing.source.id
                            val generation = ExtensionTitles.generation(id).value
                            if (existing.generation == generation) existing
                            else
                                existing.copy(
                                    source = replacements.getValue(id),
                                    generation = generation,
                                )
                        }
                    } else
                        installer.discover(entry).map {
                            BrowseSource(
                                entry.sourceKey(it.id),
                                "${it.name} · ${it.lang.uppercase()}",
                                version,
                                it,
                            )
                        }
                sources
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                emptyList()
            } catch (_: LinkageError) {
                emptyList()
            }
        }
        .distinctBy { it.key }
        .also { catalogs ->
            SourceOptions(this).badgeCatalogKeys = catalogs.mapTo(mutableSetOf()) { it.key }
        }
}

internal fun MdSort.titleOrder() = this == MdSort.TitleDescending || this == MdSort.TitleAscending

internal fun FilterList.applySort(sort: MdSort): Boolean {
    val (labels, ascending) =
        when (sort) {
            MdSort.TitleDescending,
            MdSort.TitleAscending ->
                setOf("title", "name", "название", "по названию") to
                    (sort == MdSort.TitleDescending)
            MdSort.HighestRating,
            MdSort.LowestRating ->
                setOf("rating", "рейтинг", "по рейтингу") to (sort == MdSort.LowestRating)
            MdSort.LatestUploads,
            MdSort.OldestUploads ->
                setOf(
                    "latest uploads",
                    "latest chapter",
                    "last chapter update",
                    "последняя глава",
                    "дата обновления главы",
                    "обновление глав",
                    "chapter update",
                    "last chapter",
                ) to (sort == MdSort.OldestUploads)
            MdSort.RecentlyAdded,
            MdSort.OldestAdded ->
                setOf(
                    "date added",
                    "added",
                    "дата добавления",
                    "по дате добавления",
                    "created at",
                    "дате добавления",
                ) to (sort == MdSort.OldestAdded)
            MdSort.MostFollows,
            MdSort.LeastFollows ->
                setOf("follows", "followers", "подписчики") to (sort == MdSort.LeastFollows)
            MdSort.YearAscending,
            MdSort.YearDescending ->
                setOf("year", "release year", "год выпуска", "год") to
                    (sort == MdSort.YearAscending)
            else -> return false
        }
    // The extension API exposes labels, not semantic sort IDs. Reject ambiguous mappings.
    val sorts = filterIsInstance<Filter.Sort>()
    if (sorts.isNotEmpty()) {
        val field = sorts.singleOrNull() ?: return false
        val index =
            field.values.indices.singleOrNull { field.values[it].trim().lowercase() in labels }
                ?: return false
        field.state = Filter.Sort.Selection(index, ascending)
        return true
    }
    val selects = filterIsInstance<Filter.Select<*>>()
    val directionFields = selects.filter {
        it.name.trim().lowercase() in
            setOf(
                "direction",
                "order direction",
                "sort direction",
                "направление",
                "порядок сортировки",
            )
    }
    if (directionFields.size > 1) return false
    val direction = directionFields.singleOrNull()
    val directions =
        if (ascending) setOf("asc", "ascending", "по возрастанию")
        else setOf("desc", "descending", "по убыванию")
    val explicit =
        when (sort) {
            MdSort.RecentlyAdded ->
                setOf(
                    "recently added",
                    "newest added",
                    "недавно добавленные",
                    "сначала новые добавленные",
                )
            MdSort.LatestUploads -> setOf("latest uploads", "latest chapters", "последние главы")
            MdSort.HighestRating ->
                setOf("highest rating", "top rated", "сначала с высоким рейтингом")
            MdSort.LowestRating -> setOf("lowest rating")
            MdSort.MostFollows -> setOf("most follows", "most followed")
            MdSort.TitleDescending -> setOf("a-z", "а-я", "по алфавиту")
            MdSort.TitleAscending -> setOf("z-a", "я-а")
            else -> emptySet()
        }
    var selected: Pair<Filter.Select<*>, Int>? = null
    for (field in selects) {
        if (
            field === direction ||
                field.name.trim().trimEnd(':').lowercase() !in
                    setOf(
                        "sort",
                        "sort by",
                        "order by",
                        "order",
                        "сортировка",
                        "сортировать по",
                        "сортировка по",
                    )
        )
            continue
        val index =
            field.values.indices.filter { i ->
                val text = (field.values[i] as? String)?.trim()?.lowercase() ?: return@filter false
                text in explicit ||
                    labels.any { label ->
                        directions.any { text == "$label $it" || text == "$label ($it)" }
                    } ||
                    (direction != null && text in labels)
            }
        if (index.isEmpty()) continue
        if (selected != null || index.size != 1) return false
        selected = field to index.single()
    }
    val (field, index) = selected ?: return false
    if (direction != null) {
        direction.state =
            direction.values.indices.singleOrNull {
                (direction.values[it] as? String)?.trim()?.lowercase() in directions
            } ?: return false
    }
    field.state = index
    return true
}

internal suspend fun Source.catalogPage(page: Int, query: String, sort: MdSort): MangasPage? {
    if (query.isBlank() && sort == MdSort.LatestUploads && supportsLatest)
        return getLatestUpdates(page)
    if (query.isBlank() && sort == MdSort.Best) return getPopularManga(page)
    if (this is ResolvableSource && query.startsWith("https://") && isResolvable(query)) {
        val result = resolve(query) as? ResolvableSource.Resource.Manga
        return MangasPage(listOfNotNull(result?.manga), false)
    }
    val filters = getFilterList()
    if (sort != MdSort.Best && !filters.applySort(sort)) {
        if (!sort.titleOrder()) return null
        if (query.isBlank()) return getPopularManga(page)
    }
    return getSearchManga(page, query, filters)
}
