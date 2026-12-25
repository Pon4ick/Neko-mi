package org.nekomanga.mi.updates

import androidx.compose.runtime.Composable
import androidx.compose.ui.res.stringResource
import eu.kanade.tachiyomi.data.preference.PreferencesHelper
import eu.kanade.tachiyomi.data.updater.AppDownloadInstallJob
import eu.kanade.tachiyomi.data.updater.AppUpdateNotifier
import org.nekomanga.R
import org.nekomanga.presentation.screens.settings.Preference

@Composable
internal fun PreferencesHelper.updateChannelPreference() =
    Preference.PreferenceItem.ListPreference(
        pref = updateChannel(),
        title = stringResource(R.string.mi_update_channel),
        subtitle = stringResource(R.string.mi_channel_summary),
        entries =
            mapOf(
                STABLE to stringResource(R.string.mi_stable),
                PREVIEW to stringResource(R.string.mi_preview),
            ),
        onValueChanged = { channel ->
            if (channel != updateChannel().get()) {
                lastAppCheck().set(0L)
                AppDownloadInstallJob.stop(context)
                AppUpdateNotifier(context).cancel()
            }
            true
        },
    )
