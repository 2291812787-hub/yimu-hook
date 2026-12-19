package top.webchangming.yimubook.hook

import de.robv.android.xposed.IXposedHookLoadPackage
import de.robv.android.xposed.XposedBridge
import de.robv.android.xposed.callbacks.XC_LoadPackage
import org.json.JSONObject
import java.io.File
import java.net.HttpURLConnection
import java.net.URL
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * 一木自动记账 X — 微信支付页 hook（正式版）。
 *
 * LSPosed 把 Xposed API 全部混淆，且 hookAllMethods 返回 java.util.Set。
 * 为避免任何签名不匹配，这里全部走反射调用。
 *
 * hook 点（实测微信 8.0.80）：
 *   com.tencent.kinda.framework.widget.base.MMKRichText.appendText(String)
 */
class HookEntry : IXposedHookLoadPackage {

    override fun handleLoadPackage(lp: XC_LoadPackage.LoadPackageParam) {
        if (lp.packageName != "com.tencent.mm") return
        log("ENTER")

        try {
            val frameLoader = lp.javaClass.classLoader
            val root = lp.javaClass.name.substringBefore(".callbacks")
            val bridgeCls = Class.forName("$root.XposedBridge", false, frameLoader)

            // 找 XC_MethodHook 类
            val hookCls = Class.forName("$root.XC_MethodHook", false, frameLoader)

            // XC_MethodHook 是抽象类（不是接口），必须继承。
            // 继承我们自己的 stub：框架运行时会把它替换成真实类，
            // 方法名和签名一致，所以能正确回调。
            val hookInstance = object : de.robv.android.xposed.XC_MethodHook() {
                override fun beforeHookedMethod(param: MethodHookParam?) {
                    runCatching {
                        val s = param?.args?.getOrNull(0) as? String
                        if (!s.isNullOrEmpty()) PayBuffer.onText(s)
                    }
                }
            }

            val hookAll = bridgeCls.declaredMethods.firstOrNull {
                it.name == "hookAllMethods" && it.parameterTypes.size == 3
            } ?: throw IllegalStateException("hookAllMethods not found")
            hookAll.isAccessible = true

            // 保留 Kinda 支付组件 + MMTextView（转账页可能用它）
            // TextView 级别不放，避免聊天列表噪音。
            val targets = listOf(
                "com.tencent.kinda.framework.widget.base.MMKRichText" to "appendText",
                "com.tencent.kinda.framework.widget.base.MMKButton" to "setText",
                "com.tencent.kinda.framework.widget.base.KindaTextView" to "setText",
                "com.tencent.mm.ui.widget.MMTextView" to "setText"
            )
            for ((clsName, method) in targets) {
                runCatching {
                    val c = Class.forName(clsName, false, lp.classLoader)
                    hookAll.invoke(null, c, method, hookInstance)
                    log("hooked $clsName.$method")
                }.onFailure { log("skip $clsName.$method: ${it.message}") }
            }

            // 支付类是在付款那一刻才动态加载的。
            // 所以 hook ClassLoader.loadClass：只要加载了支付相关类，就立刻记下来。
            val clCls = Class.forName("java.lang.ClassLoader", false, lp.classLoader)
            hookAll.invoke(null, clCls, "loadClass", object : de.robv.android.xposed.XC_MethodHook() {
                override fun afterHookedMethod(param: MethodHookParam?) {
                    runCatching {
                        val name = param?.args?.getOrNull(0) as? String ?: return
                        if (name.contains("Pay") || name.contains("wallet") ||
                            name.contains("kinda") && name.contains("Text")) {
                            val r = param.result as? Class<*>
                            PayBuffer.noteClass(name, r)
                        }
                    }
                }
            })
            log("hooked ClassLoader.loadClass")

            PayBuffer.loadConfig()
        } catch (t: Throwable) {
            log("HOOK FAILED ${t.javaClass.name}: ${t.message}")
            t.stackTrace.take(5).forEach { log("  $it") }
        }
    }

    companion object {
        private const val LOG = "/data/local/tmp/yimuhook.log"

        fun log(msg: String) {
            runCatching { XposedBridge.log("[YimuHook] $msg") }
            runCatching { File(LOG).appendText("[YimuHook] $msg\n") }
        }
    }
}

/** 支付信息缓冲：金额 / 渠道 / 收款方 聚合成一笔 */
object PayBuffer {

    private const val HOLD_MS = 120_000L
    private const val MIN_GAP = 30_000L
    private const val CFG = "/data/local/tmp/yimuhook_cfg.txt"

    private var money: String? = null
    private var tools: String? = null
    private var shop: String? = null
    private var at = 0L
    private var lastWrite = 0L

    private var mcpUrl = "http://127.0.0.1:8067/mcp"
    private var mcpToken = ""

    private val seenCls = HashSet<String>()

    /** 支付类被加载时记录类名——这些类名用于下一步定位真正的渲染点 */
    @Synchronized
    fun noteClass(name: String, cls: Class<*>?) {
        if (cls == null || !seenCls.add(name)) return
        HookEntry.log("CLS $name")
    }

    fun loadConfig() {
        runCatching {
            val f = File(CFG)
            if (f.exists()) f.readLines().forEach { line ->
                when {
                    line.startsWith("url=") -> mcpUrl = line.removePrefix("url=").trim()
                    line.startsWith("token=") -> mcpToken = line.removePrefix("token=").trim()
                }
            }
            HookEntry.log("cfg url=$mcpUrl tokenLen=${mcpToken.length}")
        }
    }

    private var rawCount = 0

    @Synchronized
    fun onText(raw: String) {
        val text = raw.trim()
        if (text.isEmpty()) return

        // 诊断：把前 200 条渲染文字全部记下来，看清微信到底给了什么
        // 只记录可能跟支付有关的文字，过滤聊天列表噪音
        val interesting = Regex("""[¥￥]\d|零钱|银行卡|信用卡|储蓄卡|花呗|余额|付款|转账|收款|支付""")
            .containsMatchIn(text)
        if (interesting) {
            rawCount++
            HookEntry.log("HIT[$rawCount] ${text.take(60)}")
        }
        val now = System.currentTimeMillis()
        if (now - at > HOLD_MS) reset()

        when {
            Regex("""[¥￥]\s*\d+(\.\d{1,2})?""").containsMatchIn(text) -> {
                money = Regex("""[¥￥]\s*(\d+(\.\d{1,2})?)""")
                    .find(text)?.groupValues?.get(1)?.let { "¥$it" }
            }
            Regex("""(零钱|银行卡|信用卡|储蓄卡|花呗|余额)""").containsMatchIn(text) -> {
                tools = text.take(30)
            }
            Regex("""(付款给|转账给|收款方)""").containsMatchIn(text) -> {
                shop = text.take(30)
            }
        }
        at = now
        HookEntry.log("buf money=$money tools=$tools shop=$shop")

        if (money != null && tools != null && now - lastWrite > MIN_GAP) {
            lastWrite = now
            flush()
        }
    }

    private fun reset() { money = null; tools = null; shop = null }

    private fun flush() {
        val m = money ?: return
        val amount = m.removePrefix("¥").toDoubleOrNull() ?: return
        val channel = tools ?: ""
        val account = mapAccount(channel)
        val remark = listOf(shop ?: "", channel).filter { it.isNotBlank() }
            .joinToString(" · ").take(100)

        HookEntry.log("FLUSH amount=$amount account=$account shop=$shop")

        val cat = pickCategory(remark)
        val now = SimpleDateFormat("yyyy-MM-dd HH:mm", Locale.CHINA).format(Date())

        // 优先 MCP（支持完整字段：分类/账户/备注）
        val args = JSONObject().apply {
            put("amount", amount)
            put("type", "expense")
            put("category", cat)
            if (account.isNotBlank()) put("account", account)
            put("remark", remark.ifBlank { "微信支付" })
            put("time", now)
        }
        var ok = Mcp.post(mcpUrl, mcpToken, args)
        HookEntry.log("mcp write=$ok")

        // MCP 不可用时退回 URL Scheme（只带金额/账户/备注）
        if (!ok) {
            ok = YimuScheme.addBill(amount, account, "", remark.ifBlank { "微信支付" }, now)
            HookEntry.log("scheme fallback=$ok")
        }
        reset()
    }

    private fun pickCategory(text: String): String = when {
        Regex("餐|饭|外卖|奶茶|咖啡|水果").containsMatchIn(text) -> "食品餐饮"
        Regex("纸|日用|清洁|洗衣|收纳").containsMatchIn(text) -> "生活/日用"
        Regex("衣|裤|鞋|护肤").containsMatchIn(text) -> "服饰/个护"
        Regex("打车|地铁|公交|加油|停车").containsMatchIn(text) -> "出行交通"
        Regex("药|医院").containsMatchIn(text) -> "医疗保健"
        else -> "生活/日用"
    }

    private fun mapAccount(t: String): String = when {
        t.contains("零钱") -> "微信钱包"
        t.contains("花呗") -> "花呗"
        t.contains("招商") -> "招商银行"
        t.contains("平安") -> "平安银行信用卡"
        else -> ""
    }
}

object Mcp {
    fun post(url: String, token: String, billArgs: JSONObject): Boolean = try {
        val body = JSONObject().apply {
            put("jsonrpc", "2.0"); put("id", 1); put("method", "tools/call")
            put("params", JSONObject().apply {
                put("name", "add_bill"); put("arguments", billArgs)
            })
        }.toString()

        val conn = (URL(url).openConnection() as HttpURLConnection).apply {
            requestMethod = "POST"
            connectTimeout = 6000; readTimeout = 12000; doOutput = true
            setRequestProperty("Content-Type", "application/json")
            setRequestProperty("Accept", "application/json, text/event-stream")
            if (token.isNotBlank()) setRequestProperty("Authorization", "Bearer $token")
        }
        conn.outputStream.use { it.write(body.toByteArray()) }
        val resp = conn.inputStream.bufferedReader().readText()
        HookEntry.log("mcp: ${resp.take(140)}")
        !resp.contains("\"isError\":true")
    } catch (e: Exception) {
        HookEntry.log("mcp err: ${e.javaClass.simpleName} ${e.message}")
        false
    }
}

/**
 * 用一木记账的 URL Scheme 直接记账。
 *
 * 官方文档：yimu://api/addbill?type=expense&money=..&category=..&time=..&remark=..
 * 优点：不依赖 MCP 服务常开、不需要鉴权、一木在线即可。
 *
 * 模块运行在微信进程里，没有 Activity 上下文，
 * 所以用 su am start 让系统去拉起一木。
 */
object YimuScheme {

    fun addBill(
        amount: Double,
        account: String,
        category: String,
        remark: String,
        time: String
    ): Boolean {
        val money = String.format(Locale.CHINA, "%.2f", amount)
        val q = buildString {
            append("yimu://api/addbill?")
            append("type=expense")
            append("&money=").append(money)
            if (account.isNotBlank()) append("&asset=").append(enc(account))
            if (category.isNotBlank()) append("&category=").append(enc(category))
            append("&time=").append(enc(time))
            append("&remark=").append(enc(remark))
        }
        HookEntry.log("scheme: $q")

        // 直接调用系统 start 命令（模块在 app 进程，可执行 am）
        return try {
            val p = ProcessBuilder(
                "am", "start", "-a", "android.intent.action.VIEW", "-d", q
            ).redirectErrorStream(true).start()
            val out = p.inputStream.bufferedReader().readText()
            p.waitFor()
            HookEntry.log("am: ${out.take(120)}")
            !out.contains("Error")
        } catch (e: Exception) {
            HookEntry.log("am err: ${e.message}")
            false
        }
    }

    private fun enc(s: String): String =
        java.net.URLEncoder.encode(s, "UTF-8")
}
