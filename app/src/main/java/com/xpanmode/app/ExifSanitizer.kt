package com.xpanmode.app

import android.os.Build
import androidx.exifinterface.media.ExifInterface

/**
 * Consistent EXIF metadata normalization helper (adapted from AGC's ExifSanitizer).
 */
object ExifSanitizer {
    fun sanitize(exif: ExifInterface, softwareLabel: String? = null) {
        val make = Build.MANUFACTURER?.takeIf { it.isNotBlank() } ?: "Android"
        val model = DeviceMarketName.overrideFor(Build.MODEL)
            ?: Build.MODEL?.takeIf { it.isNotBlank() }
            ?: make
        if (exif.getAttribute(ExifInterface.TAG_MAKE).isNullOrBlank()) {
            exif.setAttribute(ExifInterface.TAG_MAKE, make)
        }
        if (exif.getAttribute(ExifInterface.TAG_MODEL).isNullOrBlank()) {
            exif.setAttribute(ExifInterface.TAG_MODEL, model)
        }
        if (!softwareLabel.isNullOrBlank()) {
            exif.setAttribute(ExifInterface.TAG_SOFTWARE, softwareLabel)
        } else if (exif.getAttribute(ExifInterface.TAG_SOFTWARE).isNullOrBlank()) {
            exif.setAttribute(ExifInterface.TAG_SOFTWARE, "Hassle Kam ${WhatsNew.VERSION}")
        }
    }
}
