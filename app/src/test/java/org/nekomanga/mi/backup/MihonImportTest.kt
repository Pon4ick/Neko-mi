package org.nekomanga.mi.backup

import eu.kanade.tachiyomi.data.backup.models.Backup
import eu.kanade.tachiyomi.data.backup.models.BackupManga
import java.io.ByteArrayOutputStream
import java.util.zip.GZIPOutputStream
import kotlinx.serialization.Serializable
import kotlinx.serialization.protobuf.ProtoBuf
import kotlinx.serialization.protobuf.ProtoNumber
import org.junit.Assert.*
import org.junit.Test
import org.nekomanga.mi.linking.TitleGroup
import org.nekomanga.mi.migration.*

class MihonImportTest {
    @Serializable
    private data class File(
        @ProtoNumber(1) val rows: List<Title>,
        @ProtoNumber(104) val ignored: ByteArray,
    )

    @Serializable
    private data class Title(
        @ProtoNumber(1) val source: Long,
        @ProtoNumber(2) val url: String,
        @ProtoNumber(3) val title: String,
        @ProtoNumber(16) val chapters: List<Chapter>,
        @ProtoNumber(104) val history: List<Visit>,
    )

    @Serializable
    private data class Chapter(
        @ProtoNumber(1) val url: String,
        @ProtoNumber(2) val name: String,
        @ProtoNumber(5) val bookmark: Boolean,
        @ProtoNumber(6) val page: Long,
    )

    @Serializable
    private data class Visit(
        @ProtoNumber(1) val path: String,
        @ProtoNumber(2) val date: Long,
        @ProtoNumber(3) val duration: Long,
    )

    private fun fixture(vararg ids: Long, path: String = "/same") =
        ProtoBuf.encodeToByteArray(
            File.serializer(),
            File(
                ids.map {
                    Title(
                        it,
                        path,
                        "Example",
                        listOf(Chapter("/c", "C", true, 8)),
                        listOf(Visit("/c", 42, 20)),
                    )
                },
                byteArrayOf(8, 1),
            ),
        )

    private fun gzip(bytes: ByteArray) =
        ByteArrayOutputStream()
            .apply { GZIPOutputStream(this).use { it.write(bytes) } }
            .toByteArray()

    @Test
    fun rawAndCompressedRetainSeparateIdentities() {
        val bytes = fixture(17, 18)
        val file = MihonReader.read(bytes.inputStream())
        assertEquals(file, MihonReader.read(gzip(bytes).inputStream()))
        assertEquals(listOf(17L, 18L), file.titles.map { it.source })
        assertEquals(1, file.settings)
        assertEquals(20L, file.titles.first().history.getValue("/c").timeRead)
        assertEquals(8, file.titles.last().chapters.single().lastPageRead)
    }

    @Test
    fun invalidInputIsRejected() {
        val bytes = fixture(17)
        for (input in
            listOf(
                byteArrayOf(),
                bytes.dropLast(1).toByteArray(),
                gzip(bytes).dropLast(2).toByteArray(),
                fixture(17, 17),
                fixture(17, path = "/a?session=discard"),
                byteArrayOf(10, 127, 0),
                bytes + byteArrayOf(24, 1),
            )) assertThrows(Exception::class.java) { MihonReader.read(input.inputStream()) }
    }

    @Test
    fun repeatedMergeKeepsLocalProgressUnlessConfirmed() {
        val incoming = MihonReader.read(fixture(17).inputStream()).titles.single().chapters.single()
        val local = incoming.copy(id = 1, lastPageRead = 2, bookmark = false)
        val merged = local.mergeProgress(incoming, Options())
        assertEquals(local.copy(bookmark = true), merged)
        assertEquals(merged, merged.mergeProgress(incoming, Options()))
        assertEquals(8, local.mergeProgress(incoming, Options(replace = true)).lastPageRead)
    }

    @Test
    fun ambiguousReleasesStayUnpairedAndRolesFollowArchive() {
        val chapter =
            MihonReader.read(fixture(17).inputStream())
                .titles
                .single()
                .chapters
                .single()
                .copy(id = 1)
        assertTrue(matches(listOf(chapter), listOf(chapter.copy(id = 2))).isEmpty())
        val full = chapter.copy(scanlator = "Group", language = "en", chapterNumber = 2f)
        assertTrue(matches(listOf(full), listOf(full.copy(id = 2), full.copy(id = 3))).isEmpty())
        assertEquals(mapOf(1L to 2L), matches(listOf(full), listOf(full.copy(id = 2))))
        val official = full.copy(scanlator = "Kodansha USA")
        assertTrue(matches(listOf(official), listOf(official.copy(id = 2))).isEmpty())
        assertTrue(matches(listOf(full), listOf(full.copy(id = 2, isUnavailable = true))).isEmpty())
        val group = TitleGroup(listOf(1, 2), cover = 2)
        assertEquals(group.copy(members = listOf(1, 2, 3)), group.migrate(1, 3, true))
        assertEquals(
            group.copy(members = listOf(3, 2), primary = 3, metadata = 3),
            group.migrate(1, 3, false),
        )
    }

    @Test
    fun fullBackupRetainsMissingOwnerWithoutSigningIdentity() {
        val backup =
            Backup(
                listOf(BackupManga(17, "/same", "Example")),
                miRetained = listOf(Retention(17, "/same", true, true)),
            )
        val decoded =
            ProtoBuf.decodeFromByteArray(
                Backup.serializer(),
                ProtoBuf.encodeToByteArray(Backup.serializer(), backup),
            )
        assertEquals(backup, decoded)
        assertTrue(decoded.miSources.isEmpty())
    }
}
