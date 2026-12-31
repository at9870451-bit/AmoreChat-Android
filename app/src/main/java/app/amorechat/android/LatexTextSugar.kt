package app.amorechat.android

import android.text.Spannable
import android.text.SpannableStringBuilder
import android.text.style.ForegroundColorSpan
import android.text.style.RelativeSizeSpan

/**
 * Renders the small, documented text-styling LaTeX subset used by chat replies:
 * `\( \textcolor{#RRGGBB}{\scriptsize text} \)`, plus the usual size declarations.
 *
 * This deliberately does not evaluate TeX. Anything containing another command is
 * left untouched for Markwon/JLatexMath or for the readable-source fallback.
 */
internal object LatexTextSugar {
    data class Style(val text: String, val color: Int?, val scale: Float)
    data class Prepared(val source: String, val segments: Map<String, Style>)

    private val inline = Regex("""\\\((.+?)\\\)""")
    private val start = '\uE000'
    private val end = '\uE001'

    fun prepare(input: String): Prepared {
        // fix39：prepare 下沉 C++，失败回退原实现。
        AmoreCoreJson.latexPrepare(input)?.let { (source, segments) ->
            return Prepared(source, segments.mapValues { (_, style) ->
                Style(style.first, style.second, style.third)
            })
        }
        return prepareFallback(input)
    }

    private fun prepareFallback(input: String): Prepared {
        if ("\\(" !in input) return Prepared(input, emptyMap())
        val segments = LinkedHashMap<String, Style>()
        val output = StringBuilder(input.length)
        var cursor = 0
        var serial = 0
        inline.findAll(input).forEach { match ->
            val parsed = parse(match.groupValues[1]) ?: return@forEach
            if (match.range.first < cursor) return@forEach
            output.append(input, cursor, match.range.first)
            val token = "$start${serial.toString(36)}$end"
            segments[token] = parsed
            output.append(token)
            cursor = match.range.last + 1
            serial++
        }
        if (segments.isEmpty()) return Prepared(input, emptyMap())
        output.append(input, cursor, input.length)
        return Prepared(output.toString(), segments)
    }

    fun styled(text: CharSequence, segments: Map<String, Style>): CharSequence {
        if (segments.isEmpty()) return text
        val builder = SpannableStringBuilder(text)
        for ((token, style) in segments) {
            var at = builder.indexOf(token)
            while (at >= 0) {
                builder.replace(at, at + token.length, style.text)
                val to = at + style.text.length
                style.color?.let {
                    builder.setSpan(ForegroundColorSpan(it), at, to, Spannable.SPAN_EXCLUSIVE_EXCLUSIVE)
                }
                if (style.scale != 1f) {
                    builder.setSpan(RelativeSizeSpan(style.scale), at, to, Spannable.SPAN_EXCLUSIVE_EXCLUSIVE)
                }
                at = builder.indexOf(token, to)
            }
        }
        return builder
    }

    private fun parse(input: String): Style? {
        var index = 0
        var color: Int? = null
        var scale = 1f
        val out = StringBuilder()
        var sawCommand = false

        fun fail(): Nothing? = null

        fun skipSpace() { while (index < input.length && input[index].isWhitespace()) index++ }

        fun group(): String? {
            skipSpace()
            if (index >= input.length || input[index] != '{') return null
            val from = ++index
            var depth = 1
            while (index < input.length) {
                when (input[index]) {
                    '{' -> depth++
                    '}' -> if (--depth == 0) {
                        val value = input.substring(from, index)
                        index++
                        return value
                    }
                }
                index++
            }
            return null
        }

        while (index < input.length) {
            val char = input[index]
            if (char == '\\') {
                index++
                val commandStart = index
                while (index < input.length && input[index].isLetter()) index++
                val command = input.substring(commandStart, index)
                when (command) {
                    "textcolor" -> {
                        val value = group()?.trim() ?: return fail()
                        val body = group() ?: return fail()
                        val nested = parse(body) ?: return fail()
                        color = parseColor(value) ?: return fail()
                        if (nested.color != null) color = nested.color
                        scale = nested.scale
                        out.append(nested.text)
                        sawCommand = true
                    }
                    "scriptsize" -> { scale = 0.75f; sawCommand = true }
                    "tiny" -> { scale = 0.55f; sawCommand = true }
                    "footnotesize" -> { scale = 0.85f; sawCommand = true }
                    "small" -> { scale = 0.9f; sawCommand = true }
                    "normalsize" -> { scale = 1f; sawCommand = true }
                    "large" -> { scale = 1.2f; sawCommand = true }
                    "Large" -> { scale = 1.44f; sawCommand = true }
                    "text" -> {
                        val body = group() ?: return fail()
                        out.append(unescape(body))
                        sawCommand = true
                    }
                    else -> return fail()
                }
            } else when (char) {
                '{' -> {
                    val body = group() ?: return fail()
                    val nested = parse(body) ?: return fail()
                    out.append(nested.text)
                    if (nested.color != null) color = nested.color
                    scale = nested.scale
                }
                '}' -> return fail()
                ' ' -> { out.append(' '); index++ }
                else -> { out.append(char); index++ }
            }
        }
        if (!sawCommand) return null
        val value = out.toString().trim()
        if (value.isEmpty()) return null
        return Style(value, color, scale)
    }

    private fun parseColor(raw: String): Int? {
        val value = raw.trim().removePrefix("#")
        if (value.length !in setOf(3, 6, 8) || value.any { it !in "0123456789abcdefABCDEF" }) return null
        val rgb = when (value.length) {
            3 -> value.map { "${it}${it}" }.joinToString("").toLong(16)
            6 -> value.toLong(16)
            else -> value.substring(0, 6).toLong(16)
        }
        return (0xFF000000L or rgb).toInt()
    }

    private fun unescape(value: String): String {
        val out = StringBuilder(value.length)
        var index = 0
        while (index < value.length) {
            if (value[index] == '\\' && index + 1 < value.length) {
                val next = value[index + 1]
                when (next) {
                    '\\', '{', '}', '%', '_', '&', '#', '$' -> { out.append(next); index += 2 }
                    else -> { out.append(value[index++]) }
                }
            } else out.append(value[index++])
        }
        return out.toString()
    }
}
