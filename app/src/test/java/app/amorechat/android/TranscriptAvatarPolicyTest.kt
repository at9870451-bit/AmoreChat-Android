package app.amorechat.android

import org.junit.Assert.*
import org.junit.Test

class TranscriptAvatarPolicyTest {
    private val bubble = ThemeConfig().operitSet("chat_style", "bubble")
    private fun rows(messages: List<ChatMessage>, theme: ThemeConfig = bubble,
                     expanded: Map<String, Boolean> = emptyMap(), generating: Boolean = false) =
        transcriptRows(messages, expanded, fold = true, generating = generating, o = theme.operit)

    @Test fun cursorOnlyShowsTheSideWithACustomAvatarAndOffAlwaysWins() {
        val cursor = ThemeConfig().operitSet("chat_style", "cursor")
        assertFalse(operitMessageLayout(true, cursor.operit).showAvatar)
        assertFalse(operitMessageLayout(false, cursor.operit).showAvatar)
        for (user in listOf(true, false)) {
            val key = if (user) "custom_user_avatar_uri" else "custom_ai_avatar_uri"
            val custom = cursor.operitSet(key, "operitasset://00000000-0000-4000-8000-000000000001.png")
            assertTrue(operitMessageLayout(user, custom.operit).showAvatar)
            assertFalse(operitMessageLayout(!user, custom.operit).showAvatar)
            assertFalse(operitMessageLayout(user, custom.operitSet("bubble_show_avatar", false).operit).showAvatar)
            assertTrue(operitMessageLayout(user, bubble.operit).showAvatar)
            assertFalse(operitMessageLayout(user, bubble.operitSet("bubble_show_avatar", false).operit).showAvatar)
        }
        assertEquals(OperitMessageLayout(false, false, false), operitMessageLayout(true, ThemeConfig().operit))
        assertEquals(OperitMessageLayout(false, false, false), operitMessageLayout(false, ThemeConfig().operit))
        val names = bubble.operitSet("show_user_name", false).operitSet("show_role_name", true)
        assertFalse(operitMessageLayout(true, names.operit).showName)
        assertTrue(operitMessageLayout(false, names.operit).showName)
    }

    @Test fun everyConsecutiveMessageOwnsOneIdentityWithoutAnExtraLazyRow() {
        val messages = listOf("user", "user", "assistant", "assistant").mapIndexed { i, role ->
            ChatMessage(id = "message-$i", role = role, content = "short")
        }
        val result = rows(messages)
        messages.forEach { message ->
            val blocks = result.filter { it.message.id == message.id }
            // 非末条用户消息操作行无内容，不留空行；助手保留操作行。
            assertEquals(
                if (message.role == "user") listOf(RowKind.Content)
                else listOf(RowKind.Content, RowKind.Actions),
                blocks.map { it.kind })
            assertTrue(blocks.first().firstBlock)
            assertEquals(1, blocks.count { it.firstBlock })
        }
    }

    @Test fun longMessageKeepsExactSlicesAndDoesNotRepeatIdentityAtWindowTail() {
        val source = "a".repeat(TEXT_SLICE_CHARS - 1) + "🙂" + "body\n".repeat(TEXT_SLICE_CHARS * 10)
        for (role in listOf("user", "assistant")) {
            val message = ChatMessage(id = role, role = role, content = source)
            val result = rows(listOf(message))
            val body = result.filter { it.kind == RowKind.Content }
            assertEquals(textSlices(source).map { it.first to it.last + 1 }, body.map { it.start to it.end })
            assertEquals(source, body.joinToString("") { source.substring(it.start, it.end) })
            assertTrue(body.all { it.end - it.start <= TEXT_SLICE_CHARS })
            assertEquals(result.size, result.map { it.key }.distinct().size)
            assertEquals(1, result.count { it.firstBlock })
            assertTrue(result.size > TRANSCRIPT_WINDOW_ROWS)
            assertTrue(result.takeLast(TRANSCRIPT_WINDOW_ROWS).none { it.firstBlock })
            val streamed = rows(listOf(message.copy(content = source + " streamed")), generating = true)
            assertEquals(result.first().key, streamed.first().key)
            assertEquals(1, streamed.count { it.firstBlock })
        }
    }

    @Test fun thinkingRowDefaultOffAndCustomDisplayOptionTurnsItOn() {
        val thinking = ChatMessage(id = "thinking", role = "assistant", content = "answer", reasoning = "reason".repeat(2000))
        // 默认关：不显示思考行。
        assertFalse(ThemeConfig().operit.b("show_thinking_process"))
        val folded = rows(listOf(thinking))
        assertEquals(listOf(RowKind.Content, RowKind.Actions), folded.map { it.kind })
        assertEquals(RowKind.Content, folded.single { it.firstBlock }.kind)
        // 自定义显示选项开了才显示：折叠只出标题，展开出思考正文。
        val on = bubble.operitSet("show_thinking_process", true)
        assertEquals(listOf(RowKind.Heading, RowKind.Content, RowKind.Actions),
            rows(listOf(thinking), theme = on).map { it.kind })
        val open = rows(listOf(thinking), theme = on, expanded = mapOf(thinking.id to true))
        assertEquals(RowKind.Heading, open.first().kind)
        assertTrue(open.any { it.kind == RowKind.Reasoning })
        assertEquals(RowKind.Heading, open.single { it.firstBlock }.kind)
        // 显示选项里有思考与网页两个开关，网页默认开。
        assertTrue(operitDisplayOptions.any { it.first == "show_thinking_process" })
        assertTrue(operitDisplayOptions.any { it.first == "show_web_sources" })
        assertTrue(ThemeConfig().operit.b("show_web_sources"))
        val file = Attachment(name = "synthetic.txt", mime = "text/plain", localPath = "/synthetic/attachment.txt", text = "retained")
        val attachmentOnly = ChatMessage(id = "file", role = "user", attachments = listOf(file))
        val actions = rows(listOf(attachmentOnly)).single()
        assertEquals(RowKind.Actions, actions.kind)
        assertTrue(actions.firstBlock)
        assertSame(attachmentOnly, actions.message)
        assertSame(file, actions.message.attachments.single())
        assertEquals(RowKind.Actions, rows(listOf(ChatMessage(role = "assistant", status = "streaming")), generating = true).single { it.firstBlock }.kind)
    }

    @Test fun hiddenControlsLeaveNoEmptyRows() {
        val audio = Attachment(name = "voice.mp3", mime = "audio/mpeg", localPath = "/synthetic/voice.mp3")
        // 语音消息正文不渲染：只剩语音条所在操作行，身份落在该行，不留空内容行。
        for (role in listOf("user", "assistant")) {
            val voice = ChatMessage(id = "voice-$role", role = role, content = "answer",
                status = "done", attachments = listOf(audio))
            val result = rows(listOf(voice))
            assertEquals(listOf(RowKind.Actions), result.map { it.kind })
            assertTrue(result.single().firstBlock)
        }
        // 思考关（默认）+ 无网页/元数据时，助手只剩正文+操作行。
        val plain = ChatMessage(id = "plain", role = "assistant", content = "answer", reasoning = "hidden")
        assertEquals(listOf(RowKind.Content, RowKind.Actions), rows(listOf(plain)).map { it.kind })
    }

    @Test fun voicePendingShowsOnlyTypingDotsRow() {
        val pending = ChatMessage(id = "voice", role = "assistant", content = "answer",
            status = "streaming", voiceReply = true)
        val result = rows(listOf(pending), generating = true)
        assertEquals(listOf(RowKind.Typing), result.map { it.kind })
        assertTrue(result.single().firstBlock)
    }
}
