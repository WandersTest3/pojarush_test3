package com.wanderstest3.pojarush

/** The markdown of the catalogs' descriptions as a page: headings, lists, tables, code, links, pictures
 * and the HTML that authors mix in. Scripts never run where it is shown. */
object Markdown {
    private val HEADING = Regex("^ {0,3}(#{1,6})\\s*(.+?)\\s*#*\\s*$")
    private val RULE = Regex("^ {0,3}([-*_])( *\\1){2,} *$")
    private val ITEM = Regex("^(\\s*)([-*+]|\\d{1,3}[.)])\\s+(.*)$")
    /** Three marks or more; after backticks there can be no other, or it is code inside a line. */
    private val FENCE = Regex("^ {0,3}(`{3,}(?=[^`]*$)|~{3,}).*$")
    private val TABLE = Regex("^\\s*\\|?\\s*:?-+:?\\s*(\\|\\s*:?-+:?\\s*)*\\|?\\s*$")
    private val TAG = Regex("^\\s*</?(p|div|center|h[1-6]|table|thead|tbody|tr|td|th|ul|ol|li|details|summary|img|a|br|hr|blockquote|pre|iframe|picture|source|span|b|i|sub|sup|font|video|!--)\\b.*", RegexOption.IGNORE_CASE)

    fun body(text: String): String {
        val lines = text.replace("\r\n", "\n").split('\n')
        val out = StringBuilder()
        val paragraph = ArrayList<String>()
        fun flush() {
            if (paragraph.isEmpty()) return
            val html = paragraph.any { TAG.matches(it) }
            out.append(if (html) "" else "<p>").append(inline(paragraph.joinToString("\n") { if (it.endsWith("  ")) it.trimEnd() + "<br>" else it })).append(if (html) "\n" else "</p>\n")
            paragraph.clear()
        }
        var i = 0
        while (i < lines.size) {
            val line = lines[i]
            val heading = HEADING.find(line)
            val fence = FENCE.find(line)?.groupValues?.get(1)
            when {
                fence != null -> {
                    flush()
                    out.append("<pre><code>")
                    i++
                    // It ends at a line with nothing but as many of the same.
                    while (i < lines.size && !lines[i].trim().let { end -> end.length >= fence.length && end.all { it == fence[0] } }) out.append(escape(lines[i++])).append('\n')
                    out.append("</code></pre>\n")
                }
                line.isBlank() -> flush()
                heading != null -> {
                    flush()
                    val size = heading.groupValues[1].length
                    out.append("<h$size>").append(inline(heading.groupValues[2])).append("</h$size>\n")
                }
                paragraph.isNotEmpty() && Regex("^ {0,3}=+ *$").matches(line) || paragraph.size == 1 && Regex("^ {0,3}-{2,} *$").matches(line) -> {
                    val size = if ('=' in line) 1 else 2
                    val title = paragraph.joinToString(" ")
                    paragraph.clear()
                    out.append("<h$size>").append(inline(title)).append("</h$size>\n")
                }
                RULE.matches(line) -> {
                    flush()
                    out.append("<hr>\n")
                }
                line.trimStart().startsWith(">") -> {
                    flush()
                    val quoted = ArrayList<String>()
                    while (i < lines.size && lines[i].trimStart().startsWith(">")) quoted += lines[i++].trimStart().removePrefix(">").removePrefix(" ")
                    out.append("<blockquote>").append(body(quoted.joinToString("\n"))).append("</blockquote>\n")
                    continue
                }
                ITEM.matches(line) -> {
                    flush()
                    i = list(lines, i, out)
                    continue
                }
                '|' in line && i + 1 < lines.size && '-' in lines[i + 1] && TABLE.matches(lines[i + 1]) -> {
                    flush()
                    out.append("<table><tr>")
                    cells(line).forEach { out.append("<th>").append(inline(it)).append("</th>") }
                    out.append("</tr>")
                    i += 2
                    while (i < lines.size && '|' in lines[i] && lines[i].isNotBlank()) {
                        out.append("<tr>")
                        cells(lines[i++]).forEach { out.append("<td>").append(inline(it)).append("</td>") }
                        out.append("</tr>")
                    }
                    out.append("</table>\n")
                    continue
                }
                else -> paragraph += line
            }
            i++
        }
        flush()
        return out.toString()
    }

    private fun cells(line: String) = line.trim().removePrefix("|").removeSuffix("|").split('|').map { it.trim() }

    /** Writes the list that starts at [from], with those inside it, and gives the line after it. */
    private fun list(lines: List<String>, from: Int, out: StringBuilder): Int {
        val first = ITEM.find(lines[from])!!
        val depth = first.groupValues[1].length
        val tag = if (first.groupValues[2][0].isDigit()) "ol" else "ul"
        out.append("<$tag>")
        var i = from
        while (i < lines.size) {
            val item = ITEM.find(lines[i]) ?: break
            val at = item.groupValues[1].length
            if (at < depth || at >= depth + 2) break
            val text = StringBuilder(item.groupValues[3])
            i++
            while (i < lines.size && lines[i].isNotBlank() && !ITEM.matches(lines[i]) && lines[i].startsWith(" ")) text.append('\n').append(lines[i++].trim())
            out.append("<li>").append(inline(text.toString().replace("[ ] ", "☐ ").replace("[x] ", "☑ ")))
            var next = i
            while (next < lines.size && lines[next].isBlank()) next++
            val inner = lines.getOrNull(next)?.let(ITEM::find)
            if (inner != null && inner.groupValues[1].length >= depth + 2) i = list(lines, next, out)
            else if (inner != null) i = next
            out.append("</li>")
        }
        out.append("</$tag>\n")
        return i
    }

    private fun escape(text: String) = text.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;")

    private fun inline(text: String): String {
        val kept = ArrayList<String>()
        fun keep(html: String): String {
            kept += html
            return "\u0001${kept.size - 1}\u0002"
        }
        var s = Regex("(`+)(.+?)\\1", RegexOption.DOT_MATCHES_ALL).replace(text) { keep("<code>" + escape(it.groupValues[2].trim()) + "</code>") }
        s = Regex("\\\\([\\\\`*_{}\\[\\]()#+.!|>~-])").replace(s) { keep(escape(it.groupValues[1])) }
        s = Regex("!\\[([^\\]]*)]\\(\\s*<?([^\\s)>]+)>?[^)]*\\)").replace(s) { keep("<img alt=\"${quoted(it.groupValues[1])}\" src=\"${quoted(it.groupValues[2])}\">") }
        s = Regex("\\[([^\\[\\]]*)]\\(\\s*<?([^\\s)>]+)>?[^)]*\\)").replace(s) { keep("<a href=\"${quoted(it.groupValues[2])}\">") + it.groupValues[1] + keep("</a>") }
        s = Regex("<(https?://[^>\\s]+)>").replace(s) { keep("<a href=\"${quoted(it.groupValues[1])}\">${escape(it.groupValues[1])}</a>") }
        s = Regex("<[a-zA-Z/!][^>]*>").replace(s) { keep(it.value) }
        s = Regex("(?<![\\w\"'=/])(https?://[^\\s<\u0001\u0002]+[^\\s<\u0001\u0002.,;:!?)\\]'\"*_])").replace(s) { keep("<a href=\"${quoted(it.value)}\">${escape(it.value)}</a>") }
        s = Regex("\\*\\*\\*(\\S(?:.*?\\S)?)\\*\\*\\*", RegexOption.DOT_MATCHES_ALL).replace(s, "<b><i>$1</i></b>")
        s = Regex("\\*\\*(\\S(?:.*?\\S)?)\\*\\*|(?<!\\w)__(\\S(?:.*?\\S)?)__(?!\\w)", RegexOption.DOT_MATCHES_ALL).replace(s) { "<b>${it.groupValues[1]}${it.groupValues[2]}</b>" }
        s = Regex("\\*(\\S(?:[^*]*?\\S)?)\\*|(?<!\\w)_(\\S(?:[^_]*?\\S)?)_(?!\\w)").replace(s) { "<i>${it.groupValues[1]}${it.groupValues[2]}</i>" }
        s = Regex("~~(.+?)~~").replace(s, "<s>$1</s>")
        while ('\u0001' in s) s = Regex("\u0001(\\d+)\u0002").replace(s) { kept[it.groupValues[1].toInt()] }
        return s
    }

    /** What the address of a picture has before it, for the launcher to open it instead of a page. */
    const val PICTURE = "pojarush-picture:"

    /** Makes a link of every picture that a finger does nothing else with. */
    internal fun touchable(html: String): String {
        var links = 0
        return Regex("<(/?a|/?summary|img)\\b[^>]*>", RegexOption.IGNORE_CASE).replace(html) { tag ->
            when (tag.groupValues[1].lowercase()) {
                "a", "summary" -> links++
                "/a", "/summary" -> if (links > 0) links--
                else -> Regex("\\bsrc\\s*=\\s*[\"']?(https://[^\"'\\s>]+)", RegexOption.IGNORE_CASE).find(tag.value)?.takeIf { links == 0 }
                    ?.let { return@replace "<a href=\"$PICTURE${java.net.URLEncoder.encode(it.groupValues[1].replace("&amp;", "&"), "UTF-8")}\">${tag.value}</a>" }
            }
            tag.value
        }
    }

    /** The addresses of a [page]'s pictures that open by themselves, in order. */
    fun pictures(page: String): List<String> = Regex("$PICTURE([^\"]+)").findAll(page).map { java.net.URLDecoder.decode(it.groupValues[1], "UTF-8") }.distinct().toList()

    private fun quoted(text: String) = text.replace("&amp;", "&").replace("&", "&amp;").replace("\"", "&quot;").replace("<", "&lt;")

    /** The whole page. [link] is the color of its links, as `#rrggbb`. */
    fun page(text: String, link: String): String = """<!DOCTYPE html><html><head><meta charset="utf-8">
<meta name="viewport" content="width=device-width,initial-scale=1">
<meta http-equiv="Content-Security-Policy" content="default-src 'none'; img-src https: data:; media-src https:; style-src 'unsafe-inline'">
<style>body{color:#eee;background:transparent;font:15px/1.5 sans-serif;margin:0;padding:4px 6px 72px;overflow-wrap:anywhere}
a{color:$link}img,video{max-width:100%;height:auto;border-radius:8px}iframe{display:none}h1,h2,h3{line-height:1.25}
pre{background:#0006;padding:10px;border-radius:8px;overflow-x:auto}code{background:#0005;padding:1px 4px;border-radius:4px}pre code{background:none;padding:0}
table{border-collapse:collapse;display:block;overflow-x:auto}td,th{border:1px solid #fff3;padding:5px 8px}blockquote{border-left:3px solid $link;margin:8px 0;padding:0 12px;opacity:.9}hr{border:0;border-top:1px solid #fff3}</style>
</head><body>${touchable(body(text))}</body></html>"""
}
