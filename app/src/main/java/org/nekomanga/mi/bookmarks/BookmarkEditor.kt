package org.nekomanga.mi.bookmarks

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.widget.Toast
import androidx.compose.foundation.layout.*
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Bookmark
import androidx.compose.material.icons.filled.BookmarkBorder
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalInspectionMode
import androidx.compose.ui.res.stringResource
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import eu.kanade.tachiyomi.ui.reader.model.ReaderPage
import java.io.ByteArrayOutputStream
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.*
import org.nekomanga.R
import org.nekomanga.data.database.AppDatabase
import org.nekomanga.domain.reader.ReaderPreferences
import org.nekomanga.presentation.extensions.collectAsStateWithLifecycle as preferenceState
import org.nekomanga.presentation.theme.Size
import uy.kohesive.injekt.Injekt
import uy.kohesive.injekt.api.get

// Reader streams only reopen the chapter cache or local download, never the source.
private suspend fun ReaderPage.thumbnail(): ByteArray? =
    withContext(Dispatchers.IO) {
        val open = stream ?: return@withContext null
        try {
            val options = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            open().use { BitmapFactory.decodeStream(it, null, options) }
            if (options.outWidth <= 0 || options.outHeight <= 0) return@withContext null
            options.inJustDecodeBounds = false
            options.inSampleSize = 1
            while (maxOf(options.outHeight, options.outWidth) / options.inSampleSize > 384) options
                .inSampleSize *= 2
            val bitmap =
                open().use { BitmapFactory.decodeStream(it, null, options) }
                    ?: return@withContext null
            try {
                val bytes = ByteArrayOutputStream()
                if (bitmap.compress(Bitmap.CompressFormat.JPEG, 80, bytes)) bytes.toByteArray()
                else null
            } finally {
                bitmap.recycle()
            }
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            null
        }
    }

@Composable
internal fun pageBookmarksEnabled(): Boolean {
    if (LocalInspectionMode.current) return true
    val preference = remember { Injekt.get<ReaderPreferences>().pageBookmarks() }
    return preference.preferenceState().value
}

@Composable
internal fun ReaderBookmarkAction(pages: List<ReaderPage>) {
    val first = pages.firstOrNull() ?: return
    val owner = first.chapter.chapter.manga_id ?: return
    val url = first.chapter.chapter.url
    val dao = remember { Injekt.get<AppDatabase>().bookmarks() }
    key(owner, url, first.index, pages.size) {
        var retry by remember { mutableIntStateOf(0) }
        val notes by
            remember(retry) {
                    combine(pages.map { dao.note(owner, url, it.index) }) { it.toList() }
                        .catch { emit(emptyList()) }
                }
                .collectAsStateWithLifecycle(initialValue = null)
        val saved = notes.orEmpty().any { it != null }
        var expanded by remember { mutableStateOf(false) }
        var selected by rememberSaveable { mutableIntStateOf(-1) }
        val context = LocalContext.current
        Box {
            IconButton(
                enabled = notes != null,
                onClick = {
                    when {
                        notes.isNullOrEmpty() -> {
                            retry++
                            Toast.makeText(context, R.string.mi_page_error, Toast.LENGTH_SHORT)
                                .show()
                        }
                        pages.size > 1 -> expanded = true
                        else -> selected = 0
                    }
                },
            ) {
                Icon(
                    if (saved) Icons.Default.Bookmark else Icons.Default.BookmarkBorder,
                    stringResource(if (saved) R.string.mi_page_edit else R.string.mi_page_add),
                    tint = Color.White,
                )
            }
            DropdownMenu(expanded = expanded, onDismissRequest = { expanded = false }) {
                pages.forEachIndexed { index, page ->
                    DropdownMenuItem(
                        text = { Text(stringResource(R.string.page_, page.index + 1)) },
                        leadingIcon = {
                            Icon(
                                if (notes?.getOrNull(index) != null) Icons.Default.Bookmark
                                else Icons.Default.BookmarkBorder,
                                null,
                            )
                        },
                        onClick = {
                            expanded = false
                            selected = index
                        },
                    )
                }
            }
        }
        val page = pages.getOrNull(selected)
        if (page != null && !notes.isNullOrEmpty())
            BookmarkEditor(dao, owner, url, page.index, notes?.get(selected), page) {
                selected = -1
            }
    }
}

@Composable
internal fun BookmarkEditor(
    dao: BookmarkDao,
    owner: Long,
    url: String,
    page: Int,
    initial: String?,
    readerPage: ReaderPage? = null,
    onDismiss: () -> Unit,
) {
    var note by rememberSaveable { mutableStateOf(initial.orEmpty()) }
    var busy by remember { mutableStateOf(false) }
    var failed by remember { mutableStateOf(false) }
    val scope = rememberCoroutineScope()
    val context = LocalContext.current
    fun submit(remove: Boolean) {
        if (busy) return
        busy = true
        scope.launch {
            try {
                val message =
                    when {
                        remove -> {
                            check(dao.remove(owner, url, page) > 0)
                            R.string.mi_page_removed
                        }
                        initial != null -> {
                            check(dao.edit(owner, url, page, note.trim()) > 0)
                            R.string.mi_transfer_done
                        }
                        else -> {
                            check(
                                dao.add(
                                    PageBookmark(
                                        owner,
                                        url,
                                        page,
                                        System.currentTimeMillis(),
                                        note.trim(),
                                        readerPage?.thumbnail(),
                                    ),
                                ) != -1L,
                            )
                            R.string.mi_page_saved
                        }
                    }
                Toast.makeText(context, message, Toast.LENGTH_SHORT).show()
                onDismiss()
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                failed = true
            } finally {
                busy = false
            }
        }
    }
    AlertDialog(
        onDismissRequest = { if (!busy) onDismiss() },
        title = {
            Text(
                stringResource(
                    if (initial == null) R.string.mi_page_add else R.string.mi_page_edit,
                ),
            )
        },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(Size.small)) {
                Text(stringResource(R.string.page_, page + 1))
                OutlinedTextField(
                    value = note,
                    onValueChange = { note = it },
                    enabled = !busy,
                    label = { Text(stringResource(R.string.mi_page_note)) },
                    maxLines = 5,
                    isError = failed,
                )
                if (failed)
                    Text(
                        stringResource(R.string.mi_page_error),
                        color = MaterialTheme.colorScheme.error,
                    )
                if (initial != null)
                    TextButton(enabled = !busy, onClick = { submit(true) }) {
                        Text(
                            stringResource(R.string.delete),
                            color = MaterialTheme.colorScheme.error,
                        )
                    }
            }
        },
        confirmButton = {
            TextButton(enabled = !busy, onClick = { submit(false) }) {
                Text(stringResource(R.string.save))
            }
        },
        dismissButton = {
            TextButton(enabled = !busy, onClick = onDismiss) {
                Text(stringResource(R.string.cancel))
            }
        },
    )
}
