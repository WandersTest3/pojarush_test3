@file:Suppress("PackageDirectoryMismatch", "unused")

package android.database

import java.io.Closeable
import java.io.File

/** What is known of one file, as Android answers about a document: its name and its size. */
class Cursor(private val file: File, private val columns: List<String>) : Closeable {
    val count: Int get() = if (file.exists()) 1 else 0
    fun moveToFirst(): Boolean = file.exists()
    fun getColumnIndex(name: String): Int = columns.ifEmpty { listOf("_display_name", "_size") }.indexOf(name)
    fun getString(index: Int): String? = if (columns.ifEmpty { listOf("_display_name", "_size") }[index] == "_display_name") file.name else file.length().toString()
    fun getLong(index: Int): Long = file.length()
    fun isNull(index: Int) = false
    override fun close() {}
}
