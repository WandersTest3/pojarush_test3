@file:Suppress("PackageDirectoryMismatch", "UNUSED_PARAMETER", "unused")

package android.text.format

import com.wanderstest3.pojarush.desktop.Texts
import java.text.DateFormat
import java.util.Date

object DateUtils {
    const val MINUTE_IN_MILLIS = 60_000L
    const val FORMAT_ABBREV_RELATIVE = 1
    const val FORMAT_SHOW_DATE = 16
    const val FORMAT_SHOW_TIME = 1
    fun getRelativeTimeSpanString(time: Long, now: Long, least: Long, flags: Int = 0): CharSequence = DateFormat.getDateTimeInstance(DateFormat.SHORT, DateFormat.SHORT, Texts.locale).format(Date(time))
    fun formatDateTime(context: android.content.Context, time: Long, flags: Int): String = getRelativeTimeSpanString(time, 0, 0).toString()
}
