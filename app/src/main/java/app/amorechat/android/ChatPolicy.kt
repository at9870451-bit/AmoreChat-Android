package app.amorechat.android

/** Only the selected reply is eligible for context. Older versions stay on the device. */
object ChatPolicy {
    fun outgoing(messages: List<ChatMessage>): List<ChatMessage> = messages.mapNotNull {
        if (it.role == "user" || (it.role == "assistant" && it.content.isNotBlank())) {
            if (it.otherReplyVersions.isEmpty()) it else it.copy(otherReplyVersions = emptyList(), replyVersionIndex = 0)
        } else null
    }

    internal fun canRegenerate(messages: List<ChatMessage>, messageId: String): Boolean =
        messages.lastOrNull()?.let { it.id == messageId && it.role == "assistant" && it.status != "streaming" } == true &&
            messages.getOrNull(messages.lastIndex - 1)?.role == "user"

    private fun ChatMessage.allReplyVersions() = otherReplyVersions.toMutableList().apply {
        add(replyVersionIndex, replyVersion())
    }

    internal fun nextReply(message: ChatMessage): ChatMessage {
        val previous = message.allReplyVersions()
        return ChatMessage(id = message.id, role = "assistant", status = "streaming",
            otherReplyVersions = previous, replyVersionIndex = previous.size)
    }

    internal fun selectReply(message: ChatMessage, index: Int): ChatMessage? {
        if (index == message.replyVersionIndex || index !in 0 until message.replyVersionCount) return null
        val versions = message.allReplyVersions()
        val selected = versions.removeAt(index)
        return message.copy(content = selected.content, reasoning = selected.reasoning, createdAt = selected.createdAt,
            status = selected.status, failure = selected.failure, attachments = selected.attachments, sources = selected.sources,
            vote = selected.vote, reasoningMillis = selected.reasoningMillis, otherReplyVersions = versions, replyVersionIndex = index)
    }
    const val MAX_CONTEXT_MESSAGES = 198
    const val MAX_CONTEXT_CHARS = 580_000L

    fun validContext(messages: List<ChatMessage>): Boolean =
        messages.size <= MAX_CONTEXT_MESSAGES && messages.sumOf { it.content.length.toLong() } <= MAX_CONTEXT_CHARS

    /**
     * Local hard fit. The archive is never mutated: only the request copy is
     * trimmed, dropping the oldest complete turns until the limits hold. A turn is
     * always a user message plus everything after it, so the wire history can
     * never start with an orphan assistant reply.
     */
    fun fitContext(messages: List<ChatMessage>): List<ChatMessage> {
        if (validContext(messages)) return messages
        val starts = messages.indices.filter { messages[it].role == "user" }
        for (start in starts) {
            val slice = messages.subList(start, messages.size)
            if (validContext(slice)) return slice.toList()
        }
        // Only the final turn is left but it is still too large: keep the newest
        // user message and shave the oldest oversized replies inside that turn.
        val lastStart = starts.lastOrNull() ?: return messages.takeLast(MAX_CONTEXT_MESSAGES)
        val turn = messages.subList(lastStart, messages.size).toMutableList()
        while (turn.size > MAX_CONTEXT_MESSAGES) turn.removeAt(1)
        var overflow = turn.sumOf { it.content.length.toLong() } - MAX_CONTEXT_CHARS
        var index = 1
        while (overflow > 0 && index < turn.size) {
            val item = turn[index]
            val room = (item.content.length.toLong() - overflow).coerceAtLeast(0L).toInt()
            if (room <= 0) { turn.removeAt(index); overflow = turn.sumOf { it.content.length.toLong() } - MAX_CONTEXT_CHARS }
            else {
                turn[index] = item.copy(content = item.content.take(room) + "\n…（较早内容已在本机保留，未随本次请求发送）")
                overflow = turn.sumOf { it.content.length.toLong() } - MAX_CONTEXT_CHARS
                index++
            }
        }
        // The newest user text is never modified; it is the current request.
        return turn
    }
    fun branch(session: ChatSession, userMessageId: String): ChatSession? {
        val index=session.messages.indexOfFirst { it.id==userMessageId && it.role=="user" }
        if(index<0)return null
        return ChatSession(title=session.title+" · 重新执行",messages=session.messages.take(index+1).map { it.copy(id=newId()) }, marketPrompt=session.marketPrompt)
    }
}

internal fun ChatMessage.replyVersion() = ReplyVersion(content, reasoning, createdAt, status, failure,
    attachments, sources, vote, reasoningMillis)
