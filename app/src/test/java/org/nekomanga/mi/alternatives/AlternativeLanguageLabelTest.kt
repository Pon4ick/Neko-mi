package org.nekomanga.mi.alternatives

import android.content.res.Resources
import android.os.Trace
import androidx.compose.runtime.Applier
import androidx.compose.runtime.Composition
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.Recomposer
import androidx.compose.ui.platform.LocalResources
import io.mockk.*
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Test
import org.nekomanga.R

class AlternativeLanguageLabelTest {
    @Test
    fun labelsSortLanguageCodesAndUseLocalizedFallbackWhenLanguagesAreUnknown() = runTest {
        val source = AlternativeSource("source", "Source", linkedSetOf("ru", "pt-br", "en"), null)
        val resources = mockk<Resources>()
        every { resources.getString(R.string.mi_multi_language) } returns "Several languages"
        val applier = mockk<Applier<Unit>>(relaxed = true)
        val recomposer = Recomposer(coroutineContext)
        val composition = Composition(applier, recomposer)
        var labels = emptyList<String>()
        mockkStatic(Trace::class) {
            every { Trace.beginSection(any()) } just Runs
            every { Trace.endSection() } just Runs
            try {
                composition.setContent {
                    CompositionLocalProvider(LocalResources provides resources) {
                        labels =
                            listOf(
                                source.languageLabel(),
                                source.copy(languages = emptySet()).languageLabel(),
                            )
                    }
                }
                assertEquals(listOf("EN, PT-BR, RU", "Several languages"), labels)
            } finally {
                composition.dispose()
                recomposer.cancel()
            }
        }
    }
}
