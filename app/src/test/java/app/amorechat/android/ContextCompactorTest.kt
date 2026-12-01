package app.amorechat.android

import org.junit.Assert.*
import org.junit.Test

class ContextCompactorTest {
    private fun history(turns:Int=16)=(0 until turns).flatMap { i->listOf(
        ChatMessage(id="u$i",role="user",content="问$i"+"文".repeat(2000)),
        ChatMessage(id="a$i",role="assistant",content="答$i"+"文".repeat(2000))) }
    @Test fun shortHistoryAndLastSixTurnsAreProtected() {
        assertNull(ContextCompactor.plan(listOf(ChatMessage(role="user",content="hi")),null))
        val rows=history();val plan=ContextCompactor.plan(rows,null)!!
        assertTrue(plan.retained.size>=12)
        assertTrue(plan.retained.takeLast(12)==rows.takeLast(12))
        assertTrue(plan.source.all { it.status=="done" })
        assertTrue(ContextCompactor.tokens(ContextCompactor.prompt(plan))<40000)
        assertEquals(rows.size,plan.source.size+plan.retained.size)
    }
    @Test fun cacheReuseDoesNotChargeSameRegenerationTwiceAndSummaryIsUntrustedAssistant() {
        val rows=history();val first=ContextCompactor.plan(rows,null)!!
        val state=CompactionState("只保留事实",first.covered,first.digest,first.latestUser)
        assertTrue(ContextCompactor.valid(state,rows))
        val reused=ContextCompactor.plan(rows,state)!!
        assertEquals(state,reused.cached)
        val request=reused.request(state)
        assertEquals("assistant",request.first().role)
        assertTrue(request.first().content.contains(ContextCompactor.HEADER))
        assertEquals(rows.takeLast(12),request.takeLast(12))
        assertEquals(32,rows.size)
    }
    @Test fun changedSourceDuplicateIdsAndPartialTurnsInvalidateCache() {
        val rows=history();val plan=ContextCompactor.plan(rows,null)!!
        val state=CompactionState("safe summary",plan.covered,plan.digest,plan.latestUser)
        assertFalse(ContextCompactor.valid(state,rows.mapIndexed { i,m->if(i==0)m.copy(content="edited") else m }))
        assertFalse(ContextCompactor.valid(state,rows+rows.first()))
        assertFalse(ContextCompactor.valid(state.copy(coveredIds=state.coveredIds.dropLast(1)),rows))
        assertFalse(ContextCompactor.valid(state.copy(summary="x".repeat(4001)),rows))
    }
    @Test fun failedAndVisibleAttachmentTurnsRemainInOriginalOrder() {
        val rows=history().mapIndexed { i,m->when(i) {
            0->m.copy(attachments=listOf(Attachment(name="x",mime="image/png",localPath="never-read")))
            2->m.copy(status="failed")
            else->m
        } }
        val plan=ContextCompactor.plan(rows,null)!!
        assertTrue(plan.retained.containsAll(rows.take(4)))
        assertEquals(rows.filter { it.id !in plan.covered },plan.retained)
        assertEquals(rows.filter { it.id in plan.covered },plan.source)
    }
    @Test fun giantSingleTurnIsNeverSilentlyCutOrSkipped() {
        val rows=history(8).mapIndexed { i,m->if(i==0)m.copy(content="文".repeat(100000)) else m }
        assertNull(ContextCompactor.plan(rows,null))
        assertEquals(100000,rows.first().content.length)
    }
}
