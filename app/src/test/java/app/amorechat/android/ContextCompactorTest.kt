package app.amorechat.android

import org.junit.Assert.*
import org.junit.Test

class ContextCompactorTest {
    private fun history(turns:Int=16)=(0 until turns).flatMap { i->listOf(
        ChatMessage(id="u$i",role="user",content="问$i"+"文".repeat(2000)),
        ChatMessage(id="a$i",role="assistant",content="答$i"+"文".repeat(2000))) }
    private fun cache(plan: ContextCompactor.Plan, text: String = "只保留事实") =
        CompactionState(text, plan.covered, plan.digest, plan.latestUser, plan.revisionIds, plan.revisionDigest)

    @Test fun defaultsDoubleBoundaryAndUserCountMatchOperit() {
        val defaults=SummarySettings()
        assertEquals(64*1024,defaults.capacity)
        assertEquals(200*1024,defaults.copy(maxMode=true).capacity)
        assertEquals(512*1024,defaults.copy(contextKi=512).checked().capacity)
        assertEquals(8,ContextCompactor.tokens("中文abcdefghijabcdefghij"))
        val boundary=defaults.copy(contextKi=5,threshold=.8,byCount=false)
        assertFalse(ContextCompactor.shouldGenerateSummary(boundary,4095,99))
        assertTrue(ContextCompactor.shouldGenerateSummary(boundary,4096,0))
        assertFalse(ContextCompactor.shouldGenerateSummary(defaults,0,15))
        assertTrue(ContextCompactor.shouldGenerateSummary(defaults,0,16))
        assertFalse(ContextCompactor.shouldGenerateSummary(defaults.copy(enabled=false),100000,99))
        val tiny=history().map { it.copy(content="hi") }
        assertNull(ContextCompactor.plan(tiny.take(30),null))
        assertNotNull(ContextCompactor.plan(tiny,null))
    }
    @Test fun latestUserIsRetainedAndOriginalHistoryIsNeverMutated() {
        val rows=history()+ChatMessage(id="latest",role="user",content="new request")
        val original=rows.toList();val plan=ContextCompactor.plan(rows,null)!!
        assertEquals(rows.dropLast(1),plan.source)
        assertEquals(rows.takeLast(1),plan.retained)
        assertEquals(original,rows)
        assertEquals(rows,plan.source+plan.retained)
    }
    @Test fun cachedSummaryReusesSameUserButDisabledMeansFullHistory() {
        val rows=history();val first=ContextCompactor.plan(rows,null)!!;val state=cache(first)
        assertTrue(ContextCompactor.valid(state,rows))
        assertEquals(state,ContextCompactor.plan(rows,state)!!.cached)
        val runtime=ContextCompactor.runtime(rows,state)
        assertEquals("user",runtime.first().role)
        assertTrue(runtime.first().content.contains(ContextCompactor.HEADER))
        assertEquals(rows,ContextCompactor.runtime(rows,state,SummarySettings(enabled=false)))
        assertNull(ContextCompactor.plan(rows,state,SummarySettings(enabled=false),manual=true))
        assertEquals(state,ContextCompactor.plan(rows+ChatMessage(role="user",content="new"),state,allowNew=false)!!.cached)
    }
    @Test fun changedDeletedReorderedOrLiveSourceInvalidatesCache() {
        val rows=history();val plan=ContextCompactor.plan(rows,null)!!;val state=cache(plan)
        val edited=rows.mapIndexed { i,m->if(i==0)m.copy(content="edited") else m }
        assertFalse(ContextCompactor.valid(state,edited))
        assertFalse(ContextCompactor.sourceStillMatches(plan,edited))
        assertFalse(ContextCompactor.valid(state,rows.drop(1)))
        assertFalse(ContextCompactor.valid(state,rows.reversed()))
        assertFalse(ContextCompactor.valid(state,rows+rows.first()))
        assertFalse(ContextCompactor.valid(state.copy(summary="x".repeat(ContextCompactor.MAX_SUMMARY+1)),rows))
        assertNull(ContextCompactor.plan(rows.mapIndexed { i,m->if(i==3)m.copy(status="streaming") else m },null,manual=true))
    }
    @Test fun oldFailedReplyDoesNotPermanentlyBlockAutomaticOrManualSummary() {
        val rows=history().mapIndexed { i,m->if(i==3)m.copy(status="failed",content="partial result") else m }
        val auto=ContextCompactor.plan(rows,null)!!
        assertEquals(rows,auto.source)
        assertNotNull(ContextCompactor.plan(rows,null,manual=true))
        assertTrue(OperitSummaryPrompt.data(auto).contains("assistant [failed]: partial result"))
        assertEquals("partial result",rows[3].content)
    }
    @Test fun unextractedAttachmentAndAllLaterHistoryRemainVisible() {
        val rows=history().mapIndexed { i,m->if(i==4)m.copy(attachments=listOf(Attachment(name="photo",mime="image/png",localPath="never-read"))) else m }
        val plan=ContextCompactor.plan(rows,null)!!
        assertEquals(rows.take(4),plan.source)
        assertEquals(rows.drop(4),plan.retained)
        assertEquals(plan.retained,ContextCompactor.runtime(rows,cache(plan)).drop(1))
        assertNull(ContextCompactor.plan(rows.drop(4),null,manual=true))
    }
    @Test fun giantTurnIsSummarizedWithoutSilentlyTruncatingInput() {
        val rows=history(1).mapIndexed { i,m->if(i==0)m.copy(content="文".repeat(100000)) else m }
        val plan=ContextCompactor.plan(rows,null)!!
        assertEquals(rows,plan.source)
        assertTrue(OperitSummaryPrompt.data(plan).contains("文".repeat(100000)))
        assertEquals(100000,rows.first().content.length)
    }
}
