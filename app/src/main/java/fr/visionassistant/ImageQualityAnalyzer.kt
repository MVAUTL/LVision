package fr.visionassistant

import android.graphics.BitmapFactory
import android.graphics.Color
import java.io.File

internal object ImageQualityAnalyzer {
    fun localAdvice(photo: File): String? {
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeFile(photo.path, bounds)
        if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return null
        var sample = 1
        while (maxOf(bounds.outWidth, bounds.outHeight) / sample > 160) sample *= 2
        val options = BitmapFactory.Options().apply { inSampleSize = sample }
        val bitmap = BitmapFactory.decodeFile(photo.path, options) ?: return null
        try {
            var dark = 0
            var count = 0
            for (y in 0 until bitmap.height step 2) {
                for (x in 0 until bitmap.width step 2) {
                    val pixel = bitmap.getPixel(x, y)
                    val luma = (2126 * Color.red(pixel) + 7152 * Color.green(pixel) +
                        722 * Color.blue(pixel)) / 10_000
                    if (luma < 45) dark++
                    count++
                }
            }
            return if (dark.toDouble() / count >= 0.9) "Il manque de lumière." else null
        } finally {
            bitmap.recycle()
        }
    }
}
