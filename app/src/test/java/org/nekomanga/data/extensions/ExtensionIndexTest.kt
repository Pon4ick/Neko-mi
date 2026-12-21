package org.nekomanga.data.extensions

import java.util.zip.GZIPOutputStream
import kotlinx.serialization.encodeToByteArray
import kotlinx.serialization.protobuf.ProtoBuf
import okio.Buffer
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Test

class ExtensionIndexTest {
    @Test
    fun requiresMatchingCatalogIdentity() {
        val identity = ExtensionIdentity("org.example.test", 106002, "1.6.2", "ab".repeat(32))
        val expected =
            ExtensionIndex.read(
                    "https://example.org/index.json",
                    Buffer()
                        .writeUtf8(
                            store.replaceFirst(
                                "{",
                                "{\"signingKey\":\"${identity.signer.uppercase()}\",",
                            ),
                        ),
                )
                .single()
        assertEquals(true, identity.matches(expected))
        assertEquals(false, identity.copy(signer = "aa".repeat(32)).matches(expected))
        assertEquals(false, identity.copy(id = "org.example.other").matches(expected))
        assertEquals(false, identity.copy(code = 106001).matches(expected))
        assertEquals(false, identity.copy(version = "1.6.1").matches(expected))
    }

    private val store =
        """{"extensionList":{"extensions":[{"name":"Test","packageName":"org.example.test","resources":{"apkUrl":"https://example.org/test.apk"},"versionCode":"106002","versionName":"1.6.2","sources":[{"language":"en"},{"language":"ru"}]}]}}"""

    @Test
    fun readsInlineCatalogsInBothFormats() {
        val item =
            StoreIndex.Item(
                "Test",
                "org.example.test",
                StoreIndex.Resources("https://example.org/test.apk"),
                106002,
                "1.6.2",
                listOf(StoreIndex.Source("en"), StoreIndex.Source("ru")),
            )
        val bytes = ProtoBuf.encodeToByteArray(StoreIndex(StoreIndex.Catalog(listOf(item))))
        val compressed = Buffer()
        GZIPOutputStream(compressed.outputStream()).use { it.write(bytes) }
        val packages = ExtensionIndex.read("https://example.org/index.pb", compressed)
        assertEquals("en, ru", packages.single().language)
        assertEquals(
            packages,
            ExtensionIndex.read("https://example.org/index.json", Buffer().writeUtf8(store)),
        )
    }

    @Test
    fun resolvesRepositoryNamesWithoutUsingBranchOrFileNames() {
        for (address in
            listOf(
                "https://github.com/team/catalog/raw/repo/index.pb",
                "https://raw.githubusercontent.com/team/catalog/refs/heads/main/repo.json",
                "https://team.github.io/catalog/index.min.json",
                "https://cdn.jsdelivr.net/gh/team/catalog@main/index.json",
                "https://example.org/catalog/index.json",
            )) assertEquals("catalog", repositoryName(address))
        assertEquals("example.org", repositoryName("https://example.org/index.pb"))
    }

    @Test
    fun readsStoreBrandingAndRejectsUnsafeIconModels() {
        val catalog =
            ExtensionIndex.readCatalog(
                "https://example.org/index.json",
                Buffer()
                    .writeUtf8(
                        store
                            .replaceFirst(
                                "{",
                                """{"name":"Team","iconUrl":"https://example.org/team.png",""",
                            )
                            .replace("\"apkUrl\"", """"iconUrl":"file:///private","apkUrl""""),
                    ),
            )
        assertEquals("Team", catalog.name)
        assertEquals("https://example.org/team.png", catalog.icon)
        assertNull(catalog.packages.single().icon)
        val legacy =
            ExtensionIndex.read(
                "https://example.org/catalog/index.min.json",
                Buffer().writeUtf8("[$item]"),
            )
        assertEquals("https://example.org/catalog/icon/eu.test.en.test.png", legacy.single().icon)
    }

    @Test
    fun rejectsInsecurePackageUrl() {
        assertThrows(IllegalArgumentException::class.java) {
            ExtensionIndex.read(
                "https://example.org/index.json",
                Buffer().writeUtf8(store.replace("https:", "http:")),
            )
        }
    }

    private val item =
        """{"name":"Test","pkg":"eu.test.en.test","apk":"test.apk","lang":"en","version":"1.4.3","code":3,"sources":[{"id":"9223372036854775807"}]}"""

    @Test
    fun resolvesBothLinksToOneIndex() {
        val index = "https://example.org/repo/index.min.json"
        assertEquals(index, ExtensionIndex.canonicalUrl(" https://EXAMPLE.org:443/repo/repo.json "))
        assertEquals(index, ExtensionIndex.canonicalUrl(index))
        for (invalid in
            listOf(
                "http://example.org/repo.json",
                "https://user@example.org/repo.json",
                "$index?token=1",
                "$index#anchor",
                "$index.apk",
            )) {
            assertNull(ExtensionIndex.canonicalUrl(invalid))
        }
    }

    @Test
    fun readsLegacyPackagesWithExtraMetadata() {
        assertEquals("eu.test.en.test", ExtensionIndex.parse("[$item]").single().id)
    }

    @Test
    fun rejectsAmbiguousOrInvalidPackages() {
        for (body in
            listOf(
                "[$item,$item]",
                "[{}]",
                "not json",
                "[$item]".replace("test.apk", "../test.apk"),
            )) {
            assertThrows(IllegalArgumentException::class.java) { ExtensionIndex.parse(body) }
        }
    }
}
