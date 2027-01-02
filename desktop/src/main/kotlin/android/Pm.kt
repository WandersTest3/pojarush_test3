@file:Suppress("PackageDirectoryMismatch", "UNUSED_PARAMETER", "unused")

package android.content.pm

import com.wanderstest3.pojarush.BuildConfig
import com.wanderstest3.pojarush.desktop.Places

object PackageManager {
    class PackageInfo(val versionName: String?, val lastUpdateTime: Long)

    fun getPackageInfo(name: String, flags: Int) = PackageInfo(BuildConfig.VERSION_NAME, Places.program.lastModified())
}

object ApplicationInfo {
    val nativeLibraryDir: String get() = Places.games.path
}
