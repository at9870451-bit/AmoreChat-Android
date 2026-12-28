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
        assertEquals(messages.size * 2, result.size)
        messages.forEach { message ->
            val blocks = result.filter { it.message.id == message.id }
            assertEquals(listOf(RowKind.Content, RowKind.Actions), blocks.map { it.kind })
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

    @Test fun thinkingOwnsFirstBlockAndAttachmentOnlyKeepsItsOriginalActionsData() {
        val thinking = ChatMessage(id = "thinking", role = "assistant", content = "answer", reasoning = "reason".repeat(2000))
        val folded = rows(listOf(thinking))
        assertEquals(listOf(RowKind.Heading, RowKind.Content, RowKind.Actions), folded.map { it.kind })
        val open = rows(listOf(thinking), expanded = mapOf(thinking.id to true))
        assertEquals(RowKind.Heading, open.single { it.firstBlock }.kind)
        assertTrue(open.filter { it.kind == RowKind.Reasoning }.isNotEmpty())
        assertFalse(open.first { it.kind == RowKind.Content }.firstBlock)
        val hidden = rows(listOf(thinking), theme = bubble.operitSet("show_thinking_process", false))
        assertEquals(RowKind.Content, hidden.single { it.firstBlock }.kind)
        val file = Attachment(name = "synthetic.txt", mime = "text/plain", localPath = "/synthetic/attachment.txt", text = "retained")
        val attachmentOnly = ChatMessage(id = "file", role = "user", attachments = listOf(file))
        val actions = rows(listOf(attachmentOnly)).single()
        assertEquals(RowKind.Actions, actions.kind)
        assertTrue(actions.firstBlock)
        assertSame(attachmentOnly, actions.message)
        assertSame(file, actions.message.attachments.single())
        assertEquals(RowKind.Actions, rows(listOf(ChatMessage(role = "assistant", status = "streaming")), generating = true).single { it.firstBlock }.kind)
    }
}
