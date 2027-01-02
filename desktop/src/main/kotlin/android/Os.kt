@file:Suppress("PackageDirectoryMismatch", "UNUSED_PARAMETER", "unused")

package android.os

object Build {
    const val MANUFACTURER = "PC"
    val MODEL: String get() = System.getProperty("os.name") + " " + System.getProperty("os.version")
    val FINGERPRINT: String get() = MODEL
    val SUPPORTED_ABIS = arrayOf("x86_64")
    val SUPPORTED_64_BIT_ABIS = arrayOf("x86_64")
    val SUPPORTED_32_BIT_ABIS = emptyArray<String>()

    object VERSION {
        const val SDK_INT = 35
        val RELEASE: String get() = System.getProperty("os.version")
    }

    object VERSION_CODES {
        const val O = 26
        const val P = 28
        const val Q = 29
        const val R = 30
        const val S = 31
        const val TIRAMISU = 33
        const val UPSIDE_DOWN_CAKE = 34
    }
}

object Process {
    fun is64Bit() = true
    fun myPid(): Int = ProcessHandle.current().pid().toInt()
}

object SystemClock {
    fun uptimeMillis(): Long = System.nanoTime() / 1_000_000
    fun elapsedRealtime(): Long = uptimeMillis()
}

object Looper {
    fun getMainLooper() = this
}

class Handler(looper: Looper = Looper) {
    fun post(what: Runnable): Boolean {
        java.awt.EventQueue.invokeLater(what)
        return true
    }
}
