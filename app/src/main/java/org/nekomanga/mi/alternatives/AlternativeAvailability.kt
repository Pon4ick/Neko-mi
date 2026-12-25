package org.nekomanga.mi.alternatives

import androidx.compose.runtime.Composable
import org.nekomanga.data.extensions.MiOptions
import org.nekomanga.presentation.extensions.collectAsStateWithLifecycle

internal val alternativeSourcesPreference by lazy { MiOptions().alternativeSources }

@Composable
internal fun alternativeSourcesEnabled(): Boolean =
    alternativeSourcesPreference.collectAsStateWithLifecycle().value
