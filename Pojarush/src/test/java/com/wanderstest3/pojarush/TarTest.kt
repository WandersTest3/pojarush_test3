package com.wanderstest3.pojarush

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.util.Base64
import java.util.zip.GZIPInputStream

/** The same small archive as Python's tarfile writes it, once with GNU's long names and once with pax's. */
class TarTest {
    private fun open(text: String) = GZIPInputStream(Base64.getDecoder().decode(text).inputStream())

    @Test fun readsEveryEntry() {
        for (archive in listOf(GNU, PAX)) {
            val tar = Tar(open(archive))
            val found = generateSequence { tar.next() }.map { e ->
                val kind = if (e.isFolder) "folder" else if (e.isSymbolicLink) "to ${e.link}" else if (e.isHardLink) "is ${e.link}" else "file ${e.size}"
                val text = ByteArrayOutputStream().also { if (e.name.endsWith(".txt")) tar.copyTo(it) }.toString("UTF-8")
                "${e.name.trimEnd('/')} $kind ${Integer.toOctalString(e.mode)} $text".trim()
            }.toList()
            assertEquals(
                listOf(
                    "./bin folder 755", "./bin/java file 1500 755", "lib/empty file 0 644",
                    "a".repeat(60) + "/" + "b".repeat(120) + "/ação.txt file 4 644 olá",
                    "bin/link to java 644", "bin/hard is ./bin/java 644", "bin/far to ../" + "c".repeat(150) + " 644",
                ),
                found,
            )
            assertNull(tar.next())
        }
    }

    @Test(expected = IOException::class) fun refusesABrokenOne() {
        val bytes = open(GNU).readBytes().also { it[3] = 'z'.code.toByte() }
        Tar(bytes.inputStream()).next()
    }

    @Test(expected = IOException::class) fun refusesOneCutShort() {
        val tar = Tar(open(GNU).readBytes().copyOf(1200).inputStream())
        while (tar.next() != null) tar.copyTo(ByteArrayOutputStream())
    }

    private companion object {
        const val GNU =
            "H4sIAAAAAAAC/+3YS07DMBQFUC/FK/D/M2VONuGUAoGQoBCqshzEoAvJxnArxMCqxE92InLPJJnf+L0bM143HSdZichbe3pG6fPMu3NSEWpJAc" +
            "9PYxgoJSvFTvnfhV2YLX/ltUny98Z5QgXyz24PAAD/znfmf9vUfPvwOL5k7n/OmB/0P2+Vwv4v0/8Yv6j67qZquvuM+Z/J/TNzLWSavzex/1XI" +
            "P7vwB7yeCQ/TYXrr2bgfCSw+/6/nf/L/p4XTmP9F9O30ilOwXsfbnzbf6v9d/5NCHu9/VN5rKZz/j/xvw3C1rPylsIZQWeJyEv1/9v6v4rJP+7" +
            "+VhF5i/+fPn/HNImE1F5v/12Egi5r/Wknr4v4v8XGu/PwDAAAAwLq8A37xHKEAKAAA"
        const val PAX =
            "H4sIAAAAAAAC/+3YTU6EMBQH8K49RU/QjwdtVyYuXXqF4mAGxZkJosHjGBcehItZiDERJ/ErLUT+v03ZsfjzXh9PyKLaSRaVCpwx4xlMzyPP1h" +
            "pi3LAE7u9a34RXsnUSY/7X/sHPlj+5LJ/k7ww5xhXyj64DAIB/5zv9v64KWd4e2sfI85/N8x/Mf85Ywv2fZv4T8uzCd+el35RNvPyP5P6eeabp" +
            "Y/5akdaMd8g/OlLED77dnvo/kMVMpO9f+ue9aLv2hMEvpIj96/4/+f/LlHXo/0ns6/4JVbBew/anrnY3bEnzX7j/h/0PxV1Lof7f8t/6ZrOs/I" +
            "OccZ1iOYn5f/b5n3L3uf4V5v8UtHV86P/jP4AQ8nKRMNzH7P9XvmGL6v8Zkbbh/k/xPa68/gEAAABgXV4BWTBVEwAoAAA="
    }
}
