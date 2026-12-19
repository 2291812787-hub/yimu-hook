package top.webchangming.yimubook.hook

import de.robv.android.xposed.IXposedHookLoadPackage
import de.robv.android.xposed.XC_MethodHook
import de.robv.android.xposed.XposedBridge
import de.robv.android.xposed.XposedHelpers
import de.robv.android.xposed.callbacks.XC_LoadPackage
import org.json.JSONObject
import java.io.File
import java.net.HttpURLConnection
import java.net.URL
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * 一木自动记账 X — 微信支付页 hook。
 *
 * 原理（照自动记账的 PayToolsHooker 复刻）：
 *   微信付款页用 MMKRichText.appendText(String) 逐段渲染文字，
 *   例如依次 appendText("¥42.10")、appendText("招商银行信用卡")、appendText("付款给 美团")。
 *   在这些文字被渲染的瞬间截获，分类缓存（金额 / 渠道 / 收款方），
 *   120 秒内凑齐就写进一木。
 *
 * 已实测确认（微信 8.0.80）：
 *   com.tencent.kinda.framework.widget.base.MMKRichText.appendText(String)
 */
class HookEntry : IXposedHookLoadPackage {

    override fun handleLoadPackage(lp: XC_LoadPackage.LoadPackageParam) {
        if (lp.packageName !in TARGETS) return
        log("ENTER ${lp.packageName}")

        try {
            val cls = XposedHelpers.findClass(
                "com.tencent.kinda.framework.widget.base.MMKRichText",
                lp.classLoader
            )
            log("cls=$cls")
            XposedBridge.hookAllMethods(cls, "appendText", object : XC_MethodHook() {
                override fun beforeHookedMethod(param: MethodHookParam) {
                    runCatching {
                        if (param.args.isEmpty()) return
                        val text = param.args[0] as? String ?: return
                        PayBuffer.onText(text)
                    }
                }
            })
            log("hooked MMKRichText.appendText")

            // 每次微信启动先确认一木可用
            runCatching { PayBuffer.loadConfig() }
        } catch (t: Throwable) {
            log("HOOK FAILED ${t.javaClass.name}: ${t.message}")
            t.stackTrace.take(6).forEach { log("   at $it") }
        }
    }

    companion object {
        private const val LOG = "/data/local/tmp/yimuhook.log"
        private val TARGETS = setOf("com.tencent.mm")

        fun log(msg: String) {
            runCatching { XposedBridge.log("[YimuHook] $msg") }
            runCatching { File(LOG).appendText("[YimuHook] $msg\n") }
        }
    }
}

/**
 * 支付信息缓冲：微信渲染的三段文字按时间聚合成一笔。
 * 三分钟内凑齐金额 + 渠道就落账。
 */
object PayBuffer {

    private const val HOLD_MS = 120_000L
    private const val MIN_GAP = 30_000L
    private const val CFG = "/data/local/tmp/yimuhook_cfg.txt"
    private const val DEFAULT_BOOK = "日常账本"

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
            if (f.exists()) {
                f.readLines().forEach { line ->
                    when {
                        line.startsWith("url=") -> mcpUrl = line.removePrefix("url=").trim()
                        line.startsWith("token=") -> mcpToken = line.removePrefix("token=").trim()
                    }
                }
            }
        }
    }

    @Synchronized
    fun onText(raw: String) {
        val text = raw.trim()
        if (text.isEmpty()) return
        val now = System.currentTimeMillis()
        if (now - at > HOLD_MS) reset()

        when {
            // 金额：¥42.10 / ￥42.10
            Regex("""[¥￥]\s*\d+(\.\d{1,2})?""").containsMatchIn(text) -> {
                money = Regex("""[¥￥]\s*(\d+(\.\d{1,2})?)""")
                    .find(text)?.groupValues?.get(1)?.let { "¥$it" }
            }
            // 渠道
            Regex("""(零钱|银行卡|信用卡|储蓄卡|花呗|余额|经营账户)""").containsMatchIn(text) -> {
                tools = text.take(30)
            }
            // 收款方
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

    private fun reset() {
        money = null; tools = null; shop = null
    }

    private fun flush() {
        val m = money ?: return
        val amount = m.removePrefix("¥").toDoubleOrNull() ?: return
        val channel = tools ?: ""

        val account = mapAccount(channel)
        val merchant = mapMerchant(shop)
        val remark = listOf(shop ?: "", channel).filter { it.isNotBlank() }
            .joinToString(" · ").take(100)

        HookEntry.log("flush amount=$amount account=$account merchant=$merchant")

        val args = JSONObject().apply {
            put("amount", amount)
            put("type", "expense")
            put("category", "生活/日用")
            if (account.isNotBlank()) put("account", account)
            put("remark", remark.ifBlank { "微信支付" })
            put("time", SimpleDateFormat("yyyy-MM-dd HH:mm", Locale.CHINA).format(Date()))
        }

        val ok = Mcp.post(mcpUrl, mcpToken, args)
        HookEntry.log("write result=$ok")
        reset()
    }

    private fun mapAccount(text: String): String = when {
        text.contains("零钱") -> "微信钱包"
        text.contains("花呗") -> "花呗"
        text.contains("招商银行") || text.contains("招行") -> "招商银行"
        text.contains("平安") -> "平安银行信用卡"
        else -> ""
    }

    private fun mapMerchant(text: String?): String = when {
        text.isNullOrBlank() -> ""
        text.contains("美团") -> "美团"
        text.contains("拼多多") -> "拼多多"
        text.contains("淘宝") -> "淘宝"
        text.contains("京东") -> "京东"
        else -> text
    }
}

/** 最小 MCP 客户端（不引 okhttp，纯 HttpURLConnection） */
object Mcp {
    fun post(url: String, token: String, addBillArgs: JSONObject): Boolean = try {
        val body = JSONObject().apply {
            put("jsonrpc", "2.0")
            put("id", 1)
            put("method", "tools/call")
            put("params", JSONObject().apply {
                put("name", "add_bill")
                put("arguments", addBillArgs)
            })
        }.toString()

        val conn = (URL(url).openConnection() as HttpURLConnection).apply {
            requestMethod = "POST"
            connectTimeout = 6000
            readTimeout = 12000
            doOutput = true
            setRequestProperty("Content-Type", "application/json")
            setRequestProperty("Accept", "application/json, text/event-stream")
            if (token.isNotBlank()) setRequestProperty("Authorization", "Bearer $token")
        }
        conn.outputStream.use { it.write(body.toByteArray()) }
        val text = conn.inputStream.bufferedReader().readText()
        HookEntry.log("mcp resp: ${text.take(160)}")
        !text.contains("\"isError\":true")
    } catch (e: Exception) {
        HookEntry.log("mcp error: ${e.javaClass.simpleName} ${e.message}")
        false
    }
}