package org.nekomanga.mi.appearance

import androidx.compose.ui.text.font.FontFamily
import java.io.ByteArrayOutputStream
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertSame
import org.junit.Assert.assertThrows
import org.junit.Test
import org.nekomanga.presentation.theme.Typefaces

class InterfaceFontTest {
    @Test
    fun defaultAndMissingFileKeepNekoTypography() {
        assertSame(Typefaces.mplusRounded, InterfaceFont.Neko.family(FontFamily.Serif))
        assertSame(Typefaces.mplusRounded, InterfaceFont.Custom.family(null))
        assertSame(FontFamily.Default, InterfaceFont.System.family(FontFamily.Serif))
        val custom = Typefaces.typographyFor(InterfaceFont.Custom.family(FontFamily.Serif))
        assertEquals(
            Typefaces.appTypography.titleMedium.copy(fontFamily = FontFamily.Serif),
            custom.titleMedium,
        )
        assertEquals(
            Typefaces.appTypography.bodySmall.copy(fontFamily = FontFamily.Serif),
            custom.bodySmall,
        )
    }

    @Test
    fun copiesBothHeadersAndRejectsOversizeOrUnrelatedFiles() {
        for (header in listOf(byteArrayOf(0, 1, 0, 0), "OTTO".toByteArray())) {
            val bytes = header + ByteArray(9000)
            val output = ByteArrayOutputStream()
            copyFont(bytes.inputStream(), output, bytes.size)
            assertArrayEquals(bytes, output.toByteArray())
            assertThrows(IllegalArgumentException::class.java) {
                copyFont(bytes.inputStream(), ByteArrayOutputStream(), bytes.size - 1)
            }
        }
        assertThrows(IllegalArgumentException::class.java) {
            copyFont("not a font".byteInputStream(), ByteArrayOutputStream())
        }
    }
}
