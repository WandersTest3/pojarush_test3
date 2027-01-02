@file:Suppress("PackageDirectoryMismatch", "UNUSED_PARAMETER", "unused")

package android.net

import java.io.File
import java.net.URI
import java.net.URLDecoder
import java.net.URLEncoder

class Uri private constructor(private val text: String) {
    private val parsed by lazy { runCatching { URI(text) }.getOrNull() }
    val scheme: String? get() = parsed?.scheme
    val host: String? get() = parsed?.host
    val path: String? get() = parsed?.path
    val query: String? get() = parsed?.query
    val lastPathSegment: String? get() = path?.trimEnd('/')?.substringAfterLast('/')
    val pathSegments: List<String> get() = path.orEmpty().split('/').filter { it.isNotEmpty() }
    fun file(): File = if (scheme == "file") File(parsed!!) else File(text)
    fun getQueryParameter(name: String): String? = parsed?.rawQuery.orEmpty().split('&').firstOrNull { it.substringBefore('=') == name }?.let { URLDecoder.decode(it.substringAfter('=', ""), "UTF-8") }
    fun buildUpon() = Builder(text)
    override fun toString() = text
    override fun equals(other: Any?) = other is Uri && other.text == text
    override fun hashCode() = text.hashCode()

    class Builder(private var text: String) {
        fun appendQueryParameter(name: String, value: String) = apply { text += (if ('?' in text) "&" else "?") + encode(name) + "=" + encode(value) }
        fun build() = Uri(text)
    }

    companion object {
        fun parse(text: String) = Uri(text)
        fun fromFile(file: File) = Uri(file.toURI().toString())
        fun encode(text: String?): String = URLEncoder.encode(text.orEmpty(), "UTF-8").replace("+", "%20")
    }
}
