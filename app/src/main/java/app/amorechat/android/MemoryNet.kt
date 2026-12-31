package app.amorechat.android

import org.json.JSONArray
import org.json.JSONObject
import kotlin.math.exp
import kotlin.math.max

/**
 * 记忆网（本机提取，不调模型、不上传）：把会话里的关键记忆抽成节点，
 * 按「谁—类别—记忆—关键词/世界书」连边；每轮按与当前话题的相关性
 * + 新鲜度 + 类别重要度召回注入，不再只带最新 20 条。
 * 同一份网可生成自包含 HTML 图（见 html()），聊天里发 [[记忆网]]
 * 标记或设置页打开都能看，点节点看原文、拖动/缩放、搜索。
 */
internal object MemoryNet {
    const val MARKER = "[[记忆网]]"
    const val MAX_NODES = 90
    const val MAX_INJECT = 18

    data class Node(val id: String, val label: String, val kind: String,
                    val detail: String = "", val at: Long = 0L, val weight: Double = 1.0)
    data class Edge(val from: String, val to: String, val label: String = "")
    data class Net(val nodes: List<Node>, val edges: List<Edge>) {
        val memories: List<Node> get() = nodes.filter { it.kind == "memory" }
    }
    data class Memory(val category: String, val who: String, val text: String, val at: Long)

    // 类别 -> (匹配规则, 重要度)。承诺/欠债/恩怨最该记，喜好忌讳次之。
    private val categories: List<Triple<String, Regex, Double>> = listOf(
        Triple("承诺", Regex("答应|保证|承诺|说好了|一定会|下次给你|明天给你|回头给你|记得提醒|我会记得|约好|说定"), 3.0),
        Triple("欠债", Regex("欠你|欠我|欠了|还你|还我|借了|借我|欠.{0,4}钱|人情|赔你|补给你"), 3.0),
        Triple("恩怨", Regex("谢谢你|帮了我|救了|坑我|坑了|放.{0,3}鸽子|对不起|原谅|记仇|恩情|吵架|生气|道歉"), 2.6),
        Triple("称呼", Regex("叫我|以后叫|别叫我|称呼|喊我|小名|外号"), 2.2),
        Triple("选择", Regex("我选|就选|决定了|就这么定|我决定|选了|不要了|换成"), 2.0),
        Triple("喜好", Regex("喜欢|爱吃|爱喝|最爱|讨厌|不喜欢|受不了|忌口|过敏|害怕|怕黑|怕疼"), 2.0),
        Triple("身份", Regex("我是|我叫|生日|住在|老家|工作|学校|职业|家人|妈妈|爸爸|哥哥|姐姐|弟弟|妹妹"), 1.8),
        Triple("事件", Regex("昨天|上次|那天|刚才|刚刚|去了|回来|发生|出事|住院|考试|面试|搬家|分手|在一起"), 1.4),
    )
    private val importance: Map<String, Double> = categories.associate { it.first to it.third }

    /** 抽关键记忆句：去重（同句只留最新），按时间升序，上限 120 条原始池。 */
    fun memories(sessions: List<ChatSession>, excludeSessionId: String = "",
                 personaId: String? = null): List<Memory> {
        // fix39：提取下沉 C++，失败回退原实现。
        AmoreCoreJson.memoryExtractNet(sessions, excludeSessionId, personaId)
            ?.let { return it }
        return memoriesFallback(sessions, excludeSessionId, personaId)
    }

    private fun memoriesFallback(sessions: List<ChatSession>, excludeSessionId: String = "",
                 personaId: String? = null): List<Memory> {
        val found = mutableListOf<Memory>()
        var scanned = 0
        val recent = sessions.filter { !it.isEditSnapshot && it.id != excludeSessionId &&
                (personaId == null || it.personaId == personaId) }
            .sortedByDescending { it.updatedAt }.take(60)
        for (session in recent) {
            for (message in session.messages.takeLast(400)) {
                if ((message.role != "user" && message.role != "assistant") || message.status != "done") continue
                if (message.content.isBlank() || message.content.length > 4_000) continue
                if (++scanned > 6_000) break
                val clean = message.content.replace(MARKER, "")
                for (sentence in clean.split(Regex("[。！？!?\\n]"))
                    .map { it.trim().trim('，', ',', '、') }
                    .filter { it.length in 4..120 }) {
                    val category = categories.firstOrNull { it.second.containsMatchIn(sentence) }
                        ?.first ?: continue
                    found += Memory(category, if (message.role == "user") "主人" else "你",
                        sentence, message.createdAt)
                }
            }
            if (scanned > 6_000) break
        }
        return found.sortedBy { it.at }
            .distinctBy { it.text.replace(Regex("\\s+"), "") }
            .takeLast(120)
    }

    /** 关键词：引号词 + 世界书名 + 2-4 字中文片段（只取与记忆句共现的）。 */
    private fun keywordsOf(text: String): Set<String> {
        val out = LinkedHashSet<String>()
        Regex("[「『\"“]([^」』\"”]{2,12})[」』\"”]").findAll(text)
            .forEach { out += it.groupValues[1].trim() }
        return out
    }

    fun build(sessions: List<ChatSession>, personaName: String = "",
              worldBooks: List<WorldBook> = emptyList(), personaId: String? = null): Net {
        val pool = memories(sessions, personaId = personaId)
        // fix39：建图下沉 C++，失败回退原实现。
        AmoreCoreJson.memoryBuild(pool, personaName, worldBooks)?.let { return it }
        return buildFallback(pool, personaName, worldBooks)
    }

    private fun buildFallback(pool: List<Memory>, personaName: String = "",
              worldBooks: List<WorldBook> = emptyList()): Net {
        val nodes = LinkedHashMap<String, Node>()
        val edges = LinkedHashSet<Edge>()
        fun node(n: Node): String { nodes.putIfAbsent(n.id, n); return n.id }
        val me = node(Node("who:主人", "主人", "who", weight = 3.0))
        val you = node(Node("who:你", personaName.ifBlank { "你" }, "who", weight = 3.0))
        edges += Edge(me, you, "关系")
        val bookNames = worldBooks.filter { it.enabled && it.name.isNotBlank() }
            .map { it.name.trim() }.distinct().take(12)
        // 记忆节点先按重要度+新鲜度截到上限，旧而轻的让位。
        val now = max(pool.maxOfOrNull { it.at } ?: 0L, 1L)
        val kept = pool.sortedByDescending {
            (importance[it.category] ?: 1.0) + exp(-(now - it.at) / 86_400_000.0 / 30.0)
        }.take(MAX_NODES - 20).sortedBy { it.at }
        val memoryIds = mutableListOf<Pair<Memory, String>>()
        kept.forEachIndexed { i, m ->
            val catId = node(Node("cat:${m.category}", m.category, "category",
                weight = importance[m.category] ?: 1.0))
            val id = node(Node("mem:$i", m.text.take(26), "memory",
                detail = "【${m.category}】${m.who}说：${m.text}", at = m.at,
                weight = importance[m.category] ?: 1.0))
            edges += Edge(if (m.who == "主人") me else you, id, m.category)
            edges += Edge(id, catId, "属于")
            memoryIds += m to id
            keywordsOf(m.text).take(3).forEach { kw ->
                val kwId = node(Node("kw:$kw", kw, "keyword", weight = 0.8))
                edges += Edge(id, kwId, "提到")
            }
            bookNames.filter { m.text.contains(it) }.take(2).forEach { name ->
                val bookId = node(Node("book:$name", name, "worldbook", weight = 1.2))
                edges += Edge(id, bookId, "关联世界书")
            }
        }
        // 记忆之间共享关键词/同类别相邻连边，让网真的成网而不是星形。
        for (i in memoryIds.indices) for (j in i + 1 until memoryIds.size) {
            val (a, aId) = memoryIds[i]; val (b, bId) = memoryIds[j]
            val shared = keywordsOf(a.text).intersect(keywordsOf(b.text))
            if (shared.isNotEmpty()) edges += Edge(aId, bId, shared.first())
        }
        return Net(nodes.values.take(MAX_NODES), edges.filter {
            nodes.containsKey(it.from) && nodes.containsKey(it.to) })
    }

    private fun bigrams(text: String): Set<String> {
        val clean = text.lowercase().replace(Regex("[\\s\\p{P}]"), "")
        if (clean.length < 2) return if (clean.isEmpty()) emptySet() else setOf(clean)
        return (0 until clean.length - 1).map { clean.substring(it, it + 2) }.toSet()
    }

    /**
     * 相关性召回：与当前话题重叠越多、越新、类别越重要排越前；
     * 话题无关时退回重要度+新鲜度，保证承诺欠债不被日常闲聊挤掉。
     */
    fun relevant(query: String, sessions: List<ChatSession>, limit: Int = MAX_INJECT,
                 excludeSessionId: String = "", personaId: String? = null): List<Memory> {
        val pool = memories(sessions, excludeSessionId, personaId)
        if (pool.isEmpty()) return emptyList()
        // fix39：召回主路径切 C++ 统一语义（安卓基分 overlap*2+
        // 重要度+新鲜度*1.5 不变，叠加 iOS topics 子串命中*1.0+
        // topics 重叠*0.5+图邻居加分 0.75/个上限 4 个）；上限与
        // 注入顺序（按时间升序）不变。失败回退原安卓打分。
        AmoreCoreJson.memoryRecall(query, pool, limit)?.let { indices ->
            return indices.map { pool[it] }
        }
        val now = max(pool.maxOfOrNull { it.at } ?: 0L, 1L)
        val q = bigrams(query)
        fun score(m: Memory): Double {
            val overlap = if (q.isEmpty()) 0 else bigrams(m.text).count { it in q }
            val fresh = exp(-(now - m.at) / 86_400_000.0 / 21.0)
            return overlap * 2.0 + (importance[m.category] ?: 1.0) + fresh * 1.5
        }
        return pool.sortedByDescending { score(it) }.take(limit)
            .sortedBy { it.at }
    }

    /** 每轮注入的记忆网文本：节点关系 + 相关记忆，带细节翻旧账。 */
    fun injectionText(query: String, sessions: List<ChatSession>,
                      personaName: String = "", excludeSessionId: String = "",
                      personaId: String? = null): String? {
        val picked = relevant(query, sessions, excludeSessionId = excludeSessionId,
            personaId = personaId)
        if (picked.isEmpty()) return null
        val lines = picked.joinToString("\n") { "【${it.category}】${it.who}说：${it.text}" }
        val who = personaName.ifBlank { "你" }
        return "【记忆网（本机提取，主人↔$who 的关键记忆节点，翻旧账带细节用这些，" +
            "不要提「记忆网/节点」这些词）】\n$lines"
    }

    /** 自包含 HTML 记忆关系图（案件关系图风格）：深色底、彩色圆节点内白字、弧线箭头、边上黑底关系标签、左侧图例；无外链，拖动平移、滚轮/双指缩放、点节点看原文（选中只亮相连边）、搜索高亮。 */
    fun html(sessions: List<ChatSession>, personaName: String = "",
             worldBooks: List<WorldBook> = emptyList(), personaId: String? = null): String {
        val net = build(sessions, personaName, worldBooks, personaId)
        val data = JSONObject()
            .put("nodes", JSONArray(net.nodes.map { n -> JSONObject()
                .put("id", n.id).put("label", n.label).put("kind", n.kind)
                .put("detail", n.detail).put("w", n.weight) }))
            .put("edges", JSONArray(net.edges.map { e -> JSONObject()
                .put("from", e.from).put("to", e.to).put("label", e.label) }))
            .toString().replace("</", "<\\/")
        return HTML_TEMPLATE.replace("__DATA__", data)
            .replace("__COUNT__", net.memories.size.toString())
    }

    private const val HTML_TEMPLATE = """<!DOCTYPE html><html lang="zh"><head><meta charset="utf-8">
<meta name="viewport" content="width=device-width,initial-scale=1,maximum-scale=1,user-scalable=no">
<title>记忆关系图</title><style>
*{box-sizing:border-box}body{margin:0;font-family:-apple-system,'PingFang SC',sans-serif;background:#232b36;color:#f2f5f9;overflow:hidden}
#bar{position:fixed;top:0;left:0;right:0;padding:10px 12px 8px;z-index:3;background:linear-gradient(rgba(35,43,54,.96),rgba(35,43,54,.72) 78%,transparent)}
#bar h1{margin:0 0 8px;text-align:center;font-size:17px;font-weight:600;letter-spacing:.06em}
#bar .row{display:flex;gap:8px;align-items:center}
#bar span{color:rgba(255,255,255,.55);font-size:12px;white-space:nowrap}
#q{flex:1;min-width:0;border:1px solid rgba(255,255,255,.22);border-radius:999px;padding:7px 12px;font-size:14px;background:rgba(255,255,255,.08);color:#fff;outline:none}
#q::placeholder{color:rgba(255,255,255,.45)}
canvas{position:fixed;inset:0;touch-action:none}
#tip{position:fixed;left:12px;right:12px;bottom:12px;background:rgba(16,20,27,.94);border:1px solid rgba(255,255,255,.16);border-radius:14px;
padding:12px 14px;font-size:14px;line-height:1.55;display:none;z-index:3;box-shadow:0 6px 24px rgba(0,0,0,.4)}
#legend{position:fixed;left:14px;top:50%;transform:translateY(-50%);z-index:2;font-size:12px;color:rgba(255,255,255,.85);line-height:2;pointer-events:none;text-shadow:0 1px 4px rgba(0,0,0,.6)}
.dot{display:inline-block;width:9px;height:9px;border-radius:50%;margin-right:7px}
#hint{position:fixed;right:12px;bottom:12px;font-size:11px;color:rgba(255,255,255,.45);z-index:2}
</style></head><body>
<div id="bar"><h1>记忆关系图</h1><div class="row"><span>__COUNT__ 条关键记忆</span><input id="q" placeholder="搜记忆…"></div></div>
<canvas id="c"></canvas>
<div id="legend">
<div><span class="dot" style="background:#ff9800"></span>主人</div>
<div><span class="dot" style="background:#1e88ff"></span>人设</div>
<div><span class="dot" style="background:#c04df9"></span>类别</div>
<div><span class="dot" style="background:#ff3b30"></span>记忆</div>
<div><span class="dot" style="background:#38bdf8"></span>关键词/世界书</div>
</div>
<div id="tip"></div><div id="hint">拖动平移 · 双指缩放 · 点节点看原文</div>
<script>
const D=__DATA__,cv=document.getElementById('c'),ctx=cv.getContext('2d'),tip=document.getElementById('tip');
const palette=['#ff9800','#1e88ff','#22c55e','#c04df9','#ff3b30','#38bdf8','#f5c518','#fb7185'];
function hash(s){let h=0;for(let i=0;i<s.length;i++)h=(h*31+s.charCodeAt(i))>>>0;return h}
function colorFor(n){
 if(n.kind==='who')return n.label==='主人'?'#ff9800':'#1e88ff';
 if(n.kind==='category')return palette[3+hash(n.id)%2];
 if(n.kind==='keyword')return '#38bdf8';
 if(n.kind==='worldbook')return '#22c55e';
 return palette[hash(n.id)%palette.length]}
let W,H,dpr=Math.min(devicePixelRatio||1,2);
function resize(){W=innerWidth;H=innerHeight;cv.width=W*dpr;cv.height=H*dpr;cv.style.width=W+'px';cv.style.height=H+'px'}
resize();addEventListener('resize',resize);
// 确定性布局：人居中，类别环绕，记忆挂在类别外圈，关键词最外。
const byId={};D.nodes.forEach(n=>byId[n.id]=n);
const cats=D.nodes.filter(n=>n.kind==='category');
const catAngle={};cats.forEach((c,i)=>catAngle[c.id]=i/Math.max(cats.length,1)*Math.PI*2-Math.PI/2);
const memCat={};D.edges.forEach(e=>{if(e.label==='属于')memCat[e.from]=e.to});
let seed=7;const rnd=()=>{seed=(seed*1103515245+12345)%2147483648;return seed/2147483648};
const perCat={};
D.nodes.forEach(n=>{
 n.color=colorFor(n);
 if(n.kind==='who'){n.x=n.label==='主人'?-64:64;n.y=0;n.r=42}
 else if(n.kind==='category'){const a=catAngle[n.id];n.x=Math.cos(a)*142;n.y=Math.sin(a)*142;n.r=36}
 else if(n.kind==='memory'){const c=memCat[n.id],a=(catAngle[c]||rnd()*6.28)+(rnd()-.5)*.95;
   const k=(perCat[c]=(perCat[c]||0)+1),rad=228+(k%3)*50+rnd()*30;
   n.x=Math.cos(a)*rad;n.y=Math.sin(a)*rad;n.r=31+n.w*2}
 else{const a=rnd()*6.28,rad=372+rnd()*80;n.x=Math.cos(a)*rad;n.y=Math.sin(a)*rad;n.r=27}
});
let ox=0,oy=0,scale=Math.min(W,H)/860||.5,sel=null,query='';
function rr(x,y,w,h,r){ctx.beginPath();ctx.moveTo(x+r,y);ctx.arcTo(x+w,y,x+w,y+h,r);ctx.arcTo(x+w,y+h,x,y+h,r);ctx.arcTo(x,y+h,x,y,r);ctx.arcTo(x,y,x+w,y,r);ctx.closePath()}
function wrapInside(label){const per=4,max=per*3;let s=label.replace(/\s+/g,'');
 if(s.length>max)s=s.slice(0,max-1)+'…';const lines=[];
 for(let i=0;i<s.length;i+=per)lines.push(s.slice(i,i+per));return lines}
function drawEdge(e){
 const a=byId[e.from],b=byId[e.to];if(!a||!b)return;
 const dx=b.x-a.x,dy=b.y-a.y,d=Math.hypot(dx,dy)||1,ux=dx/d,uy=dy/d;
 const bend=Math.min(64,d*0.2)*((hash(e.from+'|'+e.to)%2)?1:-1);
 const cx=(a.x+b.x)/2-uy*bend,cy=(a.y+b.y)/2+ux*bend;
 const sx=a.x+ux*a.r,sy=a.y+uy*a.r,ex=b.x-ux*(b.r+4),ey=b.y-uy*(b.r+4);
 const hot=!sel||e.from===sel||e.to===sel;
 ctx.globalAlpha=hot?1:0.14;
 ctx.strokeStyle='rgba(205,216,228,.62)';ctx.lineWidth=2.2;
 ctx.beginPath();ctx.moveTo(sx,sy);ctx.quadraticCurveTo(cx,cy,ex,ey);ctx.stroke();
 const ang=Math.atan2(ey-cy,ex-cx),ah=13;
 ctx.fillStyle='rgba(225,233,242,.9)';ctx.beginPath();ctx.moveTo(ex,ey);
 ctx.lineTo(ex-ah*Math.cos(ang-0.42),ey-ah*Math.sin(ang-0.42));
 ctx.lineTo(ex-ah*Math.cos(ang+0.42),ey-ah*Math.sin(ang+0.42));ctx.closePath();ctx.fill();
 if(e.label&&(hot||D.edges.length<=80)){
  const mx=0.25*sx+0.5*cx+0.25*ex,my=0.25*sy+0.5*cy+0.25*ey;
  let ta=Math.atan2(ey-sy,ex-sx);if(ta>Math.PI/2)ta-=Math.PI;if(ta<-Math.PI/2)ta+=Math.PI;
  ctx.save();ctx.translate(mx,my);ctx.rotate(ta);
  ctx.font='17px sans-serif';const tw=ctx.measureText(e.label).width;
  ctx.fillStyle='rgba(8,10,14,.8)';rr(-tw/2-8,-13,tw+16,26,5);ctx.fill();
  ctx.fillStyle='rgba(255,255,255,.92)';ctx.textAlign='center';ctx.textBaseline='middle';
  ctx.fillText(e.label,0,1);ctx.restore()}
 ctx.globalAlpha=1}
function draw(){
 ctx.setTransform(dpr,0,0,dpr,0,0);
 ctx.fillStyle='#232b36';ctx.fillRect(0,0,W,H);
 ctx.translate(W/2+ox,H/2+oy+26);ctx.scale(scale,scale);
 D.edges.forEach(drawEdge);
 D.nodes.forEach(n=>{
  const hit=query&&(n.label.includes(query)||(n.detail||'').includes(query));
  const dim=(query&&!hit)||(sel&&n.id!==sel&&!D.edges.some(e=>(e.from===sel&&e.to===n.id)||(e.to===sel&&e.from===n.id)));
  ctx.globalAlpha=dim?0.22:1;
  ctx.save();ctx.shadowColor=n.color;ctx.shadowBlur=26;
  ctx.beginPath();ctx.arc(n.x,n.y,n.r+(hit?5:0),0,6.29);
  ctx.fillStyle=n.color;ctx.fill();ctx.restore();
  if(n.id===sel){ctx.lineWidth=3;ctx.strokeStyle='rgba(255,255,255,.9)';ctx.beginPath();ctx.arc(n.x,n.y,n.r+4,0,6.29);ctx.stroke()}
  const lines=wrapInside(n.label);
  ctx.fillStyle='#fff';ctx.textAlign='center';ctx.textBaseline='middle';
  ctx.font='600 '+(n.r>=40?21:18)+'px sans-serif';
  ctx.shadowColor='rgba(0,0,0,.35)';ctx.shadowBlur=4;
  lines.forEach((line,i)=>ctx.fillText(line,n.x,n.y+(i-(lines.length-1)/2)*22));
  ctx.shadowBlur=0;ctx.globalAlpha=1});
}
draw();
let drag=null,pinch=0;
cv.addEventListener('pointerdown',e=>{drag={x:e.clientX,y:e.clientY,moved:false};cv.setPointerCapture(e.pointerId)});
cv.addEventListener('pointermove',e=>{if(!drag)return;const dx=e.clientX-drag.x,dy=e.clientY-drag.y;
 if(Math.abs(dx)+Math.abs(dy)>4)drag.moved=true;ox+=dx;oy+=dy;drag.x=e.clientX;drag.y=e.clientY;draw()});
cv.addEventListener('pointerup',e=>{if(drag&&!drag.moved){
  const px=(e.clientX-W/2-ox)/scale,py=(e.clientY-H/2-oy-26)/scale;
  let best=null,bd=1e18;D.nodes.forEach(n=>{const d=(n.x-px)**2+(n.y-py)**2;if(d<bd){bd=d;best=n}});
  if(best&&bd<Math.pow(best.r+18,2)){sel=best.id;
    tip.style.display='block';tip.textContent=best.detail||best.label;
    document.getElementById('legend').style.display='none';
  }else{sel=null;tip.style.display='none';document.getElementById('legend').style.display='block'}
  draw()}drag=null});
cv.addEventListener('touchmove',e=>{if(e.touches.length===2){e.preventDefault();
 const d=Math.hypot(e.touches[0].clientX-e.touches[1].clientX,e.touches[0].clientY-e.touches[1].clientY);
 if(pinch)scale=Math.max(.22,Math.min(2.6,scale*d/pinch));pinch=d;draw()}},{passive:false});
cv.addEventListener('touchend',()=>pinch=0);
cv.addEventListener('wheel',e=>{e.preventDefault();scale=Math.max(.22,Math.min(2.6,scale*(e.deltaY<0?1.1:.9)));draw()},{passive:false});
document.getElementById('q').addEventListener('input',e=>{query=e.target.value.trim();draw()});
</script></body></html>"""
}
