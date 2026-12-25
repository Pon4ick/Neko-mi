// Adapted from https://github.com/mihonapp/mihon (source-api).
// Copyright Tachiyomi and Mihon contributors, Apache-2.0.
package eu.kanade.tachiyomi.source.model

enum class UpdateStrategy {
    ALWAYS_UPDATE,
    ONLY_FETCH_ONCE,
}

sealed class Filter<T>(val name: String, var state: T) {
    open class Header(name: String) : Filter<Any>(name, 0)

    open class Separator(name: String = "") : Filter<Any>(name, 0)

    abstract class Select<V>(name: String, val values: Array<V>, state: Int = 0) :
        Filter<Int>(name, state)

    abstract class Text(name: String, state: String = "") : Filter<String>(name, state)

    abstract class CheckBox(name: String, state: Boolean = false) : Filter<Boolean>(name, state)

    abstract class TriState(name: String, state: Int = STATE_IGNORE) : Filter<Int>(name, state) {
        fun isIgnored() = state == STATE_IGNORE

        fun isIncluded() = state == STATE_INCLUDE

        fun isExcluded() = state == STATE_EXCLUDE

        companion object {
            const val STATE_IGNORE = 0
            const val STATE_INCLUDE = 1
            const val STATE_EXCLUDE = 2
        }
    }

    abstract class Group<V>(name: String, state: List<V>) : Filter<List<V>>(name, state)

    abstract class Sort(name: String, val values: Array<String>, state: Selection? = null) :
        Filter<Sort.Selection?>(name, state) {
        data class Selection(val index: Int, val ascending: Boolean)
    }

    override fun equals(other: Any?) =
        other is Filter<*> && name == other.name && state == other.state

    override fun hashCode() = 31 * name.hashCode() + state.hashCode()
}

data class FilterList(val list: List<Filter<*>>) : List<Filter<*>> by list {
    constructor(vararg filters: Filter<*>) : this(filters.asList())
}

data class MangasPage(val mangas: List<SManga>, val hasNextPage: Boolean)

class SMangaUpdate(
    val manga: suspend () -> SManga,
    val chapters: suspend () -> List<SChapter>,
    val related: (suspend () -> List<SManga>)? = null,
) {
    private var legacyDetails: SManga? = null
    private var legacyEntries: List<SChapter>? = null

    constructor(details: SManga, entries: List<SChapter>) : this(details, entries, null)

    constructor(
        details: SManga,
        entries: List<SChapter>,
        related: List<SManga>? = null,
    ) : this({ details }, { entries }, related?.let { items -> suspend { items } }) {
        legacyDetails = details
        legacyEntries = entries
    }

    constructor(
        details: SManga,
        entries: suspend () -> List<SChapter>,
        related: (suspend () -> List<SManga>)? = null,
    ) : this({ details }, entries, related)

    @JvmName("getManga") fun legacyManga() = checkNotNull(legacyDetails)

    @JvmName("getChapters") fun legacyChapters() = checkNotNull(legacyEntries)
}
