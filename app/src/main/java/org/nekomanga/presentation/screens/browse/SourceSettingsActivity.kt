package org.nekomanga.presentation.screens.browse

import android.content.Context
import android.content.Intent
import android.os.Bundle
import android.view.View
import android.view.ViewGroup.LayoutParams.MATCH_PARENT
import android.view.ViewGroup.LayoutParams.WRAP_CONTENT
import android.widget.LinearLayout
import android.widget.Toast
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.platform.ComposeView
import androidx.compose.ui.res.stringResource
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import androidx.fragment.app.FragmentContainerView
import androidx.lifecycle.lifecycleScope
import androidx.preference.Preference
import androidx.preference.PreferenceFragmentCompat
import androidx.preference.PreferenceScreen
import eu.kanade.tachiyomi.source.ConfigurableSource
import eu.kanade.tachiyomi.source.online.HttpSource
import eu.kanade.tachiyomi.source.preferenceKey
import eu.kanade.tachiyomi.ui.webview.WebViewActivity
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import org.nekomanga.R
import org.nekomanga.data.extensions.ExtensionIdentity
import org.nekomanga.data.extensions.ExtensionInstaller
import org.nekomanga.data.extensions.ExtensionTitles
import org.nekomanga.data.extensions.ExtensionTrust
import org.nekomanga.presentation.components.bars.TitleTopAppBar
import org.nekomanga.presentation.theme.NekoTheme

internal class SourceSettingsActivity : AppCompatActivity() {
    private val labels by lazy { SourceLabels(resources) }
    private var sourceName by mutableStateOf<String?>(null)
    private var subtitle by mutableStateOf("")

    companion object {
        fun intent(context: Context, sourceId: Long): Intent =
            Intent(context, SourceSettingsActivity::class.java).putExtra("sourceId", sourceId)

        fun open(context: Context, entry: ExtensionIdentity, sourceId: Long) {
            context.startActivity(
                Intent(context, SourceSettingsActivity::class.java)
                    .putExtra("packageKey", entry.installKey)
                    .putExtra("sourceId", sourceId),
            )
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val content = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        enableEdgeToEdge()
        val toolbar =
            ComposeView(this).apply {
                setContent {
                    NekoTheme {
                        val background = MaterialTheme.colorScheme.surface.toArgb()
                        SideEffect { content.setBackgroundColor(background) }
                        TitleTopAppBar(
                            color = MaterialTheme.colorScheme.surface,
                            onColor = MaterialTheme.colorScheme.onSurface,
                            title =
                                sourceName ?: labels(stringResource(R.string.mi_source_settings)),
                            subtitle = subtitle,
                            navigationIcon = Icons.AutoMirrored.Default.ArrowBack,
                            navigationIconLabel = stringResource(R.string.back),
                            onNavigationIconClicked = { finish() },
                            incognitoMode = false,
                            scrollBehavior = TopAppBarDefaults.pinnedScrollBehavior(),
                        )
                    }
                }
            }
        content.addView(toolbar, MATCH_PARENT, WRAP_CONTENT)
        content.addView(
            FragmentContainerView(this).apply { id = android.R.id.custom },
            MATCH_PARENT,
            MATCH_PARENT,
        )
        ViewCompat.setOnApplyWindowInsetsListener(content) { view, insets ->
            val bars =
                insets.getInsets(
                    WindowInsetsCompat.Type.systemBars() or WindowInsetsCompat.Type.displayCutout(),
                )
            view.setPadding(bars.left, 0, bars.right, bars.bottom)
            insets
        }
        setContentView(content)
        if (savedInstanceState == null) {
            supportFragmentManager
                .beginTransaction()
                .replace(android.R.id.custom, Settings())
                .commit()
        }
    }

    class Settings : PreferenceFragmentCompat() {
        private val browser =
            registerForActivityResult(ActivityResultContracts.StartActivityForResult()) {
                val id = requireActivity().intent.getLongExtra("sourceId", -1)
                lifecycleScope.launch { ExtensionTitles.afterWebView(id) }
            }

        private val labels
            get() = (requireActivity() as SourceSettingsActivity).labels

        override fun onCreateAdapter(preferenceScreen: PreferenceScreen) =
            SourcePreferences(preferenceScreen, labels)

        override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
            super.onViewCreated(view, savedInstanceState)
            setDivider(null)
        }

        override fun onCreatePreferences(savedInstanceState: Bundle?, rootKey: String?) {
            val activity = requireActivity()
            val context = activity.applicationContext
            val key = activity.intent.getStringExtra("packageKey")
            val id = activity.intent.getLongExtra("sourceId", -1)
            lifecycleScope.launch {
                try {
                    val source =
                        withContext(Dispatchers.IO) {
                            if (key == null)
                                return@withContext requireNotNull(ExtensionTitles.resolve(id))
                            val installer = ExtensionInstaller(context)
                            val entry = installer.installed().single { it.installKey == key }
                            require(ExtensionTrust(context).allows(entry))
                            installer.discover(entry).single { it.id == id }
                        }
                    val home =
                        withContext(Dispatchers.IO) {
                            (source as? HttpSource)?.getHomeUrl()?.toHttpUrlOrNull()?.takeIf {
                                it.isHttps && it.username.isEmpty() && it.password.isEmpty()
                            }
                        }
                    require(source is ConfigurableSource || home != null)
                    (activity as SourceSettingsActivity).apply {
                        sourceName = source.name
                        subtitle = labels(getString(R.string.mi_source_settings))
                    }
                    if (source is ConfigurableSource)
                        preferenceManager.sharedPreferencesName = source.preferenceKey()
                    val screen = preferenceManager.createPreferenceScreen(requireContext())
                    if (source is ConfigurableSource) source.setupPreferenceScreen(screen)
                    if (home != null)
                        screen.addPreference(
                            Preference(requireContext()).apply {
                                order = Int.MIN_VALUE
                                title = labels(getString(R.string.open_in_webview))
                                summary = home.host
                                intent =
                                    WebViewActivity.extensionIntent(
                                        requireContext(),
                                        home.toString(),
                                        source,
                                    )
                                setOnPreferenceClickListener {
                                    browser.launch(requireNotNull(it.intent))
                                    true
                                }
                            },
                        )
                    preferenceScreen = screen
                } catch (e: CancellationException) {
                    throw e
                } catch (_: Exception) {
                    failed()
                } catch (_: LinkageError) {
                    failed()
                }
            }
        }

        private fun failed() {
            Toast.makeText(
                    requireContext(),
                    labels(getString(R.string.mi_settings_failed)),
                    Toast.LENGTH_LONG,
                )
                .show()
            requireActivity().finish()
        }
    }
}
