// Adapted from Mihon source-api SChapterImpl (Apache-2.0).
package org.nekomanga.mi.compatibility

import java.math.RoundingMode

internal fun legacyChapterNumber(text: String?): Float {
    val last = text?.lastOrNull() ?: return -1f
    val base = if (last.isLetter()) text.dropLast(1) else text
    val value = base.toFloatOrNull()?.takeIf { it.isFinite() } ?: return -1f
    return if (last in 'a'..'i' && '.' !in base) value + (last - 'a' + 1) / 10f else value
}

internal fun sourceChapterNumber(value: Float): String =
    if (value.isFinite() && (value > -1f || value == -2f)) {
        value
            .toBigDecimal()
            .setScale(3, RoundingMode.HALF_EVEN)
            .stripTrailingZeros()
            .toPlainString()
    } else "nan"
