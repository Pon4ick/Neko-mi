package org.nekomanga.presentation.components

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import org.nekomanga.R
import org.nekomanga.presentation.theme.Size

@Composable
internal fun SearchableFilterGroup(
    title: String,
    active: Boolean,
    searchable: Boolean = true,
    content: @Composable (String) -> Unit,
) {
    var expanded by rememberSaveable { mutableStateOf(false) }
    Column(Modifier.fillMaxWidth()) {
        ExpandableRow(
            isExpanded = expanded,
            disabled = false,
            onClick = { expanded = !expanded },
            textColor =
                if (active) MaterialTheme.colorScheme.primary
                else MaterialTheme.colorScheme.onSurface,
            rowText = title,
        )
        AnimatedVisibility(expanded) {
            Column(Modifier.fillMaxWidth().padding(horizontal = Size.small)) {
                var query by rememberSaveable { mutableStateOf("") }
                if (searchable) FilterSearchField(query) { query = it }
                content(query.trim())
            }
        }
    }
}

@Composable
internal fun FilterSearchField(query: String, update: (String) -> Unit) {
    OutlinedTextField(
        query,
        update,
        Modifier.fillMaxWidth(),
        singleLine = true,
        label = { Text(stringResource(R.string.search)) },
    )
}
