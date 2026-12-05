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
    @Test fun contextLimitRefusesWithoutTruncation() {
        val history=(1..199).map { ChatMessage(role="user",content="msg $it") }
        assertFalse(ChatPolicy.validContext(history));assertEquals(199,history.size)
        assertTrue(ChatPolicy.validContext(history.take(198)))
        assertFalse(ChatPolicy.validContext(listOf(ChatMessage(role="user",content="a".repeat(580001)))))
    }
    @Test fun fitContextDropsOldestTurnsAndKeepsTranscriptIntact() {
        val history=(1..300).map {
            ChatMessage(role=if(it%2==1)"user" else "assistant", content="m$it")
        }
        val fitted=ChatPolicy.fitContext(history)
        assertTrue(ChatPolicy.validContext(fitted))
        assertEquals(300,history.size)
        assertEquals("m300",fitted.last().content)
        assertEquals("user",fitted.first().role)
        assertTrue(fitted.size%2==0)
    }
    @Test fun fitContextTrimsOversizedSingleTurnWithoutTouchingLatestUserText() {
        val latest=ChatMessage(role="user",content="new question")
        val history=listOf(
            ChatMessage(role="user",content="old"),
            ChatMessage(role="assistant",content="x".repeat(700_000)),
            latest)
        val fitted=ChatPolicy.fitContext(history)
        assertTrue(ChatPolicy.validContext(fitted))
        assertEquals("new question",fitted.last().content)
        assertEquals(3,history.size)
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
