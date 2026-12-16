package cz.jan.ytsaver.library

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.os.Build
import androidx.core.content.ContextCompat

/**
 * Runtime permissions for reading the library (and posting notifications). Files saved by this
 * install are readable without them; they matter for files from an earlier install.
 *
 * On Android 14+ the user may allow only selected photos and videos: then
 * READ_MEDIA_VISUAL_USER_SELECTED is granted instead of READ_MEDIA_VIDEO. That is a valid
 * answer, not a missing permission, and asking again on every launch would nag.
 */
object MediaAccess {

    /** Permissions to ask for at launch; empty when everything was granted or answered. */
    fun missingAtLaunch(context: Context): Array<String> {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) {
            return arrayOf(Manifest.permission.READ_EXTERNAL_STORAGE).filterNot { granted(context, it) }.toTypedArray()
        }
        val missing = mutableListOf<String>()
        if (!granted(context, Manifest.permission.POST_NOTIFICATIONS)) missing += Manifest.permission.POST_NOTIFICATIONS
        if (!granted(context, Manifest.permission.READ_MEDIA_AUDIO)) missing += Manifest.permission.READ_MEDIA_AUDIO
        if (!granted(context, Manifest.permission.READ_MEDIA_VIDEO) && !isPartialVideo(context)) {
            missing += videoPermissions()
        }
        return missing.toTypedArray()
    }

    /** True when the user allowed only some videos (Android 14+). */
    fun isPartialVideo(context: Context): Boolean =
        Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE &&
            !granted(context, Manifest.permission.READ_MEDIA_VIDEO) &&
            granted(context, Manifest.permission.READ_MEDIA_VISUAL_USER_SELECTED)

    /** Asking again with these lets the user pick more videos or allow all. */
    fun videoPermissions(): Array<String> =
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            arrayOf(Manifest.permission.READ_MEDIA_VIDEO, Manifest.permission.READ_MEDIA_VISUAL_USER_SELECTED)
        } else {
            arrayOf(Manifest.permission.READ_MEDIA_VIDEO)
        }

    private fun granted(context: Context, permission: String) =
        ContextCompat.checkSelfPermission(context, permission) == PackageManager.PERMISSION_GRANTED
}
