@file:Suppress("PackageDirectoryMismatch", "UNUSED_PARAMETER", "unused")

package android.util

import com.wanderstest3.pojarush.desktop.Journal

object Log {
    fun d(tag: String, text: String, why: Throwable? = null) = Journal.write("DEBUG", tag, text, why)
    fun i(tag: String, text: String, why: Throwable? = null) = Journal.write("INFO", tag, text, why)
    fun w(tag: String, text: String, why: Throwable? = null) = Journal.write("WARN", tag, text, why)
    fun e(tag: String, text: String, why: Throwable? = null) = Journal.write("ERROR", tag, text, why)
}

object Base64 {
    const val DEFAULT = 0
    const val NO_PADDING = 1
    const val NO_WRAP = 2
    const val URL_SAFE = 8

    fun encodeToString(bytes: ByteArray, flags: Int): String {
        var encoder = if (flags and URL_SAFE != 0) java.util.Base64.getUrlEncoder() else java.util.Base64.getEncoder()
        if (flags and NO_PADDING != 0) encoder = encoder.withoutPadding()
        return encoder.encodeToString(bytes)
    }

    fun decode(text: String, flags: Int): ByteArray =
        if (flags and URL_SAFE != 0) java.util.Base64.getUrlDecoder().decode(text.trim()) else java.util.Base64.getMimeDecoder().decode(text)
}

open class LruCache<K : Any, V : Any>(private val most: Int) {
    private val kept = object : LinkedHashMap<K, V>(16, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<K, V>) = size > most
    }

    @Synchronized fun get(key: K): V? = kept[key]
    @Synchronized fun put(key: K, value: V): V? = kept.put(key, value)
    @Synchronized fun remove(key: K): V? = kept.remove(key)
    @Synchronized fun evictAll() = kept.clear()
}
