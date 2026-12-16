package me.pipi.easyshare.utils

import android.os.Build
import androidx.annotation.RequiresApi
import dalvik.system.ZipPathValidator.Callback
import java.util.zip.ZipException

@RequiresApi(Build.VERSION_CODES.UPSIDE_DOWN_CAKE)
object ZipPathValidatorCallback : Callback {
    // The platform callback is process-wide. Only relax it on the thread reading
    // a legacy transfer header, never for other ZIP readers in the app.
    private val legacyHeader = ThreadLocal<Boolean>()

    fun <T> readLegacyHeader(read: () -> T): T {
        legacyHeader.set(true)
        return try {
            read()
        } finally {
            legacyHeader.remove()
        }
    }

    override fun onZipEntryAccess(path: String) {
        try {
            ArchiveEntryNames.validate(path, allowRootPrefix = legacyHeader.get() == true)
        } catch (error: IllegalArgumentException) {
            throw ZipException(error.message ?: "Invalid archive entry name").apply {
                initCause(error)
            }
        }
    }
}
