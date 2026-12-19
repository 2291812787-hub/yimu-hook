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

            // 多挂几个点：Kinda 富文本 + 所有 TextView.setText + Button 文案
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

            // 额外：hook TextView.setText 做兜底（frameworks 类）
            runCatching {
                val tv = Class.forName("android.widget.TextView", false, lp.classLoader)
                hookAll.invoke(null, tv, "setText", hookInstance)
                log("hooked android.widget.TextView.setText")
            }.onFailure { log("skip TextView: ${it.message}") }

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
        if (rawCount < 200) {
            rawCount++
            HookEntry.log("RAW[$rawCount] ${text.take(60)}")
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

        val args = JSONObject().apply {
            put("amount", amount)
            put("type", "expense")
            put("category", "生活/日用")
            if (account.isNotBlank()) put("account", account)
            put("remark", remark.ifBlank { "微信支付" })
            put("time", SimpleDateFormat("yyyy-MM-dd HH:mm", Locale.CHINA).format(Date()))
        }
        HookEntry.log("write=${Mcp.post(mcpUrl, mcpToken, args)}")
        reset()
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