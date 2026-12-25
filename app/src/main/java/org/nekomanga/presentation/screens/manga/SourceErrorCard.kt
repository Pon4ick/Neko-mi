package org.nekomanga.presentation.screens.manga

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.annotation.StringRes
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Lock
import androidx.compose.material.icons.outlined.Security
import androidx.compose.material.icons.outlined.Warning
import androidx.compose.material.icons.outlined.WifiOff
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import eu.kanade.tachiyomi.source.online.HttpSource
import eu.kanade.tachiyomi.ui.webview.WebViewActivity
import eu.kanade.tachiyomi.util.system.toast
import jp.wasabeef.gap.Gap
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import org.nekomanga.R
import org.nekomanga.data.extensions.ExtensionTitles
import org.nekomanga.presentation.components.theme.ThemeColorState
import org.nekomanga.presentation.screens.browse.SourceSettingsActivity
import org.nekomanga.presentation.theme.Size

@Composable
internal fun rememberSourceAccess(sourceId: Long): () -> Unit {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val launcher =
        rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) {
            scope.launch { ExtensionTitles.afterWebView(sourceId) }
        }
    return {
        scope.launch {
            try {
                val intent =
                    withContext(Dispatchers.IO) {
                        val source = requireNotNull(ExtensionTitles.resolve(sourceId))
                        val home =
                            (source as? HttpSource)?.getHomeUrl()?.toHttpUrlOrNull()?.takeIf {
                                it.isHttps && it.username.isEmpty() && it.password.isEmpty()
                            }
                        if (home == null) SourceSettingsActivity.intent(context, sourceId)
                        else WebViewActivity.extensionIntent(context, home.toString(), source)
                    }
                launcher.launch(intent)
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                context.toast(R.string.mi_source_error)
            }
        }
    }
}

@Composable
internal fun SourceErrorCard(
    @StringRes error: Int,
    source: String,
    theme: ThemeColorState,
    openSource: () -> Unit,
    retry: () -> Unit,
) {
    val login = error == R.string.mi_source_sign_in || error == R.string.mi_source_web_login
    val challenge = error == R.string.mi_source_challenge
    val icon =
        when {
            login || error == R.string.mi_source_restricted -> Icons.Outlined.Lock
            challenge -> Icons.Outlined.Security
            error == R.string.no_network_connection -> Icons.Outlined.WifiOff
            else -> Icons.Outlined.Warning
        }
    Surface(
        modifier = Modifier.fillMaxWidth().padding(Size.medium),
        shape = MaterialTheme.shapes.large,
        color = MaterialTheme.colorScheme.surfaceContainer,
    ) {
        Column(Modifier.padding(Size.medium), horizontalAlignment = Alignment.CenterHorizontally) {
            Icon(icon, contentDescription = null, tint = theme.primaryColor)
            Gap(Size.small)
            Text(
                if (login) stringResource(R.string.mi_source_login_prompt, source)
                else stringResource(error),
                modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite },
                style = MaterialTheme.typography.titleMedium,
                textAlign = TextAlign.Center,
            )
            Gap(Size.smedium)
            FlowRow(
                horizontalArrangement =
                    Arrangement.spacedBy(Size.small, Alignment.CenterHorizontally),
            ) {
                if (login || challenge) {
                    Button(
                        onClick = openSource,
                        colors =
                            ButtonDefaults.buttonColors(
                                containerColor = theme.containerColor,
                                contentColor = theme.onContainerColor,
                            ),
                    ) {
                        Text(
                            stringResource(
                                if (login) R.string.mi_source_login_action
                                else R.string.open_in_webview,
                            ),
                        )
                    }
                }
                TextButton(
                    onClick = retry,
                    colors = ButtonDefaults.textButtonColors(contentColor = theme.primaryColor),
                ) {
                    Text(stringResource(R.string.retry))
                }
            }
        }
    }
}
