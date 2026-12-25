package org.nekomanga.mi.alternatives

import eu.kanade.tachiyomi.data.preference.PreferencesHelper
import io.mockk.mockk
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.*
import org.junit.Test
import org.nekomanga.data.extensions.MiOptions
import tachiyomi.core.preference.InMemoryPreferenceStore

class AlternativeAvailabilityTest {
    private val store = InMemoryPreferenceStore()

    private fun options() = MiOptions(PreferencesHelper(mockk(), store))

    @Test
    fun existingInstallDefaultsOnAndTogglePreservesOtherSourcePreferences() {
        val existing = options()
        existing.languagesOnly.set(true)
        existing.automatic.set(false)
        existing.language.set(false)
        existing.saver.set(true)
        val before = store.getAll()
        val switch = options().alternativeSources
        assertTrue(switch.get())
        assertFalse(switch.isSet())
        switch.set(false)
        val reopened = options()
        assertFalse(reopened.alternativeSources.get())
        assertEquals(before + ("mi_alternative_sources" to false), store.getAll())
        reopened.alternativeSources.set(true)
        assertTrue(options().alternativeSources.get())
        assertEquals(before + ("mi_alternative_sources" to true), store.getAll())
    }

    @Test
    fun resetRestoresEnabledDefaultForActiveObserverAndClearsStoredOverride() = runTest {
        val observed = mutableListOf<Boolean>()
        val preference = options().alternativeSources
        backgroundScope.launch(start = CoroutineStart.UNDISPATCHED) {
            preference.changes().collect { observed.add(it) }
        }
        options().alternativeSources.set(false)
        runCurrent()
        options().reset()
        runCurrent()
        assertEquals(listOf(true, false, true), observed)
        assertFalse(preference.isSet())
        assertTrue(options().alternativeSources.get())
    }
}
