package fr.visionassistant

import android.app.PendingIntent
import android.content.Intent
import androidx.annotation.RequiresApi
import androidx.appfunctions.AppFunctionAppUnknownException
import androidx.appfunctions.AppFunctionDeclaration
import androidx.appfunctions.AppFunctionService
import androidx.appfunctions.AppFunctionServiceEntryPoint
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

@RequiresApi(36)
@AppFunctionServiceEntryPoint(
    serviceName = "VisionAppFunctionService",
    appFunctionXmlFileName = "vision_app_functions"
)
abstract class BaseVisionAppFunctionService : AppFunctionService() {
    /**
     * Opens LVision's accessible camera screen to read text in front of the user.
     * The user selects the reading action in LVision to capture and upload a photo, then hears the result.
     *
     * @return The action that opens LVision's reading controls.
     */
    @AppFunctionDeclaration(isDescribedByKDoc = true)
    suspend fun openReadingCapture(): PendingIntent = withContext(Dispatchers.IO) {
        try {
            val intent = Intent(this@BaseVisionAppFunctionService, MainActivity::class.java)
                .setAction(MainActivity.ACTION_OPEN_READING_CAPTURE)
                .addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP)
            PendingIntent.getActivity(
                this@BaseVisionAppFunctionService,
                0,
                intent,
                PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_ONE_SHOT
            )
        } catch (_: RuntimeException) {
            throw AppFunctionAppUnknownException("Impossible de préparer la capture dans LVision.")
        }
    }
}
