package org.nekomanga.mi.integration

import android.content.Intent
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class CatalogPackagesTest {
    private val sources =
        setOf(
            "MangaDex",
            "org.example.reader:certificate:123",
            "org.example.reader:certificate:456",
        )

    @Test
    fun replacementRefreshesOnlyOnceAfterTheNewPackageIsAvailable() {
        assertFalse(
            sources.catalogChanged("org.example.reader", Intent.ACTION_PACKAGE_REMOVED, true),
        )
        assertTrue(sources.catalogChanged("org.example.reader", Intent.ACTION_PACKAGE_ADDED, true))
    }

    @Test
    fun removalAndDisablementAffectOnlyTheExactExtensionPackage() {
        assertTrue(
            sources.catalogChanged("org.example.reader", Intent.ACTION_PACKAGE_REMOVED, false),
        )
        assertTrue(
            sources.catalogChanged("org.example.reader", Intent.ACTION_PACKAGE_CHANGED, false),
        )
        assertFalse(sources.catalogChanged("org.example", Intent.ACTION_PACKAGE_CHANGED, false))
        assertFalse(
            setOf("MangaDex")
                .catalogChanged("org.example.reader", Intent.ACTION_PACKAGE_ADDED, true),
        )
    }
}
