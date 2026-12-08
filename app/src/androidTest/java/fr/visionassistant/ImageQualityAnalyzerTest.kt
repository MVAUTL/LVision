package fr.visionassistant

import android.graphics.Bitmap
import android.graphics.Color
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File

@RunWith(AndroidJUnit4::class)
class ImageQualityAnalyzerTest {
    @Test
    fun warnsForDarkPhotoOnly() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val photo = File.createTempFile("quality-test-", ".jpg", context.cacheDir)
        val bitmap = Bitmap.createBitmap(320, 240, Bitmap.Config.ARGB_8888)
        try {
            bitmap.eraseColor(Color.BLACK)
            photo.outputStream().use { bitmap.compress(Bitmap.CompressFormat.JPEG, 90, it) }
            assertNotNull(ImageQualityAnalyzer.localAdvice(photo))

            bitmap.eraseColor(Color.WHITE)
            photo.outputStream().use { bitmap.compress(Bitmap.CompressFormat.JPEG, 90, it) }
            assertNull(ImageQualityAnalyzer.localAdvice(photo))
        } finally {
            bitmap.recycle()
            photo.delete()
        }
    }
}
