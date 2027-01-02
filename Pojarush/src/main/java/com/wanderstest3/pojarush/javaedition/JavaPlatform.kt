package com.wanderstest3.pojarush.javaedition

/** Which of Mojang's files are this system's. A phone's Java says it is Linux, and the natives are the launcher's own. */
internal object JavaPlatform {
    const val OS = "linux"
    const val OWN_NATIVES = true

    fun isVersion(expression: String) = false
}
