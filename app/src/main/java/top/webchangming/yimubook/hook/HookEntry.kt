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


            // XC_MethodHook 是抽象类（不是接口），必须继承。
            val hookAll = bridgeCls.declaredMethods.firstOrNull {
                it.name == "hookAllMethods" && it.parameterTypes.size == 3
            } ?: throw IllegalStateException("hookAllMethods not found")
            hookAll.isAccessible = true

            // ★ 核心 hook：微信把付款信息写入 SQLite 的 AppMessage 表。
            //   实证来源：AutoAccounting 的 DatabaseHooker、Wechatxposed 的 ReceivingHook。
            //   ContentValues 此时还是明文（加密发生在落盘之后）。
            //   type=5 二维码收付款 / 2000 转账 / 2001 红包
            val dbClasses = listOf(
                "com.tencent.wcdb.database.SQLiteDatabase",
                "com.tencent.wcdb.compat.SQLiteDatabase"
            )

            // insert 和 insertWithOnConflict 都要挂：
            // 微信实际用的是 insertWithOnConflict（AutoAccounting 源码即如此）
            for (dbCls in dbClasses.filter {
                runCatching { Class.forName(it, false, lp.classLoader) }.isSuccess
            }) {
              for (m in listOf("insert", "insertWithOnConflict")) {
                runCatching {
                    hookAll.invoke(null, dbCls, m,
                        object : de.robv.android.xposed.XC_MethodHook() {
                            override fun afterHookedMethod(param: MethodHookParam?) {
                                runCatching {
                                    val args = param?.args ?: return
                                    val table = args.getOrNull(0) as? String ?: return
                                    val cv = args.filterIsInstance<android.content.ContentValues>()
                                        .firstOrNull() ?: return
                                    PayBuffer.onTableWrite(table, cv)
                                }
                            }
                        })
                    log("hooked ${dbCls.substringAfterLast('.')}.$m")
                }.onFailure { log("skip $m: ${it.message}") }
              }
            }

            // 支付结果 Activity 启动时带着数据，hook onCreate 把 Intent extras 全打出来
            val payUIs = listOf(
                "com.tencent.mm.plugin.remittance.ui.RemittanceDetailUI",
                "com.tencent.mm.plugin.remittance.ui.RemittanceFinishUI",
                "com.tencent.mm.plugin.wallet.pay.ui.WalletPayUI",
                "com.tencent.mm.plugin.wallet.pay.ui.WalletPayResultUI",
                "com.tencent.mm.plugin.wallet_core.ui.WalletPayResultUI",
                "com.tencent.mm.plugin.offline.ui.WalletOfflineEntranceUI"
            )
            for (ui in payUIs) {
                runCatching {
                    val c = Class.forName(ui, false, lp.classLoader)
                    hookAll.invoke(null, c, "onCreate", object : de.robv.android.xposed.XC_MethodHook() {
                        override fun afterHookedMethod(param: MethodHookParam?) {
                            runCatching {
                                val act = param?.thisObject ?: return
                                val getIntent = act.javaClass.getMethod("getIntent")
                                val intent = getIntent.invoke(act) as? android.content.Intent ?: return
                                val ex = intent.extras ?: return
                                HookEntry.log("UI ${c.simpleName} extras:")
                                ex.keySet().forEach { k ->
                                    HookEntry.log("   $k = ${ex.get(k)}")
                                }
                            }
                        }
                    })
                    log("hooked ${c.simpleName}.onCreate")
                }.onFailure { log("skip $ui") }
            }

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


    private var mcpUrl = "http://127.0.0.1:8067/mcp"
    private var mcpToken = ""

    private val seenCls = HashSet<String>()

    /** 支付类被加载时记录类名——这些类名用于下一步定位真正的渲染点 */
    @Synchronized
    fun noteClass(name: String, cls: Class<*>?) {
        if (cls == null || !seenCls.add(name)) return
        HookEntry.log("CLS $name")
    }

    /** 诊断计数器：记录前 60 次非聊天表的写入 */
    private var tableHits = 0

    /**
     * 处理微信写库。
     * AppMessage 表：type 5=二维码收付款 2000=转账 2001=红包
     */
    @Synchronized
    fun onTableWrite(table: String, cv: android.content.ContentValues) {
        // 诊断：记录前 60 次写入（不含 message 聊天表）
        if (table != "message" && tableHits < 60) {
            tableHits++
            HookEntry.log("TABLE[$tableHits] $table keys=${cv.keySet().joinToString(",")}")
        }
        // 自动记账源码实证：微信支付数据在两张表
        //   AppMessage : type=5(二维码收付款) 2000(转账)
        //   message    : type=419430449(转账) 436207665(红包) 318767153(消息盒子)
        if (table != "AppMessage" && table != "message") return

        val type = cv.getAsInteger("type") ?: 0
        HookEntry.log("HITTABLE=$table type=$type")

        // AppMessage 用 description；message 表用 content（XML）
        val desc = cv.getAsString("description").orEmpty()
        val content = cv.getAsString("content").orEmpty()
        val title = cv.getAsString("title").orEmpty()

        val text = listOf(title, desc, content).filter { it.isNotBlank() }.joinToString(" ")
        HookEntry.log("  keys=${cv.keySet().joinToString(",")}")
        HookEntry.log("  text=${text.take(150)}")

        val amount = extractMoney(desc)
            ?: extractMoney(content)
            ?: extractMoney(title)
            ?: run {
                HookEntry.log("  未解析到金额")
                return
            }
        if (amount <= 0) return

        val account = extractAccount(desc + " " + title)
        val remark = listOf(title, desc.lineSequence().firstOrNull().orEmpty())
            .filter { it.isNotBlank() }.distinct().joinToString(" · ").take(90)

        HookEntry.log("PAY amount=$amount account=$account")
        writeBill(amount, account, remark)
    }

    /** 从「付款金额￥1.00」「收款金额￥5.00」里取数值 */
    private fun extractMoney(text: String): Double? {
        if (text.isBlank()) return null
        Regex("""[¥￥]\s*(\d+(?:\.\d{1,2})?)""").find(text)?.let {
            return it.groupValues[1].toDoubleOrNull()
        }
        Regex("""金额\s*[:：]?\s*(\d+(?:\.\d{1,2})?)""").find(text)?.let {
            return it.groupValues[1].toDoubleOrNull()
        }
        return null
    }

    private fun extractAccount(text: String): String = when {
        text.contains("零钱") -> "微信钱包"
        text.contains("花呗") -> "花呗"
        text.contains("招商") -> "招商银行"
        text.contains("平安") -> "平安银行信用卡"
        else -> ""
    }

    /** 写进一木：MCP 优先，失败退回 URL Scheme */
    fun writeBill(amount: Double, account: String, remark: String) {
        val cat = pickCategory(remark)
        val now = java.text.SimpleDateFormat("yyyy-MM-dd HH:mm", Locale.CHINA).format(java.util.Date())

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
        if (!ok) {
            ok = YimuScheme.addBill(amount, account, "", remark.ifBlank { "微信支付" }, now)
            HookEntry.log("scheme fallback=$ok")
        }
    }

    fun pickCategory(text: String): String = when {
        Regex("餐|饭|外卖|奶茶|咖啡|水果").containsMatchIn(text) -> "食品餐饮"
        Regex("纸|日用|清洁|洗衣|收纳").containsMatchIn(text) -> "生活/日用"
        Regex("衣|裤|鞋|护肤").containsMatchIn(text) -> "服饰/个护"
        Regex("打车|地铁|公交|加油|停车").containsMatchIn(text) -> "出行交通"
        Regex("药|医院").containsMatchIn(text) -> "医疗保健"
        else -> "生活/日用"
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
