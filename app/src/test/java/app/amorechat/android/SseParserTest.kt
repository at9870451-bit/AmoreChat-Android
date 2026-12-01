package app.amorechat.android

import kotlinx.coroutines.runBlocking
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test

class SseParserTest {
    private fun chunk(text: String = "", reasoning: String = "", finish: String? = null): String {
        val delta = JSONObject().put("content", text).put("reasoning_content", reasoning)
        val choice = JSONObject().put("index", 0).put("delta", delta).put("finish_reason", finish ?: JSONObject.NULL)
        return JSONObject().put("choices", org.json.JSONArray().put(choice)).toString()
    }
    private suspend fun parse(raw: String, packet: Int = 7): List<ChatEvent> {
        val events = mutableListOf<ChatEvent>()
        val completion = CompletionParser(true) { events.add(it) }
        val parser = SseParser { completion.frame(it) }
        val bytes = raw.toByteArray(Charsets.UTF_8)
        for (part in bytes.toList().chunked(packet)) parser.feed(part.toByteArray())
        parser.finish(); completion.finish()
        return events
    }
    private fun fails(kind: String, block: suspend () -> Unit) = runBlocking {
        try { block(); fail("Expected fixed local failure: $kind") }
        catch (e: AppFailure) { assertEquals(kind, e.kind); assertNull(e.cause) }
    }

    @Test fun everyByteBoundaryPreservesChineseEmojiAndCrLf() = runBlocking {
        val s = "\uFEFF: heartbeat\r\ndata: ${chunk("你好🌏", "思考🧠")}\r\n\r\ndata: ${chunk(finish = "stop")}\r\n\r\ndata: [DONE]\r\n\r\n"
        for (packet in 1..11) {
            val events = parse(s, packet)
            assertEquals("你好🌏", events.filterIsInstance<ChatEvent.Text>().joinToString("") { it.value })
            assertEquals("思考🧠", events.filterIsInstance<ChatEvent.Reasoning>().joinToString("") { it.value })
            assertEquals(ChatEvent.Completed("stop"), events.last())
        }
    }
    @Test fun multilineDataAndBareCrAreValid() = runBlocking {
        val events = parse("data: {\rdata: \"choices\":[{\"delta\":{\"content\":\"ok\"},\"finish_reason\":\"stop\"}]}\r\r")
        assertEquals(ChatEvent.Completed("stop"), events.last())
    }
    @Test fun emptyAndRoleOnlyStreamsNeverComplete() {
        fails("incomplete") { parse("") }
        fails("incomplete") { parse("data: [DONE]\n\n") }
        fails("incomplete") { parse("data: {\"choices\":[{\"delta\":{\"role\":\"assistant\"}}]}\n\n") }
        fails("empty") { parse("data: ${chunk(finish = "stop")}\n\ndata: [DONE]\n\n") }
        fails("empty") { parse("data: ${chunk(" \n\t", finish = "stop")}\n\n") }
    }
    @Test fun realReasoningAloneAllowsStop() = runBlocking {
        val events = parse("data: ${chunk(reasoning = "实际思考", finish = "stop")}\n\n")
        assertEquals(ChatEvent.Completed("stop"), events.last())
    }
    @Test fun bodyWithoutTerminalAndTruncatedTerminalFail() {
        fails("incomplete") { parse("data: ${chunk("partial")}\n\n") }
        fails("incomplete") { parse("data: ${chunk("partial")}\n\ndata: ${chunk(finish = "stop")}\n") }
    }
    @Test fun realFilterLengthAndToolTerminalAreNotInventedStop() = runBlocking {
        for (reason in listOf("length", "content_filter", "tool_calls")) {
            assertEquals(ChatEvent.Completed(reason), parse("data: ${chunk(finish = reason)}\n\ndata: [DONE]\n\n").last())
        }
    }
    @Test fun unknownOrContradictoryTerminalFails() {
        fails("protocol") { parse("data: ${chunk("ok", finish = "unknown")}\n\n") }
        fails("protocol") { parse("data: ${chunk("ok", finish = "stop")}\n\ndata: ${chunk("extra")}\n\n") }
        fails("protocol") { parse("data: ${chunk("ok", finish = "stop")}\n\ndata: [DONE]\n\ndata: ${chunk("extra")}\n\n") }
    }
    @Test fun jsonFallbackRequiresRealBodyAndTerminal() = runBlocking {
        val events = mutableListOf<ChatEvent>()
        val completion = CompletionParser(true) { events.add(it) }
        completion.json(jsonObject("{\"choices\":[{\"message\":{\"content\":\"正文\",\"reasoning\":\"思考\"},\"finish_reason\":\"length\"}]}"))
        completion.finish()
        assertEquals(listOf(ChatEvent.Text("正文"), ChatEvent.Reasoning("思考"), ChatEvent.Completed("length")), events)
        fails("empty") { CompletionParser(true) {}.also { it.json(jsonObject(chunk(finish = "stop"))); it.finish() } }
    }
    @Test fun refusalAndSseErrorsCannotBecomeSuccess() {
        fails("refusal") { parse("data: {\"choices\":[{\"delta\":{\"refusal\":\"synthetic refusal\"},\"finish_reason\":\"stop\"}]}\n\n") }
        fails("quota") { parse("event: error\ndata: {\"error\":{\"code\":\"QUOTA_EXCEEDED\",\"message\":\"NEVER_RELAY\"}}\n\n") }
        fails("protocol") { parse("data: ${chunk("partial")}\n\ndata: {\"error\":{\"code\":\"UPSTREAM_ERROR\"}}\n\n") }
    }
    @Test fun citationsAndAnnotationsAreDeduplicatedAndSanitized() = runBlocking {
        val root = jsonObject(chunk("ok", finish = "stop"))
        root.put("citations", org.json.JSONArray().put("https://example.com/a").put("javascript:bad").put("https://user:pw@example.com/"))
        root.put("sources", org.json.JSONArray().put(JSONObject().put("url", "https://example.com/a").put("title", "引用")))
        val events = parse("data: $root\n\n")
        val sources = events.filterIsInstance<ChatEvent.Sources>().last().value
        assertEquals(listOf(WebSource("引用", "https://example.com/a")), sources)
    }
    @Test fun invalidUtf8IsRejectedWithoutReplacement() = runBlocking {
        val parser = SseParser { fail("Invalid UTF-8 cannot emit") }
        try { parser.feed(byteArrayOf(100, 97, 116, 97, 58, 32, 0xc3.toByte(), 0x28, 10)); fail("Expected invalid UTF-8") }
        catch (e: AppFailure) { assertEquals("protocol", e.kind) }
    }
    @Test fun boundedLineAndDepth() {
        fails("too_large") { SseParser {}.feed(ByteArray(SseParser.MAX_LINE + 1) { 65 }) }
        fails("protocol") { jsonObject("{\"x\":" + "[".repeat(66) + "0" + "]".repeat(66) + "}") }
    }
    @Test fun strictJsonRejectsPermissiveAndroidSyntaxAndTrailingData() {
        for (text in listOf("{unquoted:1}", "{'x':1}", "{\"x\":01}", "{\"x\":true,}", "{}{}", "{\"x\":NaN}", "{\"x\":1;}", "{\"x\":\"\\q\"}")) {
            fails("protocol") { jsonObject(text) }
        }
        assertEquals(1, jsonObject("{\"x\":1,\"ok\":true,\"null\":null}").getInt("x"))
    }
    @Test fun htmlEvenUnderSseMimeIsGateway() {
        fails("gateway") { parse("<!doctype html><html>synthetic challenge</html>\n") }
    }
}
