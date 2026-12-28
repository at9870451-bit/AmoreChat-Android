package app.amorechat.android

import kotlinx.coroutines.*
import kotlinx.coroutines.test.*
import org.junit.Assert.*
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class OperitSummaryCoordinatorTest {
    private val model=ModelProfile(id="local",name="Synthetic",baseUrl="https://example.invalid/v1",model="synthetic")
    private fun rows()=(0 until 16).flatMap { i -> listOf(
        ChatMessage(id="u$i",role="user",content="question $i "+"x".repeat(1000)),
        ChatMessage(id="a$i",role="assistant",content="answer $i "+"x".repeat(1000))) }
    private class Engine: ChatEngine {
        val requests=mutableListOf<ChatRequest>()
        var cancels=0;var inFlight=0;var maximum=0
        var action: suspend (Int,suspend (ChatEvent)->Unit)->Unit = { _,emit ->
            emit(ChatEvent.Text("concise summary"));emit(ChatEvent.Completed("stop")) }
        override suspend fun stream(request: ChatRequest, credential: String, onEvent: suspend (ChatEvent)->Unit) {
            requests+=request;inFlight++;maximum=maxOf(maximum,inFlight)
            try { action(requests.size,onEvent) } finally { inFlight-- }
        }
        override fun cancel() { cancels++ }
    }
    private inner class Fixture(scope: CoroutineScope) {
        var session=ChatSession(id="s",messages=rows())
        var selected="s";var epoch=0L
        var getCredential: suspend (ModelProfile)->String = { "synthetic" }
        var calls=0;var text="";var running=false
        val engine=Engine()
        val preferences=Preferences(summaryJson=SummaryPreferences.saveRules("",SummaryRules(dialogueReview=false)))
        val coordinator=OperitSummaryCoordinator(scope,engine,{ id -> session.takeIf { it.id==id } },{ selected },
            { getCredential(it) },{ _,cache -> calls++;session=session.copy(compaction=cache) },
            { _,value,active -> text=value;running=active },{ epoch })
        fun start(manual: Boolean=false) = coordinator.start("s",session.messages,model,listOf(model),preferences,manual)
    }
    @Test fun cancelRestartWaitsForOldTransportAndOldFinallyCannotClearNewJob()=runTest {
        val f=Fixture(this);val release=CompletableDeferred<Unit>();val second=CompletableDeferred<Unit>()
        f.engine.action={ call,emit ->
            if(call==1) try { awaitCancellation() } finally { withContext(NonCancellable) { release.await() } }
            else { second.await();emit(ChatEvent.Text("fresh summary"));emit(ChatEvent.Completed("stop")) }
        }
        f.start();runCurrent();assertEquals(1,f.engine.requests.size)
        f.coordinator.cancel();f.start(manual=true);runCurrent()
        assertEquals(1,f.engine.requests.size);assertTrue(f.running)
        release.complete(Unit);runCurrent()
        assertEquals(2,f.engine.requests.size);assertTrue(f.running);assertEquals(1,f.engine.maximum)
        f.coordinator.clear("s");val cleared=f.text
        second.complete(Unit);advanceUntilIdle()
        assertEquals(0,f.calls);assertFalse(f.running);assertEquals(cleared,f.text)
    }
    @Test fun repeatedCancelOfQueuedStartCannotBypassTransportMutex()=runTest {
        val f=Fixture(this);val release=CompletableDeferred<Unit>()
        f.engine.action={ call,emit ->
            if(call==1) try { awaitCancellation() } finally { withContext(NonCancellable) { release.await() } }
            else { emit(ChatEvent.Text("current summary"));emit(ChatEvent.Completed("stop")) }
        }
        f.start();runCurrent();f.coordinator.cancel();f.start(true);runCurrent()
        f.coordinator.cancel();f.start(true);runCurrent()
        assertEquals(1,f.engine.requests.size)
        release.complete(Unit);advanceUntilIdle()
        assertEquals(2,f.engine.requests.size);assertEquals(1,f.engine.maximum);assertEquals(1,f.calls)
    }
    @Test fun identityChangeCancelsAndRejectsLateCallbackWithoutCancellingMainEngine()=runTest {
        val f=Fixture(this);val release=CompletableDeferred<Unit>();val main=Engine()
        val mainJob=launch { main.stream(ChatRequest(model,listOf(ChatMessage(role="user",content="main")),false,false),"synthetic") {} }
        main.action={ _,_ -> awaitCancellation() }
        f.engine.action={ _,emit -> try { awaitCancellation() } finally { withContext(NonCancellable) {
            release.await();emit(ChatEvent.Text("obsolete"));emit(ChatEvent.Completed("stop"))
        } } }
        runCurrent();f.start();runCurrent()
        f.epoch++;f.coordinator.identityChanged();release.complete(Unit);runCurrent()
        assertEquals(0,f.calls);assertTrue(f.engine.cancels>0);assertEquals(0,main.cancels);assertTrue(mainJob.isActive)
        mainJob.cancel();advanceUntilIdle()
    }
    @Test fun changedAccountDuringCredentialLookupNeverStartsRequest()=runTest {
        val f=Fixture(this);val key=CompletableDeferred<Unit>()
        f.getCredential={ key.await();"synthetic" }
        f.start();runCurrent();f.epoch++;key.complete(Unit);advanceUntilIdle()
        assertTrue(f.engine.requests.isEmpty());assertEquals(0,f.calls)
    }
    @Test fun failureLatchesUntilManualRetryAndOriginalHistoryRemainsIntact()=runTest {
        val f=Fixture(this);val originals=f.session.messages.toList()
        f.engine.action={ _,_ -> throw AppFailure("synthetic","failed") }
        f.start();advanceUntilIdle();f.start();advanceUntilIdle()
        f.session=f.session.copy(messages=originals+ChatMessage(id="next",role="user",content="new request"))
        f.start();advanceUntilIdle();assertEquals(1,f.engine.requests.size);assertNull(f.session.compaction)
        f.engine.action={ _,emit -> emit(ChatEvent.Text("safe summary"));emit(ChatEvent.Completed("stop")) }
        f.start(true);advanceUntilIdle()
        assertEquals(2,f.engine.requests.size);assertEquals(1,f.calls)
        assertEquals(originals,f.session.messages.dropLast(1))
    }
    @Test fun editedOrSwitchedHistoryDiscardsResultAndDuplicateInflightNeverStarts()=runTest {
        val f=Fixture(this);val release=CompletableDeferred<Unit>()
        f.engine.action={ _,emit -> release.await();emit(ChatEvent.Text("summary"));emit(ChatEvent.Completed("stop")) }
        f.start();runCurrent();f.start(true);assertEquals(1,f.engine.requests.size)
        f.session=f.session.copy(messages=f.session.messages.mapIndexed { i,m -> if(i==0)m.copy(content="edited") else m })
        release.complete(Unit);advanceUntilIdle();assertEquals(0,f.calls)
        f.selected="other";f.start(true);advanceUntilIdle();assertEquals(0,f.calls)
    }
    @Test fun incompleteOrEmptySummaryNeverReplacesExistingCache()=runTest {
        val f=Fixture(this);val oldPlan=ContextCompactor.plan(f.session.messages,null)!!
        val old=CompactionState("old",oldPlan.covered,oldPlan.digest,oldPlan.latestUser)
        f.session=f.session.copy(compaction=old,messages=f.session.messages+listOf(
            ChatMessage(id="u-new",role="user",content="new source"),ChatMessage(id="a-new",role="assistant",content="new reply")))
        f.engine.action={ _,emit -> emit(ChatEvent.Text("partial"));emit(ChatEvent.Completed("length")) }
        f.start(true);advanceUntilIdle();assertEquals(old,f.session.compaction)
        f.engine.action={ _,emit -> emit(ChatEvent.Completed("stop")) }
        f.start(true);advanceUntilIdle();assertEquals(old,f.session.compaction);assertEquals(0,f.calls)
    }
}
