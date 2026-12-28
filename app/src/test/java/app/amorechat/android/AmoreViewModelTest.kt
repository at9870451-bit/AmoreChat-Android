package app.amorechat.android

import android.app.Application
import android.net.Uri
import androidx.lifecycle.ViewModelStore
import kotlinx.coroutines.*
import kotlinx.coroutines.test.*
import org.junit.*
import org.junit.Assert.*

@OptIn(ExperimentalCoroutinesApi::class)
class AmoreViewModelTest {
    private val stores=mutableListOf<ViewModelStore>()
    @Before fun setup() { Dispatchers.setMain(UnconfinedTestDispatcher()) }
    @After fun cleanup() { stores.forEach { it.clear() };Dispatchers.resetMain() }
    private val local=ModelProfile(id="local",name="Synthetic",baseUrl="https://example.invalid/v1",model="synthetic",thinking=false)
    private val account=Account(1,"synthetic",10000,"SYNTHETIC1",0)
    private class Repo(var value:Archive):ArchiveRepository {
        val saves=mutableListOf<Archive>()
        override suspend fun load()=value
        override suspend fun save(archive:Archive) { value=archive;saves+=archive }
        override suspend fun prepareImport(bytes:ByteArray,name:String,existing:List<ChatSession>)=ImportPreview(emptyList())
        override suspend fun export(archive:Archive)=byteArrayOf()
        override suspend fun attachment(uri:Uri)=Attachment(name="synthetic.txt",mime="text/plain",text="file")
        override suspend fun avatar(uri:Uri)=""
    }
    private class Secrets(var auth:AuthSession?=null):SecretStore {
        override fun loadSession()=auth
        override fun saveSession(value:AuthSession?) {auth=value}
        override fun modelKey(id:String)="SYNTHETIC-NOT-A-REAL-KEY"
        override fun saveModelKey(id:String,key:String?)=Unit
        override fun clearCdnCookies()=Unit
    }
    private class Api(val profile:Account):AmoreApi {
        var rotations=0
        override suspend fun login(username:String,password:String)=AuthSession("synthetic",null,Long.MAX_VALUE,profile)
        override suspend fun register(username:String,password:String,inviteCode:String)=login(username,password)
        override suspend fun me(token:String)=profile
        override suspend fun refresh(refreshToken:String):AuthSession { rotations++;return AuthSession("replacement","next",Long.MAX_VALUE,profile) }
        override suspend fun logout(token:String)=Unit
        override suspend fun serverModels(token:String)=listOf(ModelProfile(id="server:1",name="Synthetic server",baseUrl="$BACKEND_ORIGIN/api/v1/ai",model="1",server=true,stableModel="semantic"))
        override suspend fun ledger(token:String)=LedgerPage(profile.balance,emptyList())
        override suspend fun publicConfig()=PublicConfig(100,50)
        override suspend fun help()=HelpPage()
        override suspend fun feedback(token:String,content:String,contact:String,requestId:String)="1"
        override suspend fun discover(baseUrl:String,apiKey:String)=emptyList<String>()
    }
    private class Engine:ChatEngine {
        var calls=0;var cancelled=false;var requests=mutableListOf<ChatRequest>()
        var action:suspend(Int,suspend(ChatEvent)->Unit)->Unit={_,emit->emit(ChatEvent.Text("synthetic answer"));emit(ChatEvent.Completed("stop"))}
        override suspend fun stream(request:ChatRequest,credential:String,onEvent:suspend(ChatEvent)->Unit) {requests+=request;calls++;action(calls,onEvent)}
        override fun cancel(){cancelled=true}
    }
    private fun vm(repo:Repo,secrets:Secrets=Secrets(),api:Api=Api(account),engine:Engine=Engine(),summaryEngine:Engine=Engine()):AmoreViewModel {
        val vm=AmoreViewModel(Application(),repo,secrets,api,engine,summaryEngine)
        // Compatibility with older test helpers that expect compressionEnabledOverride.
        val store=ViewModelStore();store.put("synthetic",vm);stores+=store;return vm
    }
    @Test fun guestStartupAndDraftRestoreNeverInventAnswerOrRequireLogin()=runTest {
        val file=Attachment(name="draft.txt",mime="text/plain",text="draft file")
        val repo=Repo(Archive(sessions=listOf(ChatSession(id="s",draft="unsent",draftAttachments=listOf(file))),selectedSessionId="s"))
        val engine=Engine();val vm=vm(repo,engine=engine)
        advanceUntilIdle()
        assertFalse(vm.state.value.loading);assertNull(vm.state.value.account)
        assertEquals("unsent",vm.state.value.current!!.draft);assertEquals(listOf(file),vm.state.value.pendingAttachments)
        assertEquals(0,engine.calls)
        vm.updateDraft("changed");advanceUntilIdle()
        assertEquals("changed",repo.value.sessions.single().draft)
        vm.newSession();vm.selectSession("s");assertEquals(listOf(file),vm.state.value.pendingAttachments)
    }
    @Test fun successfulSendIsRealAndPersistsBothMessages()=runTest {
        val repo=Repo(Archive(sessions=listOf(ChatSession(id="s")),models=listOf(local),selectedSessionId="s",preferences=Preferences(selectedModelId="local")))
        val engine=Engine();val vm=vm(repo,engine=engine);advanceUntilIdle()
        vm.updateDraft("question");vm.send();advanceUntilIdle()
        val messages=vm.state.value.current!!.messages
        assertEquals(1,engine.calls);assertEquals(listOf("user","assistant"),messages.map{it.role})
        assertEquals("synthetic answer",messages.last().content);assertEquals("done",messages.last().status)
        assertFalse(vm.state.value.generating);assertEquals("",vm.state.value.current!!.draft)
        assertEquals(messages,repo.value.sessions.single().messages)
    }
    @Test fun filteredOutputRetainsPrefixAndNeverChangesAccountOrReplays()=runTest {
        val repo=Repo(Archive(sessions=listOf(ChatSession(id="s")),models=listOf(local),selectedSessionId="s",preferences=Preferences(selectedModelId="local")))
        val secrets=Secrets(AuthSession("synthetic","refresh",Long.MAX_VALUE,account))
        val engine=Engine().apply { action={_,emit->emit(ChatEvent.Text("partial"));emit(ChatEvent.Completed("content_filter"))} }
        val vm=vm(repo,secrets,engine=engine);advanceUntilIdle()
        vm.selectModel("local");vm.updateDraft("question");vm.send();advanceUntilIdle()
        assertEquals(1,engine.calls);assertEquals("failed",vm.state.value.current!!.messages.last().status)
        assertEquals("partial",vm.state.value.current!!.messages.last().content)
        assertTrue(vm.state.value.account!!.enabled);assertTrue(secrets.auth!!.account.enabled)
    }

    @Test fun serverChatNeverResendsOnAuthorizationFailure() = runTest {
        val repo = Repo(Archive(sessions = listOf(ChatSession(id = "s")), selectedSessionId = "s"))
        val api = Api(account)
        val secrets = Secrets(AuthSession("synthetic", "refresh", Long.MAX_VALUE, account))
        val engine = Engine().apply { action = { _, _ -> throw AppFailure("unauthorized", "synthetic auth") } }
        val vm = vm(repo, secrets, api, engine)
        advanceUntilIdle()
        vm.updateDraft("question"); vm.send(); advanceUntilIdle()
        assertEquals(1, engine.calls)
        assertEquals("failed", vm.state.value.current!!.messages.last().status)
        engine.action = { _, emit -> emit(ChatEvent.Text("partial")); throw AppFailure("unauthorized", "synthetic auth") }
        vm.updateDraft("next"); vm.send(); advanceUntilIdle()
        assertEquals(2, engine.calls)
        assertEquals("partial", vm.state.value.current!!.messages.last().content)
        assertEquals("failed", vm.state.value.current!!.messages.last().status)
    }

    private fun chatRepo(session: ChatSession) = Repo(Archive(sessions = listOf(session), models = listOf(local),
        selectedSessionId = session.id, preferences = Preferences(selectedModelId = local.id)))

    @Test fun editSavePreservesFullOriginalAndCanGenerateWithoutDuplicatingUserTurn() = runTest {
        val file = Attachment(name = "note.txt", mime = "text/plain", text = "file")
        val question = ChatMessage(role = "user", content = "original", attachments = listOf(file))
        val reply = ChatMessage(role = "assistant", content = "old reply")
        val later = ChatMessage(role = "user", content = "later")
        val session = ChatSession(messages = listOf(question, reply, later), draft = "different draft", draftAttachments = listOf(file), marketPrompt = "background")
        val repo = chatRepo(session)
        val engine = Engine()
        val vm = vm(repo, engine = engine)
        advanceUntilIdle()
        assertTrue(vm.editUserMessage(question.id, "edited"))
        advanceUntilIdle()
        assertEquals(0, engine.calls)
        val snapshot = repo.value.sessions.single { it.isEditSnapshot }
        assertEquals(session.messages, snapshot.messages)
        assertEquals(session.draftAttachments, snapshot.draftAttachments)
        assertEquals(session.marketPrompt, snapshot.marketPrompt)
        vm.selectSession(snapshot.id)
        assertEquals(session.messages, vm.state.value.current!!.messages)
        vm.selectSession(session.id)
        assertEquals(listOf(question.copy(content = "edited")), vm.state.value.current!!.messages)
        vm.generateForUser(question.id)
        advanceUntilIdle()
        assertEquals(listOf("edited"), engine.requests.single().messages.map { it.content })
        assertEquals(listOf("user", "assistant"), vm.state.value.current!!.messages.map { it.role })
        assertEquals("different draft", vm.state.value.current!!.draft)
    }

    @Test fun editAndRegeneratePreservesOriginalEvenIfRequestFails() = runTest {
        val question = ChatMessage(role = "user", content = "before")
        val session = ChatSession(messages = listOf(question, ChatMessage(role = "assistant", content = "answer")))
        val repo = chatRepo(session)
        val engine = Engine().apply { action = { _, _ -> throw AppFailure("timeout", "synthetic timeout") } }
        val vm = vm(repo, engine = engine)
        advanceUntilIdle()
        assertTrue(vm.editUserMessage(question.id, "after", regenerate = true))
        advanceUntilIdle()
        assertEquals(1, engine.calls)
        assertEquals(listOf("after"), engine.requests.single().messages.map { it.content })
        assertEquals("failed", vm.state.value.current!!.messages.last().status)
        assertEquals(session.messages, repo.value.sessions.single { it.isEditSnapshot }.messages)
    }

    @Test fun regenerationKeepsVersionsAndOnlySelectedReplyEntersLaterContext() = runTest {
        val question = ChatMessage(role = "user", content = "question")
        val original = ChatMessage(role = "assistant", content = "old", reasoning = "thought", vote = 1)
        val repo = chatRepo(ChatSession(messages = listOf(question, original)))
        val engine = Engine().apply { action = { n, emit -> emit(ChatEvent.Text("reply $n")); emit(ChatEvent.Completed("stop")) } }
        val vm = vm(repo, engine = engine)
        advanceUntilIdle()
        vm.regenerate(original.id); advanceUntilIdle()
        assertEquals("reply 1", vm.state.value.current!!.messages.last().content)
        vm.switchReplyVersion(original.id, -1); advanceUntilIdle()
        assertEquals(original.replyVersion(), repo.value.sessions.single().messages.last().replyVersion())
        vm.regenerate(original.id); advanceUntilIdle()
        assertEquals(3, vm.state.value.current!!.messages.last().replyVersionCount)
        vm.switchReplyVersion(original.id, -1)
        assertEquals("reply 1", vm.state.value.current!!.messages.last().content)
        vm.switchReplyVersion(original.id, 1)
        vm.updateDraft("follow up"); vm.send(); advanceUntilIdle()
        assertEquals(listOf("question", "reply 2", "follow up"), engine.requests.last().messages.map { it.content })
        assertTrue(engine.requests.last().messages.all { it.otherReplyVersions.isEmpty() })
        val before = vm.state.value.current!!.messages
        vm.switchReplyVersion(original.id, -1); vm.regenerate(original.id); advanceUntilIdle()
        assertEquals(before, vm.state.value.current!!.messages)
        assertEquals(3, engine.calls)
    }

    private fun summaryHistory()=(0 until 16).flatMap { i -> listOf(
        ChatMessage(id="u$i",role="user",content="question $i "+"x".repeat(1000)),
        ChatMessage(id="a$i",role="assistant",content="answer $i "+"x".repeat(1000))) }

    @Test fun sameUserRetryAndContinueNeverStartAutomaticSummary()=runTest {
        val rows=summaryHistory().mapIndexed { i,m -> if(i==31)m.copy(status="failed",content="partial") else m }
        val repo=chatRepo(ChatSession(id="s",messages=rows))
        val main=Engine();val summary=Engine();val vm=vm(repo,engine=main,summaryEngine=summary)
        advanceUntilIdle()
        vm.continueReply("a15");advanceUntilIdle()
        vm.regenerate("a15");advanceUntilIdle()
        assertEquals(2,main.calls);assertEquals(0,summary.calls)
        vm.deleteFrom("a15");vm.generateForUser("u15");advanceUntilIdle()
        assertEquals(3,main.calls);assertEquals(0,summary.calls)
    }

    @Test fun disablingCompressionSendsOriginalsEvenWithAValidCache()=runTest {
        val rows=summaryHistory();val plan=ContextCompactor.plan(rows,null)!!
        val cache=CompactionState("cached facts",plan.covered,plan.digest,plan.latestUser)
        val repo=chatRepo(ChatSession(id="s",messages=rows,compaction=cache))
        repo.value=repo.value.copy(preferences=repo.value.preferences.copy(summaryJson=
            SummaryPreferences.save("",local,SummarySettings(enabled=false))))
        val main=Engine();val summary=Engine();val vm=vm(repo,engine=main,summaryEngine=summary)
        advanceUntilIdle();vm.updateDraft("new request");vm.send();advanceUntilIdle()
        assertEquals(rows,main.requests.single().messages.dropLast(1))
        assertEquals(0,summary.calls)
        assertEquals(rows,vm.state.value.current!!.messages.take(rows.size))
    }

    @Test fun logoutOrAccountReplacementCancelsRunningSummary()=runTest {
        val repo=chatRepo(ChatSession(id="s",messages=summaryHistory()))
        val summary=Engine().apply { action={_,_ -> awaitCancellation()} }
        val main=Engine();val vm=vm(repo,engine=main,summaryEngine=summary)
        advanceUntilIdle();vm.compressNow();runCurrent()
        assertEquals(1,summary.calls);assertTrue("s" in vm.state.value.summaryRunning)
        vm.logout();runCurrent()
        assertTrue(summary.cancelled);assertFalse(main.cancelled)
        assertFalse("s" in vm.state.value.summaryRunning);assertNull(vm.state.value.current!!.compaction)
        summary.cancelled=false;vm.compressNow();runCurrent()
        vm.login("synthetic","valid-password");advanceUntilIdle()
        assertTrue(summary.cancelled);assertNull(vm.state.value.current!!.compaction)
    }
}

val AmoreViewModel.compressionEnabledOverride: Boolean?
    get() = null
