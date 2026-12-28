package app.amorechat.android

import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test

class OperitSummaryPromptTest {
    private val model=ModelProfile(id="stable-local",name="Synthetic",baseUrl="https://example.invalid/v1",model="synthetic")
    private fun pair(n: Int)=listOf(ChatMessage(id="u$n",role="user",content="question-$n"),ChatMessage(id="a$n",role="assistant",content="answer-$n"))
    @Test fun previousSummaryAndOnlyIncrementalHistoryAreUntrustedUserData() {
        val first=pair(1);val p=ContextCompactor.plan(first,null,manual=true)!!
        val prior="prior facts\n${OperitSummaryPrompt.REVIEW_MARKER}\nold review must not be nested"
        val cache=CompactionState(prior,p.covered,p.digest,p.latestUser,p.revisionIds,p.revisionDigest)
        val file=Attachment(name="source.txt",mime="text/plain",text="EXTRACTED_ATTACHMENT_SOURCE")
        val delta=pair(2).mapIndexed { i,m -> if(i==0)m.copy(attachments=listOf(file)) else m }
        val plan=ContextCompactor.plan(first+delta,cache,manual=true)!!
        assertEquals(delta,plan.source)
        val rules=SummaryRules(customRules="custom-rule",sections=listOf(SummarySection("core_task","custom-title","custom-instruction")))
        val messages=OperitSummaryPrompt.messages(plan,rules)
        assertEquals(listOf("system","user"),messages.map { it.role })
        assertTrue(messages[0].content.contains("custom-instruction"));assertTrue(messages[0].content.contains("custom-rule"))
        assertFalse(messages[0].content.contains("prior facts"));assertFalse(messages[0].content.contains("EXTRACTED_ATTACHMENT_SOURCE"))
        assertTrue(messages[1].content.contains("prior facts"));assertTrue(messages[1].content.contains("question-2"))
        assertTrue(messages[1].content.contains("EXTRACTED_ATTACHMENT_SOURCE"))
        assertFalse(messages[1].content.contains("question-1"));assertFalse(messages[1].content.contains("old review must not be nested"))
        val text=OperitSummaryPrompt.finish("merged facts",plan,rules)
        assertTrue(text.contains("question-1"));assertTrue(text.contains("question-2"))
        assertFalse(text.contains("old review must not be nested"))
        assertEquals(1,Regex(OperitSummaryPrompt.REVIEW_MARKER).findAll(text).count())
        assertEquals("merged facts",OperitSummaryPrompt.finish("<think>hidden</think>merged facts",plan,rules.copy(dialogueReview=false)))
    }
    @Test fun allFourStructuredSectionsAreAvailableAndUnknownPreferencesSurvive() {
        val rules=SummaryRules()
        val instructions=OperitSummaryPrompt.instructions(rules)
        assertEquals(listOf("core_task","interaction","progress","key_info"),OperitSummaryPrompt.defaults.map { it.id })
        OperitSummaryPrompt.defaults.forEach { assertTrue(instructions.contains(it.title)) }
        val raw=SummaryPreferences.save("{\"future\":{\"preserved\":true}}",model,SummarySettings(contextKi=512,threshold=.8))
        assertEquals(.8,SummaryPreferences.settings(raw,model).threshold,0.0)
        assertEquals(512*1024,SummaryPreferences.settings(raw,model).capacity)
        val saved=SummaryPreferences.saveRules(raw,SummaryRules(sections=OperitSummaryPrompt.defaults,dialogueReview=false,dialogueReviewTitle="review"))
        assertTrue(JSONObject(saved).getJSONObject("future").getBoolean("preserved"))
        assertEquals(4,SummaryPreferences.rules(saved).sections.size)
        assertFalse(SummaryPreferences.rules(saved).dialogueReview)
        val renamed=model.copy(name="new label",model="changed alias")
        assertEquals(.8,SummaryPreferences.settings(saved,renamed).threshold,0.0)
        val a=model.copy(id="server:12",server=true,stableModel="stable-provider-model")
        assertEquals(SummaryPreferences.modelKey(a),SummaryPreferences.modelKey(a.copy(id="server:99")))
    }
}
