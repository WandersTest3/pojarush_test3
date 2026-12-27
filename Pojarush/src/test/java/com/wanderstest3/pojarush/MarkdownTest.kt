package com.wanderstest3.pojarush

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class MarkdownTest {
    private fun html(text: String) = Markdown.body(text).trim()

    @Test
    fun headingsParagraphsAndEmphasis() {
        assertEquals("<h2>Sodium <b>fast</b></h2>\n<p>A <i>new</i> <s>old</s> <code>a*b*c</code></p>", html("## Sodium **fast** ##\n\nA *new* ~~old~~ `a*b*c`"))
        assertEquals("<h1>Title</h1>\n<p>text</p>", html("Title\n=====\ntext"))
    }

    @Test
    fun linksAndPictures() {
        assertEquals("<p><a href=\"https://a.b/c_d_e\">my <b>mod</b></a></p>", html("[my **mod**](https://a.b/c_d_e)"))
        assertEquals("<p><a href=\"https://x.y\"><img alt=\"logo\" src=\"https://x.y/i.png\"></a></p>", html("[![logo](https://x.y/i.png)](https://x.y)"))
        assertEquals("<p>see <a href=\"https://x.y/z\">https://x.y/z</a>.</p>", html("see https://x.y/z."))
    }

    @Test
    fun listsInsideLists() {
        assertEquals("<ul><li>a<ul><li>b</li></ul>\n</li><li>c</li></ul>", html("- a\n  - b\n- c"))
        assertEquals("<ol><li>one</li><li>two</li></ol>", html("1. one\n2. two"))
    }

    @Test
    fun codeTablesAndHtml() {
        assertEquals("<pre><code>&lt;b&gt; **x**\n</code></pre>", html("```java\n<b> **x**\n```"))
        assertTrue("<th>A</th><th>B</th>" in html("| A | B |\n|---|:-:|\n| 1 | 2 |"))
        assertEquals("<center><img src=\"https://a.b/c.png\"></center>", html("<center><img src=\"https://a.b/c.png\"></center>"))
    }

    @Test
    fun backticksInsideALineAreNoBlock() {
        assertEquals("<p><code>text</code><br></p>\n<h3>Title</h3>\n<p><img alt=\"\" src=\"https://a.b/c.png\"></p>", html("```text```<br>\n\n### Title\n\n![](https://a.b/c.png)"))
        assertEquals("<pre><code>```\n# a\n```\n</code></pre>\n<h1>b</h1>", html("````md\n```\n# a\n```\n````\n# b"))
    }

    @Test
    fun picturesOpenByThemselves() {
        val page = Markdown.touchable(html("![a](https://a.b/c.png?x=1&y=2)\n\n[![b](https://a.b/d.png)](https://x.y)\n\n<img width=\"40\" src=\"https://a.b/e.gif\">\n\n<details><summary><img src=\"https://a.b/f.png\"></summary>f</details>"))
        assertEquals(listOf("https://a.b/c.png?x=1&y=2", "https://a.b/e.gif"), Markdown.pictures(page))
        assertTrue("<a href=\"https://x.y\"><img alt=\"b\" src=\"https://a.b/d.png\"></a>" in page)
    }

    @Test
    fun oddTextEnds() {
        for (text in listOf("*", "- ", "> ", "```", "|", "[a](", "**a", "1.", "# ", "\n\n\n", "- a\n\n\n  b\n    - c\n- d")) assertFalse('\u0001' in html(text))
    }

    @Test
    fun aRealPageIsQuick() {
        val text = (1..400).joinToString("\n") { "- **Item $it** with [a link](https://x.y/$it), `code` and _more_ text * loose _ marks" }
        val start = System.nanoTime()
        html(text)
        assertTrue((System.nanoTime() - start) / 1e6 < 5000)
    }
}
