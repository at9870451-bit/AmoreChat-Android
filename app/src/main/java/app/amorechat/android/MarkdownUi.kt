package app.amorechat.android

import android.graphics.Color as AndroidColor
import android.text.util.Linkify
import android.widget.TextView
import android.text.Layout
import android.text.Spanned
import android.text.TextPaint
import android.graphics.Typeface
import android.graphics.Paint
import kotlin.math.ceil
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.compose.material3.MaterialTheme
import io.noties.markwon.AbstractMarkwonPlugin
import io.noties.markwon.Markwon
import io.noties.markwon.MarkwonConfiguration
import io.noties.markwon.MarkwonVisitor
import org.commonmark.node.SoftLineBreak
import io.noties.markwon.core.MarkwonTheme
import io.noties.markwon.ext.latex.JLatexMathPlugin
import io.noties.markwon.ext.strikethrough.StrikethroughPlugin
import org.commonmark.node.AbstractVisitor
import org.commonmark.node.CustomBlock
import org.commonmark.renderer.text.TextContentRenderer
import io.noties.markwon.ext.tables.TablePlugin
import org.commonmark.ext.gfm.tables.TableBlock
import io.noties.markwon.ext.tables.TableSpan
import org.commonmark.node.Node
import io.noties.markwon.linkify.LinkifyPlugin
import io.noties.markwon.syntax.SyntaxHighlightPlugin
import io.noties.markwon.syntax.Prism4jThemeDefault
import io.noties.prism4j.GrammarLocator
import io.noties.prism4j.Prism4j
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.commonmark.node.Image
import java.util.regex.Pattern

/** No grammar-download dependency. Installed plugin uses a small local generic code grammar. */
private class LocalCodeGrammar : GrammarLocator {
    private val languages = setOf("kotlin", "java", "javascript", "typescript", "python", "json", "bash", "sql", "swift", "c", "cpp", "css", "xml")
    override fun languages(): Set<String> = languages
    override fun grammar(prism4j: Prism4j, language: String): Prism4j.Grammar? {
        if (language.lowercase() !in languages) return null
        return Prism4j.grammar(language,
            Prism4j.token("comment", Prism4j.pattern(Pattern.compile("(?m)//[^\\n]*|#[^\\n]*|/\\*[\\s\\S]*?\\*/"))),
            Prism4j.token("string", Prism4j.pattern(Pattern.compile("\"(?:\\\\.|[^\"\\\\])*\"|'(?:\\\\.|[^'\\\\])*'"))),
            Prism4j.token("keyword", Prism4j.pattern(Pattern.compile("\\b(?:fun|val|var|class|interface|object|if|else|for|while|return|import|package|public|private|static|final|new|try|catch|throw|def|async|await|const|let|function|SELECT|FROM|WHERE|true|false|null|None|nil)\\b"))),
            Prism4j.token("number", Prism4j.pattern(Pattern.compile("\\b(?:0x[0-9a-fA-F]+|[0-9]+(?:\\.[0-9]+)?)\\b"))))
    }
}

private data class MarkdownPart(val text: CharSequence, val tableWidthPx: Int = 0)

/** Markwon replaces a table row with a lone NBSP + a canvas-dependent span.
 * Measure its cells before the first draw, not that placeholder. Render the
 * document once so inline styles, links and the existing table scheduler survive. */
private fun Markwon.layoutParts(source: String, textSize: Float, typeface: Typeface): List<MarkdownPart> {
    if ('|' !in source) return listOf(MarkdownPart(toMarkdown(source)))
    val document = parse(source)
    val text = render(document)
    if (text.isEmpty()) return listOf(MarkdownPart(source))
    val spans = text.getSpans(0, text.length, TableSpan::class.java).sortedBy { text.getSpanStart(it) }
    if (spans.isEmpty()) return listOf(MarkdownPart(text))

    val widths = mutableListOf<Int>()
    val paint = TextPaint(Paint.ANTI_ALIAS_FLAG).also { it.textSize = textSize; it.typeface = typeface }
    val plain = TextContentRenderer.builder().build()
    val inset = requirePlugin(TablePlugin::class.java).theme().tableCellPadding() * 2
    fun children(node: Node) = generateSequence(node.firstChild) { it.next }
    document.accept(object : AbstractVisitor() {
        override fun visit(block: CustomBlock) {
            if (block !is TableBlock) { super.visit(block); return }
            var width = 1
            for (section in children(block)) for (row in children(section)) {
                val cells = children(row).toList()
                paint.isFakeBoldText = section === block.firstChild
                val widest = cells.maxOfOrNull { cell ->
                    val label = children(cell).joinToString("") { plain.render(it) }
                    ceil(Layout.getDesiredWidth(label, paint)).toInt().coerceAtLeast(1)
                } ?: 1
                // Impossible-to-display tables stay readable as wrapping source below;
                // never send extreme values to Compose packed constraints or StaticLayout.
                width = maxOf(width, ((widest.toLong() + inset) * cells.size).coerceAtMost(32_768).toInt())
            }
            widths += width
        }
    })
    if (widths.size != spans.size || widths.any { it >= 32_768 }) return listOf(MarkdownPart(source))
    return buildList {
        var cursor = 0
        spans.forEachIndexed { index, span ->
            val start = text.getSpanStart(span)
            val end = text.getSpanEnd(span)
            // Sitting in a Column already supplies one line boundary.
            val before = if (start > cursor && text[start - 1] == '\n') start - 1 else start
            if (before > cursor) add(MarkdownPart(text.subSequence(cursor, before)))
            add(MarkdownPart(text.subSequence(start, end), widths[index]))
            cursor = if (end < text.length && text[end] == '\n') end + 1 else end
        }
        if (cursor < text.length) add(MarkdownPart(text.subSequence(cursor, text.length)))
    }
}

@Composable
internal fun MarkdownUi(content: String, modifier: Modifier = Modifier, theme: ThemeStyle = ThemeStyle()) {
    Column(modifier) {
        MarkdownBody(content, theme = theme)
        MarkdownCodeActions(content)
    }
}

private val codeFenceRegex = Regex("```([^\\n`]*)\\n([\\s\\S]*?)```")

@Composable
internal fun MarkdownCodeActions(content: String) {
    val context = LocalContext.current
    val blocks = remember(content) {
        if ("```" !in content) emptyList()
        // fix39：围栏切分下沉 C++，失败回退原正则。
        else AmoreCoreJson.markdownCodeBlocks(content)
            ?: codeFenceRegex.findAll(content).map { it.groupValues[1] to it.groupValues[2] }.toList()
    }
    blocks.forEachIndexed { index, (language, code) ->
        androidx.compose.material3.TextButton(onClick = { copyText(context, code, "code") }) {
            androidx.compose.material3.Text(tr("复制代码") + " ${index + 1} " + language)
        }
    }
}

@Composable
internal fun MarkdownBody(content: String, modifier: Modifier = Modifier, theme: ThemeStyle) {
    val context = LocalContext.current
    val density = LocalDensity.current
    val color = theme.color("fg", MaterialTheme.colorScheme.onSurface).toArgb()
    val link = MaterialTheme.colorScheme.primary.toArgb()
    val code = MaterialTheme.colorScheme.surfaceContainerHigh.toArgb()
    val config=renderTheme()
    val typography = config.typography
    val font = theme.number("fontSize", 10f..36f) ?: typography.number("bodySize", 10f..36f) ?: 16.5f
    val weight = theme.weight().weight
    val family = (theme.text("fontFamily") ?: typography.text("fontFamily"))?.takeIf { it in setOf("sans-serif", "serif", "monospace") } ?: "sans-serif"
    val textSize = with(density) { font.sp.toPx() }
    val values=config.operit
    val typeface = remember(family, weight,values,context) {
        val base = operitTypeface(context,values,"ai") ?: operitTypeface(context,values) ?: Typeface.create(family, Typeface.NORMAL)
        if (android.os.Build.VERSION.SDK_INT >= 28) Typeface.create(base, weight, false)
        else Typeface.create(base, if (weight >= 600) Typeface.BOLD else Typeface.NORMAL)
    }
    val lineHeight = typography.number("lineHeight", 1f..2.5f) ?: 1.18f
    val renderer = remember(context, textSize, color, link, code) {
        Markwon.builder(context)
            .usePlugin(io.noties.markwon.inlineparser.MarkwonInlineParserPlugin.create())
            .usePlugin(TablePlugin.create(context))
            .usePlugin(StrikethroughPlugin.create())
            .usePlugin(SyntaxHighlightPlugin.create(Prism4j(LocalCodeGrammar()), Prism4jThemeDefault.create()))
            .usePlugin(JLatexMathPlugin.create(textSize) { it.inlinesEnabled(true) })
            .usePlugin(LinkifyPlugin.create(Linkify.WEB_URLS))
            .usePlugin(object : AbstractMarkwonPlugin() {
                override fun configureConfiguration(builder: MarkwonConfiguration.Builder) {
                    builder.linkResolver { _, url -> openHttps(context, url) }
                }
                override fun configureTheme(builder: MarkwonTheme.Builder) {
                    builder.linkColor(link).codeBackgroundColor(code).codeBlockBackgroundColor(code)
                }
                override fun configureVisitor(builder: MarkwonVisitor.Builder) {
                    // Markwon renders a soft line break as a space by default. Chat models
                    // use single newlines for intentional line breaks; preserve them.
                    builder.on(SoftLineBreak::class.java) { visitor, _ ->
                        visitor.builder().append('\n')
                    }
                    // Override the Image visitor: no image loader, no remote fetch, no automatic external open.
                    builder.on(Image::class.java) { visitor, image ->
                        visitor.builder().append("[图片未加载：")
                        visitor.visitChildren(image)
                        visitor.builder().append("]")
                    }
                }
            }).build()
    }
    // Use this revision's literal text immediately. Do not retain the old width/text
    // while a previous produceState value is waiting to be replaced after an append.
    // Styled inline LaTeX is converted before Markwon parses the line; sentinel
    // tokens are replaced with native colored/scaled spans after rendering.
    val prepared = remember(content) { LatexTextSugar.prepare(content) }
    val fallback = remember(content) { listOf(MarkdownPart(content)) }
    val parts by key(content, renderer, typeface) {
        produceState(fallback) {
            value = withContext(Dispatchers.Default) {
                runCatching {
                    // The table plugin's visitor has mutable pending rows; cancelled renders may overlap.
                    synchronized(renderer) {
                        renderer.layoutParts(prepared.source, textSize, typeface)
                            .map { it.copy(text = LatexTextSugar.styled(it.text, prepared.segments)) }
                    }
                }.getOrElse { fallback }
            }
        }
    }
    Column(modifier) {
        for (part in parts) {
            // A table row span reports zero width before its first draw. Give just
            // the table its natural width inside a constrained horizontal viewport.
            // Adjacent prose still receives the normal wrap-content TextView spec.
            val viewport = if (part.tableWidthPx == 0) Modifier else Modifier
                .horizontalScroll(rememberScrollState()).widthIn(min = with(density) { part.tableWidthPx.toDp() })
            // TablePlugin owns native span layout state. Never recycle that TextView
            // as prose: its previous wide layout can keep the painted bubble at the cap.
            key(part.tableWidthPx > 0) {
            AndroidView(modifier = viewport, factory = { ctx ->
                TextView(ctx).apply {
                    layoutParams = android.view.ViewGroup.LayoutParams(android.view.ViewGroup.LayoutParams.WRAP_CONTENT,
                        android.view.ViewGroup.LayoutParams.WRAP_CONTENT)
                    setTextIsSelectable(true)
                    setBackgroundColor(AndroidColor.TRANSPARENT)
                    includeFontPadding = false
                    setPadding(0, 0, 0, 0)
                }
            }, update = { view ->
                if (view.currentTextColor != color) view.setTextColor(color)
                view.setLinkTextColor(link)
                if (view.textSize != textSize)
                    view.setTextSize(android.util.TypedValue.COMPLEX_UNIT_PX, textSize)
                if (view.lineSpacingMultiplier != lineHeight) view.setLineSpacing(0f, lineHeight)
                if (view.typeface !== typeface) view.typeface = typeface
                val next = part.text
                if (view.tag !== next) {
                    if (next is Spanned) renderer.setParsedMarkdown(view, next) else view.text = next
                    view.tag = next
                    view.requestLayout()
                }
            })
            }
        }
    }
}
