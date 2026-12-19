package com.kieronquinn.app.pixellaunchermods.xposed

import java.io.File
import java.security.MessageDigest

/**
 * Shared location used to hand custom icon bitmaps from the root service to the SystemUI
 * process. SystemUI can read custom icons from the published PNG files so its splash screen
 * shows the replaced icon throughout the original open animation.
 */
internal object AnimationIconSnapshot {

    const val DIRECTORY = "/data/user_de/0/com.android.systemui/files/plm_animation_icons"

    fun fileFor(component: String): File {
        return File(DIRECTORY, "${sha256(component)}.png")
    }

    private fun sha256(value: String): String {
        val digest = MessageDigest.getInstance("SHA-256")
            .digest(value.toByteArray(Charsets.UTF_8))
        val builder = StringBuilder(digest.size * 2)
        digest.forEach { byte ->
            builder.append(HEX[(byte.toInt() ushr 4) and 0xF])
            builder.append(HEX[byte.toInt() and 0xF])
        }
        return builder.toString()
    }

    private const val HEX = "0123456789abcdef"
}
