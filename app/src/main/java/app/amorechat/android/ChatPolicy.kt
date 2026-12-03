package app.amorechat.android

/** Pure policy: user action may create a new generation; opaque/provider failures never replay it. */
object ChatPolicy {
    fun mayRecover(server: Boolean, kind: String, exposed: Boolean, retried: Boolean, sameIdentity: Boolean): Boolean =
        server && kind == "unauthorized" && !exposed && !retried && sameIdentity
    fun outgoing(messages: List<ChatMessage>): List<ChatMessage> = messages.filter {
        it.role == "user" || (it.role == "assistant" && it.content.isNotBlank())
    }
    fun validContext(messages: List<ChatMessage>): Boolean =
        messages.size <= 198 && messages.sumOf { it.content.length.toLong() } <= 580_000L
    fun branch(session: ChatSession, userMessageId: String): ChatSession? {
        val index=session.messages.indexOfFirst { it.id==userMessageId && it.role=="user" }
        if(index<0)return null
        return ChatSession(title=session.title+" · 重新执行",messages=session.messages.take(index+1).map { it.copy(id=newId()) }, marketPrompt=session.marketPrompt)
    }
}
