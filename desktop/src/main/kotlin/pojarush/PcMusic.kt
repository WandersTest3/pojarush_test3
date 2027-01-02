package com.wanderstest3.pojarush.music

import android.content.Context
import android.net.Uri

/** The music player is the phone's: a PC has its own. */
object MusicLibrary {
    fun add(context: Context, uri: Uri): String = throw java.io.IOException(uri.file().name)
}
