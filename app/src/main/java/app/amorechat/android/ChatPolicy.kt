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
    fun validContext(messages: List<ChatMessage>): Boolean =
        messages.size <= 198 && messages.sumOf { it.content.length.toLong() } <= 580_000L
    fun branch(session: ChatSession, userMessageId: String): ChatSession? {
        val index=session.messages.indexOfFirst { it.id==userMessageId && it.role=="user" }
        if(index<0)return null
        return ChatSession(title=session.title+" · 重新执行",messages=session.messages.take(index+1).map { it.copy(id=newId()) }, marketPrompt=session.marketPrompt)
    }
}

internal fun ChatMessage.replyVersion() = ReplyVersion(content, reasoning, createdAt, status, failure,
    attachments, sources, vote, reasoningMillis)
