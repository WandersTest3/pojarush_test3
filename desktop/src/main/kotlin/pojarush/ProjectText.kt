package com.wanderstest3.pojarush.ui

import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.LinkAnnotation
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextLinkStyles
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.wanderstest3.pojarush.LinkOpener
import com.wanderstest3.pojarush.Markdown
import com.wanderstest3.pojarush.Pictures
import com.wanderstest3.pojarush.javaedition.JavaModrinth
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/** A piece of a page, from top to bottom. */
internal sealed interface PagePiece {
    /** [size] is 1 to 6 for a title, and 0 for what is under it. */
    data class Words(val text: AnnotatedString, val size: Int, val deep: Int, val mark: String, val quoted: Boolean) : PagePiece
    data class Picture(val url: String, val link: String?) : PagePiece
    data class Code(val text: String) : PagePiece
    data object Line : PagePiece
}

/** Reads the HTML that [Markdown] writes, and what authors mix in, as far as it is words, lists, links and pictures. */
internal class PageReader(private val accent: Color, private val open: (String) -> Unit) {
    private val out = ArrayList<PagePiece>()
    private var words = AnnotatedString.Builder()
    private val lists = ArrayDeque<Int>()
    private var size = 0
    private var mark = ""
    private var quotes = 0
    private var link: String? = null
    private val styles = ArrayDeque<String>()
    private var code: StringBuilder? = null
    private var hidden = ""

    private fun flush() {
        val said = words.toAnnotatedString()
        val from = said.text.indexOfFirst { !it.isWhitespace() }
        if (from >= 0) {
            out += PagePiece.Words(said.subSequence(from, said.text.indexOfLast { !it.isWhitespace() } + 1), size, lists.size, mark, quotes > 0)
            mark = ""
        }
        words = AnnotatedString.Builder()
        styles.forEach { begin(it, again = true) }
    }

    private fun style(tag: String): SpanStyle? = when (tag) {
        "b", "strong", "th" -> SpanStyle(fontWeight = FontWeight.Bold)
        "i", "em" -> SpanStyle(fontStyle = FontStyle.Italic)
        "s", "del", "strike" -> SpanStyle(textDecoration = TextDecoration.LineThrough)
        "u", "ins" -> SpanStyle(textDecoration = TextDecoration.Underline)
        "code", "kbd" -> SpanStyle(fontFamily = FontFamily.Monospace, background = Color.Black.copy(alpha = 0.35f))
        else -> null
    }

    private fun begin(tag: String, again: Boolean = false) {
        if (!again) styles.addLast(tag)
        if (tag == "a") {
            val to = link.orEmpty()
            words.pushLink(LinkAnnotation.Clickable(to, TextLinkStyles(SpanStyle(color = accent, textDecoration = TextDecoration.Underline))) { open(to) })
        } else style(tag)?.let { words.pushStyle(it) }
    }

    private fun end(tag: String) {
        val at = styles.lastIndexOf(tag)
        if (at < 0) return
        // What was opened inside it and never closed ends with it, and goes on after it.
        val inside = styles.drop(at + 1)
        repeat(styles.size - at) {
            styles.removeLast()
            words.pop()
        }
        if (tag == "a") link = null
        inside.forEach { begin(it) }
    }

    fun read(html: String): List<PagePiece> {
        for (found in PART.findAll(html)) {
            val name = found.groupValues[2].lowercase()
            if (name.isEmpty()) {
                if (!found.value.startsWith("<!--") && hidden.isEmpty()) say(plain(found.value))
                continue
            }
            val closing = found.groupValues[1] == "/"
            if (hidden.isNotEmpty()) {
                if (closing && name == hidden) hidden = ""
                continue
            }
            if (!closing && name in HIDDEN) {
                hidden = name
                continue
            }
            if (closing) close(name) else open(name, found.groupValues[3])
        }
        flush()
        return out
    }

    private fun say(text: String) {
        code?.let { it.append(text); return }
        val one = text.replace(Regex("\\s+"), " ")
        words.append(if (words.length == 0) one.trimStart() else one)
    }

    private fun value(rest: String, name: String) = Regex("\\b$name\\s*=\\s*(?:\"([^\"]*)\"|'([^']*)'|([^\\s>]+))", RegexOption.IGNORE_CASE).find(rest)?.groupValues?.drop(1)?.firstOrNull { it.isNotEmpty() }?.let(::plain)

    private fun open(name: String, rest: String) {
        when (name) {
            "br" -> words.append("\n")
            "hr" -> {
                flush()
                out += PagePiece.Line
            }
            "img" -> value(rest, "src")?.takeIf { it.startsWith("https://") }?.let {
                flush()
                out += PagePiece.Picture(it, link?.takeIf { to -> !to.startsWith(Markdown.PICTURE) })
            }
            "a" -> {
                link = value(rest, "href").orEmpty()
                begin("a")
            }
            "pre" -> {
                flush()
                code = StringBuilder()
            }
            "ul" -> {
                flush()
                lists.addLast(-1)
            }
            "ol" -> {
                flush()
                lists.addLast(value(rest, "start")?.toIntOrNull() ?: 1)
            }
            "li" -> {
                flush()
                val number = lists.lastOrNull() ?: -1
                mark = if (number < 0) "•" else "$number."
                if (number >= 0) lists[lists.lastIndex] = number + 1
            }
            "blockquote" -> {
                flush()
                quotes++
            }
            "td", "th" -> {
                if (words.length > 0) words.append("  │  ")
                if (name == "th") begin(name)
            }
            else -> {
                if (name.length == 2 && name[0] == 'h' && name[1].isDigit()) {
                    flush()
                    size = name[1].digitToInt()
                } else if (name in BLOCKS) flush()
                else if (style(name) != null && code == null) begin(name)
            }
        }
    }

    private fun close(name: String) {
        when (name) {
            "pre" -> {
                code?.toString()?.trimEnd()?.takeIf { it.isNotEmpty() }?.let { out += PagePiece.Code(it) }
                code = null
            }
            "ul", "ol" -> {
                flush()
                lists.removeLastOrNull()
            }
            "blockquote" -> {
                flush()
                quotes = (quotes - 1).coerceAtLeast(0)
            }
            else -> {
                if (name.length == 2 && name[0] == 'h' && name[1].isDigit()) {
                    flush()
                    size = 0
                } else if (name == "li" || name in BLOCKS) flush()
                else end(name)
            }
        }
    }

    companion object {
        private val PART = Regex("<!--.*?-->|<(/?)([a-zA-Z][a-zA-Z0-9]*)((?:[^>\"']|\"[^\"]*\"|'[^']*')*)>|[^<]+|<", RegexOption.DOT_MATCHES_ALL)
        private val HIDDEN = setOf("script", "style", "iframe", "head", "video", "svg")
        private val BLOCKS = setOf("p", "div", "center", "table", "tr", "section", "article", "details", "summary", "header", "footer", "figure", "figcaption", "dl", "dt", "dd")
        private val NAMES = mapOf("amp" to "&", "lt" to "<", "gt" to ">", "quot" to "\"", "apos" to "'", "nbsp" to "\u00a0", "copy" to "©", "reg" to "®", "trade" to "™", "mdash" to "—", "ndash" to "–", "hellip" to "…", "bull" to "•", "rarr" to "→", "larr" to "←")

        fun plain(text: String) = Regex("&(#[xX]?[0-9a-fA-F]+|[A-Za-z][A-Za-z0-9]*);").replace(text) { m ->
            val name = m.groupValues[1]
            if (name[0] != '#') return@replace NAMES[name] ?: m.value
            val code = if (name[1] == 'x' || name[1] == 'X') name.drop(2).toIntOrNull(16) else name.drop(1).toIntOrNull()
            if (code != null && Character.isValidCodePoint(code)) String(Character.toChars(code)) else m.value
        }
    }
}

/** What a project says of itself. */
@Composable
internal fun ProjectText(text: String) {
    val context = LocalContext.current
    val accent = AccentText
    val pieces = remember(text, accent) { PageReader(accent) { LinkOpener.open(context, it) }.read(Markdown.body(text)) }
    val shots = remember(pieces) { pieces.filterIsInstance<PagePiece.Picture>().filter { it.link == null }.map { JavaModrinth.Shot(it.url) } }
    var open by remember(pieces) { mutableStateOf<String?>(null) }
    open?.let { url -> PictureViewer(shots, shots.indexOfFirst { it.url == url }) { open = null } }
    val shape = RoundedCornerShape(12.dp)
    LazyColumn(Modifier.fillMaxSize().liquidGlass(shape).clip(shape).padding(horizontal = 14.dp), verticalArrangement = Arrangement.spacedBy(8.dp), contentPadding = androidx.compose.foundation.layout.PaddingValues(vertical = 12.dp)) {
        items(pieces) { piece ->
            when (piece) {
                is PagePiece.Words -> Row(
                    Modifier.padding(start = (piece.deep * 16).dp, top = if (piece.size > 0) 8.dp else 0.dp).then(if (piece.quoted) Modifier.border(1.dp, accent.copy(alpha = 0.3f), RoundedCornerShape(6.dp)).padding(8.dp) else Modifier),
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    if (piece.mark.isNotEmpty()) Text(piece.mark, fontFamily = FontFamily.SansSerif, fontSize = 15.sp, color = accent)
                    Text(
                        piece.text, fontFamily = FontFamily.SansSerif, lineHeight = 1.45f.let { (it * SIZES[piece.size]).sp }, fontSize = SIZES[piece.size].sp,
                        fontWeight = if (piece.size > 0) FontWeight.Bold else null, color = Color(0xFFEEEEEE),
                    )
                }
                is PagePiece.Picture -> PagePicture(piece.url) { if (piece.link != null) LinkOpener.open(context, piece.link) else open = piece.url }
                is PagePiece.Code -> Box(Modifier.fillMaxWidth().background(Color.Black.copy(alpha = 0.4f), RoundedCornerShape(8.dp)).horizontalScroll(rememberScrollState()).padding(10.dp)) {
                    Text(piece.text, fontFamily = FontFamily.Monospace, fontSize = 13.sp)
                }
                PagePiece.Line -> Box(Modifier.fillMaxWidth().height(1.dp).background(Color.White.copy(alpha = 0.2f)))
            }
        }
    }
}

private val SIZES = floatArrayOf(15f, 24f, 21f, 18f, 16f, 15f, 15f)

@Composable
private fun PagePicture(url: String, onClick: () -> Unit) {
    val picture by produceState<ImageBitmap?>(null, url) { value = withContext(Dispatchers.IO) { runCatching { Pictures.decode(pictureFile(url), 1280)?.asImageBitmap() }.getOrNull() } }
    picture?.let { Image(it, null, Modifier.widthIn(max = it.width.dp).clip(RoundedCornerShape(8.dp)).clickable(onClick = onClick), contentScale = ContentScale.FillWidth) }
}
