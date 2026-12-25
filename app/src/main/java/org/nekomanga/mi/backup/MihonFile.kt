package org.nekomanga.mi.backup

import java.io.InputStream
import java.net.URLDecoder
import okio.Buffer
import okio.buffer
import okio.gzip
import okio.source
import org.nekomanga.data.database.entity.*
import org.nekomanga.mi.sources.SourceResolver

internal data class ForeignTitle(
    val source: Long,
    val url: String,
    val title: String,
    val favorite: Boolean,
    val added: Long,
    val status: Int,
    val categories: List<Long>,
    val chapters: List<ChapterEntity>,
    val history: Map<String, HistoryEntity>,
    val tracks: List<TrackEntity>,
)

internal data class MihonFile(
    val titles: List<ForeignTitle>,
    val categories: Map<Long, String>,
    val skipped: Int,
    val unsupported: Int,
    val orphanHistory: Int,
    val unsupportedTracks: Int,
    val settings: Int,
)

// Read the Mihon 0.x wire layout. Never deserialize preferences, stores or opaque memos.
internal object MihonReader {
    private const val LIMIT = 24L * 1024 * 1024

    fun read(input: InputStream): MihonFile =
        input.source().buffer().use { raw ->
            val stream =
                if (raw.request(2) && raw.peek().readShort().toInt() == 0x1f8b) raw.gzip().buffer()
                else raw
            val data = Buffer()
            while (data.size <= LIMIT && stream.read(data, 8192) != -1L) Unit
            require(data.size in 1..LIMIT)
            Decoder().decode(data)
        }

    private class Decoder {
        var unsupported = 0
        var tracksSkipped = 0
        var orphan = 0
        var skipped = 0
        var fields = 0

        private fun Any.buffer() = Buffer().write(this as ByteArray)

        private fun Buffer.number(): Long {
            var result = 0L
            for (i in 0..9) {
                val n = readByte().toInt() and 255
                require(i != 9 || n <= 1)
                result = result or ((n and 127).toLong() shl (7 * i))
                if (n < 128) return result
            }
            error("Invalid integer")
        }

        private fun Buffer.message(repeated: Set<Int> = emptySet(), allowed: Set<Int>): Fields {
            val map = mutableMapOf<Int, MutableList<Any>>()
            while (!exhausted()) {
                require(++fields <= 900000)
                val key = number()
                require(key in 8..0xffffffffL)
                val tag = (key ushr 3).toInt()
                val value: Any =
                    when (key.toInt() and 7) {
                        0 -> number()
                        1 -> Double.fromBits(readLongLe())
                        2 -> {
                            val length = number()
                            require(length in 0..size)
                            readByteArray(length)
                        }
                        5 -> Float.fromBits(readIntLe())
                        else -> error("Unsupported wire type")
                    }
                if (tag !in allowed) {
                    unsupported++
                    continue
                }
                val values = map.getOrPut(tag) { mutableListOf() }
                require(values.isEmpty() || tag in repeated)
                require(values.size < 60000)
                values.add(value)
            }
            return Fields(map)
        }

        private class Fields(val data: Map<Int, List<Any>>) {
            fun all(tag: Int) = data[tag].orEmpty()

            fun n(tag: Int, default: Long = 0) = (data[tag]?.single() ?: default) as Long

            fun int(tag: Int) = n(tag).also { require(it in 0..Int.MAX_VALUE.toLong()) }.toInt()

            fun flag(tag: Int, default: Boolean = false) =
                n(tag, if (default) 1 else 0).also { require(it in 0..1) } == 1L

            fun f(tag: Int) = ((data[tag]?.single() ?: 0f) as Float).also { require(it.isFinite()) }

            fun text(tag: Int) = data[tag]?.single()?.let { string(it) }.orEmpty()

            fun string(value: Any) =
                (value as ByteArray)
                    .also { require(it.size <= 65536) }
                    .decodeToString(throwOnInvalidSequence = true)
                    .also { require('\u0000' !in it) }

            fun path(tag: Int) =
                text(tag).also {
                    require(
                        it.isNotBlank() &&
                            it.length <= 8192 &&
                            it.none(Char::isISOControl) &&
                            !secret.containsMatchIn(URLDecoder.decode(it, "UTF-8")),
                    )
                }
        }

        fun decode(buffer: Buffer): MihonFile {
            val tags = setOf(1, 2, 101, 104, 105, 106)
            val root = buffer.message(tags, tags)
            for (tag in 104..106) require(root.all(tag).all { it is ByteArray })
            require(unsupported == 0 && root.all(1).size in 1..5000)
            root.all(101).forEach {
                val s = it.buffer().message(allowed = setOf(1, 2, 3))
                require(2 in s.data)
                s.n(2)
                s.text(1)
                s.text(3)
            }
            val categories =
                root.all(2).associate {
                    val c = it.buffer().message(allowed = setOf(1, 2, 3, 100))
                    c.n(2) to c.text(1).also { require(it.isNotBlank()) }
                }
            require(
                categories.size == root.all(2).size &&
                    categories.values.distinct().size == categories.size,
            )
            val titles = root.all(1).mapNotNull { title(it.buffer()) }
            require(titles.distinctBy { it.source to it.url }.size == titles.size)
            return MihonFile(
                titles,
                categories,
                skipped,
                unsupported,
                orphan,
                tracksSkipped,
                (104..106).sumOf { root.all(it).size },
            )
        }

        private fun title(bytes: Buffer): ForeignTitle? {
            val m =
                bytes.message(setOf(16, 17, 18, 104), setOf(1, 2, 3, 8, 13, 16, 17, 18, 100, 104))
            require(1 in m.data)
            val id = m.n(1)
            val url = m.path(2)
            val title = m.text(3)
            require(title.isNotBlank())
            if (id <= 0 || SourceResolver.isMangaDex(id, url)) {
                skipped++
                return null
            }
            val chapters = m.all(16).map { chapter(it.buffer()) }
            val paths = chapters.map { it.url }.toSet()
            require(paths.size == chapters.size)
            val history = mutableMapOf<String, HistoryEntity>()
            for (row in m.all(104)) {
                val h = row.buffer().message(allowed = setOf(1, 2, 3))
                val path = h.path(1)
                require(2 in h.data && h.n(2) >= 0 && h.n(3) >= 0)
                if (path !in paths) orphan++
                else
                    require(
                        history.put(
                            path,
                            HistoryEntity(chapterId = 0, lastRead = h.n(2), timeRead = h.n(3)),
                        ) == null,
                    )
            }
            val tracks = m.all(18).mapNotNull { track(it.buffer()) }
            require(tracks.distinctBy { it.trackServiceId }.size == tracks.size)
            return ForeignTitle(
                id,
                url,
                title,
                m.flag(100, true),
                m.n(13).also { require(it >= 0) },
                m.int(8),
                m.all(17).map { it as Long }.distinct(),
                chapters,
                history,
                tracks,
            )
        }

        private fun chapter(bytes: Buffer): ChapterEntity {
            val c = bytes.message(setOf(16), (1..10).toSet() + (14..17))
            val name = c.text(2)
            require(name.isNotBlank())
            val scan = c.all(16).joinToString(", ") { c.string(it) }.ifBlank { c.text(3) }
            return ChapterEntity(
                mangaId = 0,
                url = c.path(1),
                name = name,
                chapterTxt = c.text(15),
                chapterTitle = name,
                vol = c.text(14),
                scanlator = scan.ifBlank { null },
                uploader = null,
                isUnavailable = false,
                read = c.flag(4),
                bookmark = c.flag(5),
                lastPageRead = c.int(6),
                pagesLeft = 0,
                chapterNumber = c.f(9),
                sourceOrder = c.int(10),
                smartOrder = c.int(10),
                dateFetch = c.n(7),
                dateUpload = c.n(8),
                mangadexChapterId = null,
                language = c.text(17).ifBlank { null },
            )
        }

        private fun track(bytes: Buffer): TrackEntity? {
            val t = bytes.message(allowed = (1..12).toSet() + 100)
            val media = t.n(3).takeUnless { it == 0L } ?: t.n(100)
            if (t.int(1) !in supportedServices || t.flag(12) || media <= 0) {
                tracksSkipped++
                return null
            }
            return TrackEntity(
                0,
                0,
                t.int(1),
                media,
                t.n(2).takeIf { it > 0 },
                t.text(5),
                t.f(6),
                t.int(7),
                t.int(9),
                t.f(8),
                t.text(4)
                    .takeIf { it.startsWith("https://") && '?' !in it && '@' !in it && '#' !in it }
                    .orEmpty(),
                t.n(10),
                t.n(11),
            )
        }
    }

    private val secret =
        Regex(
            "(?i)(?:[?&#;]|^)(?:[^=&#;]*(?:token|session|signature|cookie|password|auth)[^=&#;]*|key|api_key|sid|sig|jwt|expires|credential|x-amz-credential)=|^(?:[a-z]+:)?//[^/]*@",
        )
}

internal val supportedServices = setOf(1, 2, 3, 7)
