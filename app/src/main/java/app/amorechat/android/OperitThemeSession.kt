/* Operit ThemeEditorSession / target-operation adaptation,
 * a3613c86176c555dce34e0274c997e3ffdc4ad3e, LGPL-3.0-only. */
package app.amorechat.android

import java.util.UUID
import org.json.JSONArray
import org.json.JSONObject

internal data class OperitAssetTicket(val target:String,val session:String,val key:String,val kind:String,val sequence:Long)

/** Pure draft transaction. A picker ticket remains bound to the target AND edit generation. */
internal class OperitThemeSession(val target:String, initial:ThemeConfig) {
    val id=UUID.randomUUID().toString()
    var baseline=initial;private set
    var draft=initial;private set
    private var generation=0L
    private var active=true
    val staged=linkedSetOf<String>()
    val dirty get()=baseline.toJson().toString()!=draft.toJson().toString()
    fun edit(next:ThemeConfig) { check(active);draft=next }
    fun ticket(key:String,kind:String)=OperitAssetTicket(target,id,key,kind,++generation)
    fun accepts(ticket:OperitAssetTicket)=active&&ticket.target==target&&ticket.session==id&&ticket.sequence==generation
    fun saved() { baseline=draft }
    fun discard() { generation++;draft=baseline }
    fun reset() { generation++;draft=draft.operitReset() }
    fun close() { active=false;generation++ }
}

/** Exact JSON string references, including unknown fields and arrays, protect committed assets. */
internal fun operitAssetReferences(document:ThemeConfig):Set<String> = buildSet {
    fun visit(value:Any?) {
        when(value) {
            is String -> if(OperitAssets.reference(value))add(value)
            is JSONObject -> value.keys().forEach { visit(value.opt(it)) }
            is JSONArray -> for(i in 0 until value.length())visit(value.opt(i))
        }
    }
    visit(document.toJson())
}
internal fun operitUnreferenced(staged:Set<String>,protected:List<ThemeConfig>):Set<String> =
    staged-protected.flatMap(::operitAssetReferences).toSet()
