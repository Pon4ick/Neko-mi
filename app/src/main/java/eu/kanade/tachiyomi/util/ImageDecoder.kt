package eu.kanade.tachiyomi.util

import android.graphics.Bitmap
import java.io.FilterInputStream
import java.io.IOException
import java.io.InputStream
import tachiyomi.decoder.ImageDecoder as NativeDecoder

object ImageDecoder {
    fun decode(stream: InputStream): Bitmap =
        try {
            // The extension owns the stream even if the native decoder closes its input.
            val input =
                object : FilterInputStream(stream) {
                    override fun close() = Unit
                }
            val decoder = NativeDecoder.newInstance(input) ?: throw IOException("Invalid image")
            try {
                decoder.decode(sampleSize = 1) ?: throw IOException("Failed to decode image")
            } finally {
                decoder.recycle()
            }
        } catch (e: IOException) {
            throw e
        } catch (e: Exception) {
            throw IOException(e)
        }
}
