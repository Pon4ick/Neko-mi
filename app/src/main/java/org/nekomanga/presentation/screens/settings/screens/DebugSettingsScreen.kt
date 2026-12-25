package org.nekomanga.presentation.screens.settings.screens

import android.annotation.SuppressLint
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import com.google.firebase.FirebaseApp
import com.google.firebase.analytics.FirebaseAnalytics
import com.google.firebase.crashlytics.FirebaseCrashlytics
import eu.kanade.tachiyomi.util.system.toast
import kotlinx.coroutines.flow.SharedFlow
import org.nekomanga.R
import org.nekomanga.presentation.components.UiText
import org.nekomanga.presentation.screens.settings.Preference

internal class DebugSettingsScreen(
    incognitoMode: Boolean,
    private val analyticsEnabled: () -> Boolean,
    val toastEvent: SharedFlow<UiText>,
    val unfollowAllLibraryManga: () -> Unit,
    val removeAllMangaWithStatusOnMangaDex: () -> Unit,
    val clearAllManga: () -> Unit,
    val clearAllCategories: () -> Unit,
    val clearAllTrackers: () -> Unit,
    onNavigationIconClick: (() -> Unit)?,
) : SearchableSettings(onNavigationIconClick, incognitoMode) {

    override fun getTitleRes(): Int = R.string.advanced

    @SuppressLint("BatteryLife")
    @Composable
    override fun getPreferences(): List<Preference> {
        val context = LocalContext.current

        LaunchedEffect(Unit) { toastEvent.collect { event -> context.toast(event) } }

        return listOf(
            Preference.PreferenceItem.TextPreference(
                title = stringResource(R.string.mi_crashlytics_test),
                subtitle = stringResource(R.string.mi_crashlytics_test_summary),
                onClick = {
                    val message =
                        try {
                            val crashlytics = FirebaseCrashlytics.getInstance()
                            if (crashlytics.isCrashlyticsCollectionEnabled) {
                                crashlytics.recordException(
                                    IllegalStateException("Neko-mi Crashlytics test"),
                                )
                                R.string.mi_crashlytics_queued
                            } else {
                                R.string.mi_crashlytics_disabled
                            }
                        } catch (_: IllegalStateException) {
                            R.string.mi_crashlytics_unavailable
                        }
                    context.toast(message)
                },
            ),
            Preference.PreferenceItem.TextPreference(
                title = stringResource(R.string.mi_analytics_test),
                enabled = FirebaseApp.getApps(context).isNotEmpty(),
                onClick = {
                    if (analyticsEnabled()) {
                        FirebaseAnalytics.getInstance(context).logEvent("neko_mi_test", null)
                        context.toast(R.string.mi_analytics_logged)
                    } else {
                        context.toast(R.string.mi_analytics_disabled)
                    }
                },
            ),
            Preference.PreferenceItem.TextPreference(
                title = "Unfollow all library manga",
                onClick = unfollowAllLibraryManga,
            ),
            Preference.PreferenceItem.TextPreference(
                title = "Remove all manga with status on MangaDex",
                onClick = removeAllMangaWithStatusOnMangaDex,
            ),
            Preference.PreferenceItem.TextPreference(
                title = "Clear all Manga",
                onClick = clearAllManga,
            ),
            Preference.PreferenceItem.TextPreference(
                title = "Clear all categories",
                onClick = clearAllCategories,
            ),
            Preference.PreferenceItem.TextPreference(
                title = "Clear all trackers",
                onClick = clearAllTrackers,
            ),
        )
    }
}
