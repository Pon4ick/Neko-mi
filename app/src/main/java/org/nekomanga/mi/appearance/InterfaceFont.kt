package org.nekomanga.mi.appearance

import android.content.Context
import android.graphics.Typeface
import android.net.Uri
import androidx.compose.material3.Typography
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalInspectionMode
import androidx.compose.ui.text.font.FontFamily
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import eu.kanade.tachiyomi.data.preference.PreferencesHelper
import java.io.DataInputStream
import java.io.File
import java.io.InputStream
import java.io.OutputStream
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import org.nekomanga.R
import org.nekomanga.presentation.extensions.collectAsStateWithLifecycle
import org.nekomanga.presentation.theme.Typefaces
import uy.kohesive.injekt.Injekt
import uy.kohesive.injekt.api.get

internal enum class InterfaceFont(val label: Int) {
    Neko(R.string.mi_font_default),
    System(R.string.mi_font_system),
    Custom(R.string.mi_font_custom);

    fun family(custom: FontFamily?) =
        when (this) {
            Neko -> Typefaces.mplusRounded
            System -> FontFamily.Default
            Custom -> custom ?: Typefaces.mplusRounded
        }
}

@Composable
internal fun interfaceTypography(): Typography {
    if (LocalInspectionMode.current) return Typefaces.appTypography
    val mode by FontStore.mode.collectAsStateWithLifecycle()
    val custom =
        if (mode == InterfaceFont.Custom.name) {
            val context = LocalContext.current
            LaunchedEffect(context) { FontStore.load(context) }
            FontStore.saved.collectAsStateWithLifecycle().value?.family
        } else null
    val family =
        (InterfaceFont.entries.find { it.name == mode } ?: InterfaceFont.Neko).family(custom)
    return remember(family) {
        if (family == Typefaces.mplusRounded) Typefaces.appTypography
        else Typefaces.typographyFor(family)
    }
}

internal data class FontFile(val file: File, val family: FontFamily?)

internal object FontStore {
    val mode by lazy {
        Injekt.get<PreferencesHelper>()
            .preferenceStore
            .getString("mi_interface_font", InterfaceFont.Neko.name)
    }
    val saved = MutableStateFlow<FontFile?>(null)
    private val lock = Mutex()

    private fun target(context: Context) = File(context.filesDir, "interface-font")

    private fun decode(file: File) = Typeface.Builder(file).build()?.let { FontFamily(it) }

    suspend fun load(context: Context) =
        withContext(Dispatchers.IO) {
            lock.withLock {
                val file = target(context)
                if (saved.value == null && file.isFile) {
                    val family =
                        try {
                            decode(file)
                        } catch (_: RuntimeException) {
                            null
                        }
                    saved.value = FontFile(file, family)
                }
                if (saved.value?.family == null && mode.get() == InterfaceFont.Custom.name)
                    mode.set(InterfaceFont.Neko.name)
            }
        }

    suspend fun preview(context: Context, uri: Uri, ready: (FontFile) -> Unit) {
        var temp: File? = null
        try {
            val candidate =
                withContext(Dispatchers.IO) {
                    val file = File.createTempFile("font-", ".tmp", context.cacheDir)
                    temp = file
                    checkNotNull(context.contentResolver.openInputStream(uri)).use { input ->
                        file.outputStream().use { output -> copyFont(input, output) }
                    }
                    FontFile(file, checkNotNull(decode(file)))
                }
            ready(candidate)
            awaitCancellation()
        } finally {
            withContext(NonCancellable + Dispatchers.IO) { temp?.delete() }
        }
    }

    suspend fun apply(
        context: Context,
        selection: InterfaceFont,
        candidate: FontFile?,
        remove: Boolean,
    ) =
        withContext(Dispatchers.IO) {
            lock.withLock {
                val file = target(context)
                if (selection == InterfaceFont.Custom && candidate != null) {
                    check(candidate.file.renameTo(file))
                    saved.value = candidate.copy(file = file)
                } else if (remove) {
                    check(!file.exists() || file.delete())
                    saved.value = null
                }
                check(selection != InterfaceFont.Custom || saved.value?.family != null)
                mode.set(selection.name)
            }
        }
}

internal fun copyFont(input: InputStream, output: OutputStream, limit: Int = 32 * 1024 * 1024) {
    val header = ByteArray(4)
    DataInputStream(input).readFully(header)
    require(
        header.contentEquals(byteArrayOf(0, 1, 0, 0)) ||
            header.contentEquals("OTTO".toByteArray()) ||
            header.contentEquals("true".toByteArray()),
    )
    output.write(header)
    val buffer = ByteArray(DEFAULT_BUFFER_SIZE)
    var remaining = limit - header.size
    while (true) {
        val count = input.read(buffer)
        if (count < 0) break
        require(count <= remaining)
        output.write(buffer, 0, count)
        remaining -= count
    }
}
