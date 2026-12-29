/* Adapted from Operit MessageCoordinationDelegate.launchAsyncSummaryForSend,
 * commit a3613c86176c555dce34e0274c997e3ffdc4ad3e, LGPL-3.0-only.
 * AmoreChat 2026-12-12: independent transport, revision validation, failure latch. */
package app.amorechat.android

import kotlinx.coroutines.*
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

internal class OperitSummaryCoordinator(
    private val scope: CoroutineScope, private val engine: ChatEngine,
    private val current: (String) -> ChatSession?, private val activeSession: () -> String,
    private val credential: suspend (ModelProfile) -> String,
    private val commit: (String, CompactionState) -> Unit,
    private val status: (String, String, Boolean) -> Unit,
    private val accountEpoch: () -> Long = { 0L },
) {
    private class Run(val id: String, val generation: Long, val epoch: Long, val account: Long) { lateinit var job: Job }
    private var generation = 0L
    private val epochs = mutableMapOf<String, Long>()
    private var active: Run? = null
    // Held through engine finally, including delayed/non-cancellable transport cleanup.
    private val transport = Mutex()
    private fun owns(run: Run) = active === run && generation == run.generation &&
        (epochs[run.id] ?: 0L) == run.epoch && accountEpoch() == run.account
    private suspend fun check(run: Run) {
        currentCoroutineContext().ensureActive()
        if (!owns(run)) throw CancellationException("obsolete summary")
    }
    private val blocked = mutableSetOf<String>()
    private val attemptedUsers = mutableMapOf<String, String>()
    fun start(id: String, history: List<ChatMessage>, chatModel: ModelProfile, models: List<ModelProfile>,
              preferences: Preferences, manual: Boolean = false, extraTokens: Int = 0) {
        if (active != null) { if(manual) status(id,"已有摘要任务进行中",active?.id==id); return }
        if (!manual && id in blocked) return
        val cached=current(id)?.compaction
        val latest=history.lastOrNull { it.role=="user" }?.id
        val allow=manual || attemptedUsers[id] != latest
        val settings=SummaryPreferences.settings(preferences.summaryJson,chatModel)
        val plan=ContextCompactor.plan(history,cached,settings,manual,allow,extraTokens)
        if (plan == null || plan.cached != null) {
            if(manual) status(id,"没有新的可安全压缩历史；未提取附件和未完成轮次保留原文",false)
            return
        }
        if(manual) blocked.remove(id)
        attemptedUsers[id]=plan.latestUser
        val chosen=SummaryPreferences.summaryModel(preferences.summaryJson)
        val model=if(chosen.isBlank()) chatModel else models.firstOrNull { it.id==chosen }
        if(model==null) { blocked.add(id);status(id,"摘要模型已移除，请重新选择；未发送请求",false);return }
        val rules=SummaryPreferences.rules(preferences.summaryJson)
        val run=Run(id,++generation,epochs[id] ?: 0L,accountEpoch())
        active=run
        status(id,"正在异步生成摘要；当前回复使用发送时的历史快照",true)
        run.job=scope.launch(start=CoroutineStart.LAZY) {
            try {
                val text=StringBuilder(); var completed=false
                transport.withLock {
                check(run)
                val key=credential(model)
                check(run)
                if(key.isBlank()) throw AppFailure("summary","摘要模型没有可用凭据")
                engine.stream(ChatRequest(model,OperitSummaryPrompt.messages(plan,rules),
                    false,false,summaryOnly=true),key) { event ->
                    check(run)
                    when(event) {
                        is ChatEvent.Text -> { text.append(event.value); if(text.length>ContextCompactor.MAX_SUMMARY) throw AppFailure("summary","摘要超过本机存储保护上限") }
                        is ChatEvent.Completed -> completed=event.finish=="stop"
                        else -> Unit
                    }
                }
                check(run)
                }
                val clean=OperitSummaryPrompt.clean(text.toString())
                if(!completed || clean.isBlank()) throw AppFailure("summary","摘要未完整结束或为空")
                val now=current(id) ?: throw AppFailure("summary","会话已移除")
                if(!ContextCompactor.sourceStillMatches(plan,now.messages))
                    throw AppFailure("summary","历史或目标已改变，摘要已丢弃")
                val result=OperitSummaryPrompt.finish(clean,plan,rules)
                val compacted=CompactionState(result,plan.covered,plan.digest,plan.latestUser,
                    plan.revisionIds,plan.revisionDigest,SummaryPreferences.modelKey(model),System.currentTimeMillis())
                if(!ContextCompactor.valid(compacted,now.messages) || result.length>ContextCompactor.MAX_SUMMARY ||
                    ContextCompactor.tokens(result)>=ContextCompactor.estimate(now.messages.take(plan.covered.size)))
                    throw AppFailure("summary","摘要无法减少上下文，保留原历史和已有摘要")
                commit(id,compacted)
                status(id,"摘要已生成并排队保存；${plan.covered.size} 条原记录完整保留，下次请求使用",false)
            } catch(_: CancellationException) {
                if(owns(run)) { blocked.add(id);status(id,"摘要已取消；原文和已有摘要保留，不自动重试",false) }
            } catch(e: Exception) {
                if(owns(run) && (e as? AppFailure)?.message?.contains("历史或目标已改变") == true) {
                    attemptedUsers.remove(id); status(id,"历史已改变，摘要已丢弃，下次发送自动重试",false)
                } else if(owns(run)) { blocked.add(id);status(id,(e as? AppFailure)?.message?.plus("；未自动重试付费请求")
                    ?: "摘要失败；原文和已有摘要保留，请手动重试，未自动重复付费",false) }
            } finally { if(active === run) active=null }
        }
        run.job.start()
    }
    fun cancel() {
        val run=active ?: return
        ++generation
        active=null
        blocked.add(run.id)
        engine.cancel()
        run.job.cancel()
        status(run.id,"摘要已取消；原文和已有摘要保留，不自动重试",false)
    }
    fun clear(id: String) {
        epochs[id]=(epochs[id] ?: 0L)+1
        if(active?.id==id) cancel()
        blocked.add(id)
        status(id,"摘要已清除，原始记录保留；手动压缩可重新启用",false)
    }
    fun identityChanged() { cancel(); blocked.clear(); attemptedUsers.clear() }
}
