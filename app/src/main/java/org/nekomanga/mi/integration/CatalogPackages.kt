package org.nekomanga.mi.integration

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.platform.LocalContext
import androidx.core.content.ContextCompat
import androidx.lifecycle.compose.LifecycleResumeEffect

internal fun Set<String>.catalogChanged(
    packageName: String?,
    action: String?,
    replacing: Boolean,
): Boolean {
    if (packageName.isNullOrBlank() || none { it.startsWith("$packageName:") }) return false
    // Android removes the old APK before announcing the replacement. Wait for the new package.
    return when (action) {
        Intent.ACTION_PACKAGE_REMOVED -> !replacing
        Intent.ACTION_PACKAGE_ADDED,
        Intent.ACTION_PACKAGE_CHANGED -> true
        else -> false
    }
}

@Composable
internal fun WatchCatalogPackages(keys: Set<String>, refresh: () -> Unit) {
    val context = LocalContext.current.applicationContext
    val currentKeys by rememberUpdatedState(keys)
    val currentRefresh by rememberUpdatedState(refresh)
    LifecycleResumeEffect(context) {
        val receiver =
            object : BroadcastReceiver() {
                override fun onReceive(context: Context, intent: Intent) {
                    if (
                        currentKeys.catalogChanged(
                            intent.data?.schemeSpecificPart,
                            intent.action,
                            intent.getBooleanExtra(Intent.EXTRA_REPLACING, false),
                        )
                    )
                        currentRefresh()
                }
            }
        val filter =
            IntentFilter().apply {
                addDataScheme("package")
                addAction(Intent.ACTION_PACKAGE_ADDED)
                addAction(Intent.ACTION_PACKAGE_REMOVED)
                addAction(Intent.ACTION_PACKAGE_CHANGED)
            }
        ContextCompat.registerReceiver(
            context,
            receiver,
            filter,
            ContextCompat.RECEIVER_NOT_EXPORTED,
        )
        onPauseOrDispose { context.unregisterReceiver(receiver) }
    }
}
