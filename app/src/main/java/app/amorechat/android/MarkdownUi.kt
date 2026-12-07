package app.amorechat.android

import android.graphics.Color as AndroidColor
import android.text.util.Linkify
import android.widget.TextView
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.dp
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
import io.noties.markwon.ext.tables.TablePlugin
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

@Composable
internal fun MarkdownUi(content:String,modifier:Modifier=Modifier,theme:ThemeStyle=ThemeStyle()) {
    val context=LocalContext.current
    val blocks=remember(content) { Regex("```([^\\n`]*)\\n([\\s\\S]*?)```").findAll(content).map { it.groupValues[1] to it.groupValues[2] }.toList() }
    androidx.compose.foundation.layout.Column(modifier) {
        MarkdownBody(content, theme = theme)
        blocks.forEachIndexed { index,(language,code) ->
            androidx.compose.material3.TextButton(onClick={copyText(context,code,"code")}) {
                androidx.compose.material3.Text(tr("复制代码")+" ${index+1} "+language)
            }
        }
    }
}
@Composable
private fun MarkdownBody(content: String, modifier: Modifier = Modifier, theme: ThemeStyle) {
    val context = LocalContext.current
    val density = LocalDensity.current
    val color = theme.color("fg", MaterialTheme.colorScheme.onSurface).toArgb()
    val link = MaterialTheme.colorScheme.primary.toArgb()
    val code = MaterialTheme.colorScheme.surfaceContainerHigh.toArgb()
    val typography = ThemeManager.config.typography
    val font = theme.number("fontSize", 10f..36f) ?: typography.number("bodySize", 10f..36f) ?: 16.5f
    val weight = theme.weight().weight
    val family = typography.text("fontFamily")?.takeIf { it in setOf("sans-serif", "serif", "monospace") } ?: "sans-serif"
    val textSize = with(density) { font.sp.toPx() }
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
    // Slice input is <=8192 chars; parsing/highlighting do not block Compose's main thread.
    val rendered by produceState<CharSequence?>(null, content, renderer) {
        value = withContext(Dispatchers.Default) { runCatching { renderer.toMarkdown(content) }.getOrElse { content } }
    }
    AndroidView(modifier = modifier, factory = { ctx ->
        TextView(ctx).apply {
            layoutParams = android.view.ViewGroup.LayoutParams(android.view.ViewGroup.LayoutParams.WRAP_CONTENT, android.view.ViewGroup.LayoutParams.WRAP_CONTENT)
            maxWidth = with(density) { 590.dp.roundToPx() }
            setTextIsSelectable(true)
            setBackgroundColor(AndroidColor.TRANSPARENT)
            includeFontPadding = false
            setPadding(0, 0, 0, 0)
            setLineSpacing(0f, 1.18f)
        }
    }, update = { view ->
        view.setTextColor(color)
        view.setLinkTextColor(link)
        view.setTextSize(android.util.TypedValue.COMPLEX_UNIT_PX, textSize)
        view.setLineSpacing(0f, lineHeight)
        val typeface = android.graphics.Typeface.create(family, android.graphics.Typeface.NORMAL)
        view.typeface = if (android.os.Build.VERSION.SDK_INT >= 28) android.graphics.Typeface.create(typeface, weight, false)
            else android.graphics.Typeface.create(typeface, if (weight >= 600) android.graphics.Typeface.BOLD else android.graphics.Typeface.NORMAL)
        val next = rendered ?: content
        if (view.tag !== next) {
            if (next is android.text.Spanned) renderer.setParsedMarkdown(view, next) else view.text = next
            view.tag = next
        }
    })
}
