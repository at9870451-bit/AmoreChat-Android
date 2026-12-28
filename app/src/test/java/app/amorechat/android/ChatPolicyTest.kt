package app.amorechat.android

import org.junit.Assert.*
import org.junit.Test

class ChatPolicyTest {
    @Test fun outgoingPreservesUserHistoryAndPartialAnswersButNotReasoningOrEmptyFailedRows() {
        val input=listOf(ChatMessage(role="user",content="q"),ChatMessage(role="assistant",content="",status="failed"),ChatMessage(role="assistant",content="prefix",reasoning="private thought",status="failed"))
        val out=ChatPolicy.outgoing(input)
        assertEquals(listOf(input[0],input[2]),out)
        assertEquals(3,input.size)
    }
    @Test fun outgoingRetainsLongTurnsAndEveryEligibleMessage() {
        val history = (1..300).map { ChatMessage(role=if (it % 2 == 0) "assistant" else "user", content="row $it") } +
            ChatMessage(role="user", content="文".repeat(600_001))
        assertEquals(history, ChatPolicy.outgoing(history))
    }
    @Test fun reexecuteCreatesIndependentBranchAndLeavesOriginalUnchanged() {
        val first=ChatMessage(role="user",content="first")
        val second=ChatMessage(role="assistant",content="answer")
        val third=ChatMessage(role="user",content="last")
        val source=ChatSession(title="original",messages=listOf(first,second,third))
        val branch=ChatPolicy.branch(source,first.id)!!
        assertNotEquals(source.id,branch.id);assertEquals(1,branch.messages.size)
        assertNotEquals(first.id,branch.messages.first().id)
        assertEquals("first",branch.messages.first().content)
        assertEquals(3,source.messages.size)
        assertNull(ChatPolicy.branch(source,second.id));assertNull(ChatPolicy.branch(source,"unknown"))
    }
}
