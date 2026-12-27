package com.wanderstest3.pojarush

/** The markdown of the catalogs' descriptions as a page, by the rules of the catalogs' own sites: CommonMark, with
 * tables, struck text, addresses that are links by themselves, and the HTML that authors mix in. Scripts never run
 * where it is shown. */
object Markdown {
    private val HEADING = Regex("^ {0,3}(?:(#{1,6})[ \\t]+(.*)|(#{1,6}) *|(#{2,6})([^#\\s].*))$")
    private val UNDERLINE = Regex("^ {0,3}(=+|-+) *$")
    private val RULE = Regex("^ {0,3}([-*_])( *\\1){2,} *$")
    private val ITEM = Regex("^( {0,3})([-*+]|\\d{1,9}[.)])(?:( +)(.*))?$")
    private val QUOTE = Regex("^ {0,3}> ?(.*)$")
    /** Three marks or more; after backticks there can be no other, or it is code inside a line. */
    private val FENCE = Regex("^( {0,3})(`{3,}(?=[^`]*$)|~{3,}).*$")
    private val TABLE = Regex("^ {0,3}\\|? *:?-+:? *(\\| *:?-+:? *)*\\|? *$")
    private val TARGET = Regex("^ {0,3}\\[((?:[^\\[\\]\\\\]++|\\\\.)++)]: *(?:<([^<>]*)>|(\\S+))(?: +(?:\"[^\"]*\"|'[^']*'|\\([^()]*\\)))? *$")
    private const val DEEPEST = 20
    private const val PLAIN_TEXT = "script|pre|style|textarea"
    private val RAW = Regex("^ {0,3}<($PLAIN_TEXT)(?:[\\s>].*)?$", RegexOption.IGNORE_CASE)
    private val RAW_END = Regex("</($PLAIN_TEXT)>", RegexOption.IGNORE_CASE)
    private val BLOCK_TAG = Regex(
        "^ {0,3}</?(address|article|aside|base|basefont|blockquote|body|caption|center|col|colgroup|dd|details|dialog|dir|div|dl|dt|fieldset|figcaption|figure|footer|form|frame|" +
            "frameset|h[1-6]|head|header|hr|html|iframe|legend|li|link|main|menu|menuitem|nav|noframes|ol|optgroup|option|p|param|search|section|summary|table|tbody|td|tfoot|th|thead|" +
            "title|tr|track|ul)(?:\\s.*|/?>.*)?$",
        RegexOption.IGNORE_CASE,
    )
    internal const val TAG = "<(?:[A-Za-z][A-Za-z0-9-]*(?:\\s+[A-Za-z_:][\\w.:-]*(?:\\s*=\\s*(?:[^\\s\"'=<>`]+|'[^']*'|\"[^\"]*\"))?)*\\s*/?|/[A-Za-z][A-Za-z0-9-]*\\s*)>"
    private val LONE_TAG = Regex("^ {0,3}$TAG *$")

    fun body(text: String): String {
        val lines = text.replace("\r\n", "\n").replace('\r', '\n').split('\n').map(::untabbed)
        val targets = HashMap<String, String>()
        return StringBuilder().also { Blocks(targets).write(withoutTargets(lines, targets), it, false) }.toString()
    }

    /** With the tabs a line starts with as spaces. */
    private fun untabbed(line: String): String {
        val start = line.indexOfFirst { it != ' ' && it != '\t' }.let { if (it < 0) line.length else it }
        if ('\t' !in line.take(start)) return line
        val spaces = line.take(start).fold(0) { n, c -> if (c == '\t') n / 4 * 4 + 4 else n + 1 }
        return " ".repeat(spaces) + line.drop(start)
    }

    private fun indent(line: String) = line.length - line.trimStart(' ').length

    /** What a link's name is looked for by. */
    internal fun name(label: String) = label.trim().replace(Regex("\\s+"), " ").lowercase()

    /** Takes out the lines that only say where a name leads. */
    private fun withoutTargets(lines: List<String>, targets: MutableMap<String, String>): List<String> {
        val left = ArrayList<String>()
        var fence = ""
        var free = true
        for (line in lines) {
            val target = if (free && fence.isEmpty()) TARGET.find(line) else null
            if (target != null) {
                targets.putIfAbsent(name(target.groupValues[1]), target.groupValues[2] + target.groupValues[3])
                continue
            }
            if (fence.isEmpty()) fence = FENCE.find(line)?.groupValues?.get(2).orEmpty() else if (closes(line, fence)) fence = ""
            left += line
            free = line.isBlank() || HEADING.matches(line)
        }
        return left
    }

    /** Whether [line] ends the code that [fence] started: nothing but as many of the same marks. */
    private fun closes(line: String, fence: String) = indent(line) < 4 && line.trim().let { end -> end.length >= fence.length && end.all { it == fence[0] } }

    internal fun escape(text: String) = text.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;")

    private class Blocks(private val targets: Map<String, String>) {
        /** How many quotes and lists it is inside of; nobody writes more than [DEEPEST], but who wants to break a reader. */
        private var deep = 0

        private fun inline(text: String) = MarkdownLine(text, targets).html()

        /** Whether [line] ends a paragraph above it. */
        private fun starts(line: String) = FENCE.matches(line) || HEADING.matches(line) || RULE.matches(line) || QUOTE.matches(line) || RAW.matches(line) || BLOCK_TAG.matches(line) || comment(line) ||
            ITEM.find(line)?.let { it.groupValues[4].isNotBlank() && (it.groupValues[2].length == 1 || it.groupValues[2].dropLast(1).toInt() == 1) } == true

        private fun comment(line: String) = indent(line) < 4 && line.trimStart().startsWith("<!--")

        /** In a [tight] list what an item says is no paragraph. */
        fun write(lines: List<String>, out: StringBuilder, tight: Boolean) {
            val paragraph = ArrayList<String>()
            fun flush() {
                if (paragraph.isEmpty()) return
                val html = inline(paragraph.joinToString("\n") { it.trimStart() }.trimEnd())
                if (tight) out.append(html) else out.append("<p>").append(html).append("</p>\n")
                paragraph.clear()
            }
            var i = 0
            while (i < lines.size) {
                val line = lines[i]
                if (line.isBlank()) {
                    flush()
                    i++
                    continue
                }
                if (indent(line) >= 4) {
                    if (paragraph.isNotEmpty()) {
                        paragraph += lines[i++]
                        continue
                    }
                    val from = i
                    while (i < lines.size && (lines[i].isBlank() || indent(lines[i]) >= 4)) i++
                    code(lines.subList(from, i).map { it.drop(4) }.dropLastWhile { it.isBlank() }, out)
                    continue
                }
                val fence = FENCE.find(line)
                val heading = HEADING.find(line)
                val columns = if ('|' in line && i + 1 < lines.size && TABLE.matches(lines[i + 1])) cells(lines[i + 1]) else emptyList()
                when {
                    fence != null -> {
                        flush()
                        val from = ++i
                        while (i < lines.size && !closes(lines[i], fence.groupValues[2])) i++
                        val before = fence.groupValues[1].length
                        code(lines.subList(from, i).map { it.drop(minOf(before, indent(it))) }, out)
                        i++
                    }
                    heading != null -> {
                        flush()
                        val (_, mark, title, alone, tied, rest) = heading.groupValues
                        title((mark + alone + tied).length, (title + rest).trim().replace(Regex("(^|[ \\t]+)#+$"), ""), out)
                        i++
                    }
                    paragraph.isNotEmpty() && UNDERLINE.matches(line) -> {
                        val text = paragraph.joinToString("\n") { it.trimStart() }.trimEnd()
                        paragraph.clear()
                        title(if ('=' in line) 1 else 2, text, out)
                        i++
                    }
                    RULE.matches(line) -> {
                        flush()
                        out.append("<hr>\n")
                        i++
                    }
                    deep < DEEPEST && QUOTE.matches(line) -> {
                        flush()
                        deep++
                        i = quote(lines, i, out)
                        deep--
                    }
                    deep < DEEPEST && ITEM.matches(line) && (paragraph.isEmpty() || starts(line)) -> {
                        flush()
                        deep++
                        i = list(lines, i, out)
                        deep--
                    }
                    comment(line) || RAW.matches(line) -> {
                        flush()
                        val comment = comment(line)
                        do out.append(lines[i]).append('\n') while (!(if (comment) "-->" in lines[i] else RAW_END.containsMatchIn(lines[i])) && ++i < lines.size)
                        i++
                    }
                    BLOCK_TAG.matches(line) || paragraph.isEmpty() && LONE_TAG.matches(line) -> {
                        flush()
                        while (i < lines.size && lines[i].isNotBlank()) out.append(lines[i++]).append('\n')
                    }
                    columns.isNotEmpty() && cells(line).size == columns.size -> {
                        flush()
                        i = table(lines, i, columns, out)
                    }
                    else -> paragraph += lines[i++]
                }
            }
            flush()
        }

        private operator fun List<String>.component6() = this[5]

        private fun title(size: Int, text: String, out: StringBuilder) {
            if (text.isNotEmpty()) out.append("<h$size>").append(inline(text)).append("</h$size>\n")
        }

        private fun code(lines: List<String>, out: StringBuilder) {
            out.append("<pre><code>")
            lines.forEach { out.append(escape(it)).append('\n') }
            out.append("</code></pre>\n")
        }

        private fun quote(lines: List<String>, from: Int, out: StringBuilder): Int {
            val inside = ArrayList<String>()
            var i = from
            while (i < lines.size) {
                val more = QUOTE.find(lines[i])?.groupValues?.get(1)
                // A paragraph may go on without the mark.
                if (more == null && (lines[i].isBlank() || starts(lines[i]) || inside.last().isBlank() || starts(inside.last()))) break
                inside += more ?: lines[i].trimStart()
                i++
            }
            out.append("<blockquote>")
            write(inside, out, false)
            out.append("</blockquote>\n")
            return i
        }

        private fun cells(line: String) = line.trim().removePrefix("|").replace(Regex("(?<!\\\\)\\|$"), "").split(Regex("(?<!\\\\)\\|")).map { it.trim().replace("\\|", "|") }

        private fun table(lines: List<String>, from: Int, columns: List<String>, out: StringBuilder): Int {
            fun row(line: String, tag: String) {
                val cells = cells(line)
                out.append("<tr>")
                columns.forEachIndexed { n, column ->
                    val side = if (column.endsWith(':')) (if (column.startsWith(':')) " align=\"center\"" else " align=\"right\"") else ""
                    out.append("<$tag$side>").append(inline(cells.getOrElse(n) { "" })).append("</$tag>")
                }
                out.append("</tr>")
            }
            out.append("<table>")
            row(lines[from], "th")
            var i = from + 2
            while (i < lines.size && lines[i].isNotBlank() && indent(lines[i]) < 4 && !starts(lines[i])) row(lines[i++], "td")
            out.append("</table>\n")
            return i
        }

        /** Writes the list that starts at [from], with what is inside it, and gives the line after it. */
        private fun list(lines: List<String>, from: Int, out: StringBuilder): Int {
            val mark = ITEM.find(lines[from])!!.groupValues[2]
            val items = ArrayList<List<String>>()
            var loose = false
            var i = from
            while (i < lines.size) {
                val item = ITEM.find(lines[i])?.takeIf { it.groupValues[2].last() == mark.last() && !RULE.matches(lines[i]) } ?: break
                val (_, before, own, spaces, text) = item.groupValues
                // Its lines start where its text does, unless that is code or nothing.
                val at = before.length + own.length + if (text.isBlank() || spaces.length > 4) 1 else spaces.length
                val inside = arrayListOf(lines[i++].drop(at))
                while (i < lines.size) {
                    val line = lines[i]
                    if (line.isBlank()) inside += ""
                    else if (indent(line) >= at) inside += line.drop(at)
                    else if (inside.last().isNotBlank() && !starts(line) && !ITEM.matches(line)) inside += line.trimStart()
                    else break
                    i++
                }
                val whole = inside.dropLastWhile { it.isBlank() }
                if (whole.size < inside.size && i < lines.size && ITEM.find(lines[i])?.groupValues?.get(2)?.last() == mark.last() || parted(whole)) loose = true
                items += whole
            }
            val tag = if (mark[0].isDigit()) "ol" else "ul"
            val first = mark.dropLast(1).toIntOrNull() ?: 1
            out.append(if (first == 1) "<$tag>" else "<$tag start=\"$first\">")
            for (item in items) {
                out.append("<li>")
                val task = Regex("^\\[([ xX])] ").find(item.firstOrNull().orEmpty())
                if (task != null) out.append(if (task.groupValues[1] == " ") "☐ " else "☑ ")
                write(if (task == null) item else listOf(item[0].drop(4)) + item.drop(1), out, !loose)
                out.append("</li>")
            }
            out.append("</$tag>\n")
            return i
        }

        /** Whether an item has a blank line between two things of its own, and not inside code or another list. */
        private fun parted(item: List<String>): Boolean {
            var fence = ""
            for ((n, line) in item.withIndex()) {
                if (fence.isNotEmpty()) {
                    if (closes(line, fence)) fence = ""
                } else if (n > 0 && item[n - 1].isBlank() && line.isNotBlank() && indent(line) < 2) return true
                else FENCE.find(line)?.let { fence = it.groupValues[2] }
            }
            return false
        }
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

    /** The whole page. [link] is the color of its links, as `#rrggbb`. */
    fun page(text: String, link: String): String = """<!DOCTYPE html><html><head><meta charset="utf-8">
<meta name="viewport" content="width=device-width,initial-scale=1">
<meta http-equiv="Content-Security-Policy" content="default-src 'none'; img-src https: data:; media-src https:; style-src 'unsafe-inline'">
<style>body{color:#eee;background:transparent;font:15px/1.5 sans-serif;margin:0;padding:4px 6px 72px;overflow-wrap:anywhere}
a{color:$link}img,video{max-width:100%;height:auto;border-radius:8px}iframe{display:none}h1,h2,h3{line-height:1.25}
pre{background:#0006;padding:10px;border-radius:8px;overflow-x:auto}code{background:#0005;padding:1px 4px;border-radius:4px}pre code{background:none;padding:0}
table{border-collapse:collapse;display:block;overflow-x:auto}td,th{border:1px solid #fff3;padding:5px 8px}blockquote{border-left:3px solid $link;margin:8px 0;padding:0 12px;opacity:.9}hr{border:0;border-top:1px solid #fff3}</style>
</head><body>${runCatching { touchable(body(text)) }.getOrElse { "<pre>" + escape(text) + "</pre>" }}</body></html>"""
}

/** What a paragraph, a title or a cell says: its links, pictures, code and emphasis. */
private class MarkdownLine(private val text: String, private val targets: Map<String, String>) {
    /** A piece of the line. The marks of emphasis are pieces of their own until it is known what they do: [count] of
     * them are left, and the tags they became are around those. */
    private class Piece(var html: String, var mark: Char = NONE, var count: Int = 0, val opens: Boolean = false, val closes: Boolean = false, /** What it says when it is inside a link. */ val inside: String? = null) {
        val whole = count
        var before = ""
        var after = ""
        fun settle() {
            if (mark == NONE) return
            html = before + mark.toString().repeat(count) + after
            mark = NONE
        }
    }

    private class Bracket(val piece: Int, val at: Int, val picture: Boolean, var active: Boolean = true)

    private val pieces = ArrayList<Piece>()
    private val brackets = ArrayList<Bracket>()
    private val plain = StringBuilder()
    private var at = 0
    /** Inside links written in HTML an address is no link of its own. */
    private var anchors = 0

    private fun flush() {
        if (plain.isNotEmpty()) pieces += Piece(plain.toString())
        plain.clear()
    }

    private fun add(piece: Piece, end: Int) {
        flush()
        pieces += piece
        at = end
    }

    fun html(): String {
        while (at < text.length) {
            val c = text[at]
            when {
                c == '\\' -> escaped()
                c == '`' -> code()
                c == '<' -> tag()
                c == '&' -> ENTITY.matchAt(text, at)?.let { say(it.value, it.range.last + 1) } ?: say("&amp;")
                c == '>' -> say("&gt;")
                c == '!' && text.startsWith("![", at) -> open(true)
                c == '[' -> open(false)
                c == ']' -> close()
                c == '*' || c == '_' || c == '~' -> marks(c)
                c == '\n' -> newLine()
                (c == 'h' || c == 'H') && (at == 0 || !(text[at - 1].isLetterOrDigit() || text[at - 1] in "_/=\"'")) -> address()
                else -> say(c.toString())
            }
        }
        flush()
        emphasize(0)
        return pieces.joinToString("") { it.html }
    }

    private fun say(html: String, end: Int = at + 1) {
        plain.append(html)
        at = end
    }

    private fun escaped() {
        val next = text.getOrNull(at + 1)
        when {
            next == '\n' -> say("<br>\n", at + 2)
            next != null && next in PUNCTUATION -> say(Markdown.escape(next.toString()), at + 2)
            else -> say("\\")
        }
    }

    private fun newLine() {
        val hard = plain.endsWith("  ")
        while (plain.endsWith(' ')) plain.setLength(plain.length - 1)
        say(if (hard) "<br>\n" else "\n")
    }

    private fun run(from: Int): Int {
        var end = from
        while (end < text.length && text[end] == text[from]) end++
        return end - from
    }

    private fun code() {
        val marks = run(at)
        var end = at + marks
        while (end < text.length) {
            end = text.indexOf('`', end)
            if (end < 0) break
            val found = run(end)
            if (found == marks) {
                val said = text.substring(at + marks, end).replace('\n', ' ')
                return add(Piece("<code>" + Markdown.escape(if (said.startsWith(' ') && said.endsWith(' ') && said.isNotBlank()) said.drop(1).dropLast(1) else said) + "</code>"), end + marks)
            }
            end += found
        }
        say("`".repeat(marks), at + marks)
    }

    private fun tag() {
        AUTOLINK.matchAt(text, at)?.let { return add(link(it.groupValues[1]), it.range.last + 1) }
        MAIL.matchAt(text, at)?.let { return add(Piece("<a href=\"mailto:${it.groupValues[1]}\">${it.groupValues[1]}</a>", inside = it.groupValues[1]), it.range.last + 1) }
        val tag = TAGS.matchAt(text, at) ?: return say("&lt;")
        if (tag.value.startsWith("<a", true) && !tag.value[2].isLetterOrDigit()) anchors++
        if (tag.value.startsWith("</a", true) && !tag.value[3].isLetterOrDigit()) anchors--
        add(Piece(tag.value), tag.range.last + 1)
    }

    private fun link(address: String) = Piece("<a href=\"${quoted(address)}\">${Markdown.escape(address)}</a>", inside = Markdown.escape(address))

    /** An address with nothing around it. What ends the sentence is not part of it. */
    private fun address() {
        var address = ADDRESS.matchAt(text, at)?.value.orEmpty()
        while (address.isNotEmpty() && (address.last() in ".,;:!?'\"*_~" || address.last() == ')' && address.count { it == ')' } > address.count { it == '(' })) address = address.dropLast(1)
        if (address.length < 10 || anchors > 0) return say(text[at].toString())
        add(link(address), at + address.length)
    }

    private fun open(picture: Boolean) {
        val start = at + if (picture) 2 else 1
        add(Piece(if (picture) "![" else "["), start)
        brackets += Bracket(pieces.lastIndex, start, picture)
    }

    private fun close() {
        val bracket = brackets.removeLastOrNull()
        if (bracket == null || !bracket.active) return say("]")
        val (address, end) = direct(at + 1) ?: named(bracket) ?: return say("]")
        flush()
        emphasize(bracket.piece + 1)
        val inside = pieces.subList(bracket.piece + 1, pieces.size).joinToString("") { it.inside ?: it.html }
        while (pieces.size > bracket.piece) pieces.removeAt(pieces.lastIndex)
        if (bracket.picture) return add(Piece("<img alt=\"${inside.replace(ANY_TAG, "").replace("\"", "&quot;")}\" src=\"${quoted(address)}\">"), end)
        add(Piece("<a href=\"${quoted(address)}\">$inside</a>"), end)
        // There are no links inside links.
        brackets.forEach { if (!it.picture) it.active = false }
    }

    /** The address in round brackets at [from], and where they end. */
    private fun direct(from: Int): Pair<String, Int>? {
        if (text.getOrNull(from) != '(') return null
        var i = from + 1
        fun blanks() {
            while (i < text.length && text[i].isWhitespace()) i++
        }
        blanks()
        val start = i
        val address: String
        if (text.getOrNull(i) == '<') {
            i = text.indexOf('>', i) + 1
            if (i == 0) return null
            address = text.substring(start + 1, i - 1)
        } else {
            var deep = 0
            while (i < text.length && i < start + LONGEST && !text[i].isWhitespace()) {
                if (text[i] == '\\' && i + 1 < text.length) i++
                else if (text[i] == '(') deep++
                else if (text[i] == ')' && deep-- == 0) break
                i++
            }
            address = text.substring(start, minOf(i, text.length))
        }
        blanks()
        TITLE.matchAt(text, i)?.let { i = it.range.last + 1 }
        blanks()
        return if (text.getOrNull(i) == ')') address.replace(ESCAPED, "$1") to i + 1 else null
    }

    /** The address that the name after a link, or the link itself, leads to. */
    private fun named(bracket: Bracket): Pair<String, Int>? {
        val own = text.substring(bracket.at, at)
        val after = if (text.getOrNull(at + 1) == '[') text.indexOf(']', at + 2) else -1
        val label = if (after > 0) text.substring(at + 2, after).ifBlank { own } else own
        return targets[Markdown.name(label)]?.let { it to if (after > 0) after + 1 else at + 1 }
    }

    private fun marks(c: Char) {
        val count = run(at)
        val end = at + count
        if (c == '~' && count < 2) return say("~")
        fun kind(point: Int?) = if (point == null || Character.isWhitespace(point) || Character.isSpaceChar(point)) 0 else if (Character.isLetterOrDigit(point) || Character.getType(point) in MARKS) 2 else 1
        val before = kind(if (at > 0) text.codePointBefore(at) else null)
        val after = kind(if (end < text.length) text.codePointAt(end) else null)
        val left = after == 2 || after == 1 && before < 2
        val right = before == 2 || before == 1 && after < 2
        add(Piece("", c, count, opens = left && (c != '_' || !right || before == 1), closes = right && (c != '_' || !left || after == 1)), end)
    }

    /** Pairs the marks from piece [from] on, the innermost first. */
    private fun emphasize(from: Int) {
        // For each kind of closing mark, up to where there is nothing to close.
        val searched = HashMap<Triple<Char, Boolean, Int>, Int>()
        var i = from
        while (i < pieces.size) {
            val closer = pieces[i]
            if (closer.mark == NONE || !closer.closes || closer.count == 0) {
                i++
                continue
            }
            val least = if (closer.mark == '~') 2 else 1
            val kind = Triple(closer.mark, closer.opens, closer.whole % 3)
            val start = (i - 1 downTo (searched[kind] ?: from)).firstOrNull { n ->
                val opener = pieces[n]
                opener.mark == closer.mark && opener.opens && opener.count >= least && closer.count >= least &&
                    // The rule of three, which tells *a**b* from **a*b*.
                    !((opener.closes || closer.opens) && (opener.whole + closer.whole) % 3 == 0 && (opener.whole % 3 != 0 || closer.whole % 3 != 0))
            }
            if (start == null) {
                searched[kind] = i++
                continue
            }
            val opener = pieces[start]
            val both = if (opener.count >= 2 && closer.count >= 2) 2 else 1
            val tag = if (closer.mark == '~') "s" else if (both == 2) "b" else "i"
            for (n in start + 1 until i) pieces[n].settle()
            opener.count -= both
            closer.count -= both
            opener.after = "<$tag>" + opener.after
            closer.before += "</$tag>"
        }
        for (n in from until pieces.size) pieces[n].settle()
    }

    private companion object {
        const val NONE = '\u0000'
        /** No address is longer. */
        const val LONGEST = 4096
        const val PUNCTUATION = "!\"#$%&'()*+,-./:;<=>?@[\\]^_`{|}~"
        /** Accents and the like, which belong to the letter before them. */
        val MARKS = setOf(Character.NON_SPACING_MARK.toInt(), Character.COMBINING_SPACING_MARK.toInt(), Character.ENCLOSING_MARK.toInt())
        val ENTITY = Regex("&(?:[A-Za-z][A-Za-z0-9]{1,31}|#\\d{1,7}|#[xX][0-9a-fA-F]{1,6});")
        val AUTOLINK = Regex("<([A-Za-z][A-Za-z0-9+.-]{1,31}:[^\\s<>]*)>")
        val MAIL = Regex("<([\\w.+-]+@[\\w-]+(?:\\.[\\w-]+)+)>")
        val TAGS = Regex("${Markdown.TAG}|<!--.*?-->", RegexOption.DOT_MATCHES_ALL)
        val ANY_TAG = Regex("<[^>]*>")
        val ADDRESS = Regex("https?://[^\\s<>\"|\\[\\]]+", RegexOption.IGNORE_CASE)
        val TITLE = Regex("\"(?:[^\"\\\\]++|\\\\.)*+\"|'(?:[^'\\\\]++|\\\\.)*+'|\\((?:[^()\\\\]++|\\\\.)*+\\)", RegexOption.DOT_MATCHES_ALL)
        val ESCAPED = Regex("\\\\([!-/:-@\\[-`{-~])")

        fun quoted(text: String) = text.replace("&amp;", "&").replace("&", "&amp;").replace("\"", "&quot;").replace("<", "&lt;")
    }
}
