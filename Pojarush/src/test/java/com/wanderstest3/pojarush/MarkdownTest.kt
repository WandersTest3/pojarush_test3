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
        assertEquals("<table><tr><th>A</th><th align=\"center\">B</th></tr><tr><td>1</td><td align=\"center\">a|b</td></tr></table>", html("| A | B |\n|---|:-:|\n| 1 | a\\|b |"))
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
    fun linesThatEndWhereTheAuthorSays() {
        assertEquals("<p>This pack<br>\nFaithful<br>\nFresh\nAnimations</p>", html("This pack\\\nFaithful  \nFresh\nAnimations"))
    }

    @Test
    fun linksByName() {
        assertEquals(
            "<p>Get <a href=\"https://a.b\">Mod Menu</a>, <a href=\"https://c.d\"><img alt=\"Fabric\" src=\"https://e.f/i.png\"></a> or [nothing].</p>",
            html("Get [Mod Menu], [![Fabric]][site] or [nothing].\n\n[mod  menu]: https://a.b\n[site]: <https://c.d> \"The site\"\n[fabric]: https://e.f/i.png"),
        )
        assertEquals("<p><a href=\"https://a.b/c_(d)\">[EMF] Models</a></p>", html("[[EMF] Models](https://a.b/c_(d))"))
        assertEquals("<pre><code>[a]: https://a.b\n</code></pre>\n<p>[a]</p>", html("```\n[a]: https://a.b\n```\n[a]"))
    }

    @Test
    fun marksThatAreNoEmphasis() {
        assertEquals("<p>max_chunk_claims, 2 * 3 * 4 and <b>a</b>*</p>", html("max_chunk_claims, 2 * 3 * 4 and **a***"))
        assertEquals("<p><i><b>a</b></i> <i>b<b>c</b></i></p>", html("***a*** *b**c***"))
    }

    @Test
    fun quotesAndLooseLists() {
        assertEquals("<blockquote><p>a\nb</p>\n<ul><li>c</li></ul>\n</blockquote>\n<p>d</p>", html("> a\nb\n> - c\n\nd"))
        assertEquals("<ul><li><p>a</p>\n<pre><code>b\n</code></pre>\n</li><li><p>c</p>\n</li></ul>", html("- a\n\n  ```\n  b\n  ```\n\n- c"))
        assertEquals("<ol start=\"3\"><li>☑ done</li><li>☐ to do</li></ol>", html("3. [x] done\n4. [ ] to do"))
    }

    @Test
    fun oddTextEnds() {
        for (text in listOf("*", "- ", "> ", "```", "|", "[a](", "**a", "1.", "# ", "\n\n\n", "- a\n\n\n  b\n    - c\n- d", "\\", "`", "![", "[a][", "[a](<", "~~", "<", "&", "    ", "* * a")) assertFalse('\u0000' in html(text))
    }

    @Test
    fun aRealPageIsQuick() {
        val text = (1..400).joinToString("\n") { "- **Item $it** with [a link](https://x.y/$it), `code` and _more_ text * loose _ marks" }
        val start = System.nanoTime()
        html(text)
        assertTrue((System.nanoTime() - start) / 1e6 < 5000)
    }
}
