package org.nekomanga.presentation.screens.browse

import android.annotation.SuppressLint
import android.content.res.Resources
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.platform.ComposeView
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.toggleableState
import androidx.compose.ui.state.ToggleableState
import androidx.preference.CheckBoxPreference
import androidx.preference.DialogPreference
import androidx.preference.EditTextPreference
import androidx.preference.ListPreference
import androidx.preference.MultiSelectListPreference
import androidx.preference.Preference
import androidx.preference.PreferenceCategory
import androidx.preference.PreferenceGroup
import androidx.preference.PreferenceGroupAdapter
import androidx.preference.PreferenceScreen
import androidx.preference.PreferenceViewHolder
import androidx.preference.SwitchPreference
import androidx.preference.SwitchPreferenceCompat
import androidx.preference.TwoStatePreference
import org.nekomanga.R
import org.nekomanga.presentation.components.NekoColors
import org.nekomanga.presentation.components.listcard.ExpressiveListCard
import org.nekomanga.presentation.components.listcard.ListCardType
import org.nekomanga.presentation.screens.settings.widgets.PreferenceGroupHeader
import org.nekomanga.presentation.screens.settings.widgets.SwitchPreferenceWidget
import org.nekomanga.presentation.screens.settings.widgets.TextPreferenceWidget
import org.nekomanga.presentation.theme.NekoTheme
import org.nekomanga.presentation.theme.Size

internal class SourceLabels(resources: Resources) {
    private val translations =
        resources.getStringArray(R.array.mi_source_labels).toList().chunked(2).let { pairs ->
            when (resources.configuration.locales[0].language) {
                "ru" -> pairs.associate { it.first() to it.last() }
                "en" -> pairs.associate { it.last() to it.first() }
                else -> emptyMap()
            }
        }

    operator fun invoke(text: CharSequence): String =
        translations[text.toString()] ?: text.toString()
}

// AndroidX exposes no public row binding hook for preferences created by another APK.
// Keep this bridge isolated and check it when upgrading androidx.preference.
@SuppressLint("RestrictedApi")
internal class SourcePreferences(screen: PreferenceScreen, private val labels: SourceLabels) :
    PreferenceGroupAdapter(screen.apply { prepareRows(labels) }) {
    override fun onBindViewHolder(holder: PreferenceViewHolder, position: Int) {
        super.onBindViewHolder(holder, position)
        val row = getItem(position) ?: return
        val content =
            holder.itemView.findViewById<ComposeView>(R.id.extension_preference_content) ?: return
        holder.itemView.isClickable = false
        holder.itemView.isFocusable = false
        holder.itemView.background = null
        val title = row.title?.let(labels::invoke).orEmpty()
        val checked = (row as? TwoStatePreference)?.isChecked
        val stateSummary =
            if (row is TwoStatePreference) {
                if (row.isChecked) row.summaryOn else row.summaryOff
            } else null
        val summary = (stateSummary?.takeIf { it.isNotBlank() } ?: row.summary)?.let(labels::invoke)
        val enabled = row.isEnabled && row.isSelectable
        fun adjacent(index: Int): Boolean {
            if (index !in 0 until itemCount) return false
            val other = getItem(index) ?: return false
            return other.parent === row.parent &&
                other !is PreferenceCategory &&
                other.intent == null &&
                other.layoutResource == R.layout.extension_preference
        }
        val type =
            when {
                row.intent != null -> ListCardType.Single
                adjacent(position - 1) ->
                    if (adjacent(position + 1)) ListCardType.Center else ListCardType.Bottom
                adjacent(position + 1) -> ListCardType.Top
                else -> ListCardType.Single
            }
        content.setContent {
            NekoTheme {
                if (row is PreferenceCategory) PreferenceGroupHeader(title)
                else
                    ExpressiveListCard(
                        Modifier.padding(horizontal = Size.medium, vertical = Size.tiny / 2),
                        type,
                    ) {
                        SourceRow(title, summary, checked, enabled) {
                            holder.itemView.performClick()
                        }
                    }
            }
        }
    }
}

private fun PreferenceGroup.prepareRows(labels: SourceLabels) {
    for (index in 0 until preferenceCount) {
        val row = getPreference(index)
        if (row is PreferenceCategory) row.prepareRows(labels)
        when (row.javaClass) {
            Preference::class.java,
            PreferenceCategory::class.java,
            ListPreference::class.java,
            MultiSelectListPreference::class.java,
            EditTextPreference::class.java,
            SwitchPreference::class.java,
            SwitchPreferenceCompat::class.java,
            CheckBoxPreference::class.java -> {
                row.layoutResource = R.layout.extension_preference
                row.widgetLayoutResource = 0
                if (row is DialogPreference) row.dialogTitle?.let { row.dialogTitle = labels(it) }
                if (row is ListPreference)
                    row.entries = row.entries?.map { labels(it) }?.toTypedArray()
                if (row is MultiSelectListPreference)
                    row.entries = row.entries?.map { labels(it) }?.toTypedArray()
            }
        }
    }
}

@Composable
private fun SourceRow(
    title: String,
    summary: String?,
    checked: Boolean?,
    enabled: Boolean,
    click: () -> Unit,
) {
    val modifier = if (enabled) Modifier else Modifier.alpha(NekoColors.disabledAlphaLowContrast)
    if (checked != null && enabled) {
        SwitchPreferenceWidget(
            modifier =
                modifier.semantics {
                    role = Role.Switch
                    toggleableState = ToggleableState(checked)
                },
            title = title,
            subtitle = summary,
            checked = checked,
            onCheckedChanged = { click() },
        )
    } else {
        TextPreferenceWidget(
            modifier = modifier,
            title = title,
            subtitle = summary,
            onPreferenceClick = click.takeIf { enabled },
        )
    }
}
