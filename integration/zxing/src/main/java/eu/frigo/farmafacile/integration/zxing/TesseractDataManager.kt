package eu.frigo.farmafacile.integration.zxing

import android.content.Context
import dagger.hilt.android.qualifiers.ApplicationContext
import java.io.File
import java.io.FileOutputStream
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Ensures the bundled FOSS Apache-2.0 Tesseract `eng.traineddata` asset is extracted
 * to internal app storage (`filesDir/tessdata/eng.traineddata`) before initializing [TessBaseAPI].
 * Completely offline — performs zero network calls.
 */
@Singleton
class TesseractDataManager @Inject constructor(
    @ApplicationContext private val context: Context
) {
    private val lock = Any()

    @Volatile
    private var preparedDataPath: String? = null

    fun ensureDataPath(): String {
        preparedDataPath?.let { return it }
        synchronized(lock) {
            preparedDataPath?.let { return it }
            val baseDir = File(context.filesDir, "tesseract")
            val tessDataDir = File(baseDir, "tessdata")
            if (!tessDataDir.exists()) {
                tessDataDir.mkdirs()
            }
            val targetFile = File(tessDataDir, TRAINED_DATA_FILE)
            if (!targetFile.exists() || targetFile.length() < MIN_EXPECTED_SIZE_BYTES) {
                val tempFile = File(tessDataDir, "$TRAINED_DATA_FILE.part")
                context.assets.open("tessdata/$TRAINED_DATA_FILE").use { input ->
                    FileOutputStream(tempFile).use { output ->
                        input.copyTo(output)
                    }
                }
                if (targetFile.exists()) {
                    targetFile.delete()
                }
                check(tempFile.renameTo(targetFile)) {
                    "Failed to install bundled Tesseract traineddata"
                }
            }
            val resolved = baseDir.absolutePath
            preparedDataPath = resolved
            return resolved
        }
    }

    companion object {
        const val LANGUAGE = "eng"
        private const val TRAINED_DATA_FILE = "eng.traineddata"
        private const val MIN_EXPECTED_SIZE_BYTES = 100_000L
    }
}
