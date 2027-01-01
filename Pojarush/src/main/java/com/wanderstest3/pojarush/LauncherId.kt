package com.wanderstest3.pojarush

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.widget.Toast
import java.io.File
import java.security.MessageDigest
import java.security.SecureRandom

object LauncherId {
    private const val PREFS = "pojarush_identity"
    private const val KEY = "launcher_id"
    private const val BACKUP = ".launcher-id"
    private const val OWNED = "google"
    private const val ALPHABET = "0123456789ABCDEFGHJKMNPQRSTVWXYZ"
    private val FORMAT = Regex("^PJ-[0-9A-HJKMNP-TV-Z]{4}-[0-9A-HJKMNP-TV-Z]{4}-[0-9A-HJKMNP-TV-Z]{4}-[0-9A-HJKMNP-TV-Z]{4}$")

    @Volatile private var cached: String? = null

    fun get(context: Context): String {
        cached?.let { return it }
        synchronized(this) {
            cached?.let { return it }
            val prefs = context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            val id = prefs.getString(KEY, null)?.takeIf(FORMAT::matches)
                ?: readBackup()
                ?: generate()
            if (prefs.getString(KEY, null) != id) prefs.edit().putString(KEY, id).commit()
            // With a Google account to bring it back, it is in no file that others can read.
            if (prefs.getBoolean(OWNED, false)) removeBackup() else writeBackup(id)
            cached = id
            return id
        }
    }

    /** Takes [id], which a Google account keeps (GoogleAccount). */
    fun adopt(context: Context, id: String) {
        require(FORMAT.matches(id))
        synchronized(this) {
            context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().putString(KEY, id).putBoolean(OWNED, true).commit()
            removeBackup()
            cached = id
        }
    }

    fun normalize(raw: String): String = raw.uppercase()
        .map { c ->
            when (c) {
                'O' -> '0'
                'I', 'L' -> '1'
                else -> c
            }
        }
        .filter { it in '0'..'9' || it in 'A'..'Z' }
        .joinToString("")

    fun hash(id: String): String =
        MessageDigest.getInstance("SHA-256").digest(normalize(id).toByteArray()).joinToString("") { "%02x".format(it) }

    fun copy(context: Context) {
        val clipboard = context.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager ?: return
        clipboard.setPrimaryClip(ClipData.newPlainText("Pojarush ID", get(context)))
        Toast.makeText(context, R.string.launcher_id_copied, Toast.LENGTH_SHORT).show()
    }

    private fun generate(): String {
        val random = SecureRandom()
        val body = CharArray(16) { ALPHABET[random.nextInt(ALPHABET.length)] }
        return "PJ-" + body.toList().chunked(4).joinToString("-") { it.joinToString("") }
    }

    private fun backupFile(): File? = runCatching { File(Paths.publicRoot, BACKUP) }.getOrNull()

    private fun readBackup(): String? = runCatching {
        backupFile()?.takeIf { it.isFile }?.readText()?.trim()?.takeIf(FORMAT::matches)
    }.getOrNull()

    private fun removeBackup() {
        runCatching { backupFile()?.delete() }
    }

    private fun writeBackup(id: String) {
        runCatching {
            val file = backupFile() ?: return
            if (!file.isFile || file.readText().trim() != id) file.writeText(id)
        }
    }
}
