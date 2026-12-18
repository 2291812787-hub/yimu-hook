package top.webchangming.yimubook.hook

import de.robv.android.xposed.IXposedHookLoadPackage
import de.robv.android.xposed.XposedBridge
import de.robv.android.xposed.callbacks.XC_LoadPackage
import java.io.File

/**
 * 探针版：证明能进微信/支付宝进程，并导出真实类名。
 *
 * 为什么先做探针：
 *   微信 8.0.80 里 MMRichText 类名已变（8.0.43 才有），
 *   写死类名 = 静默失效。先拿现场真实类名，再写 hook。
 */
class HookEntry : IXposedHookLoadPackage {

    override fun handleLoadPackage(lp: XC_LoadPackage.LoadPackageParam) {
        if (lp.packageName !in TARGETS) return

        log("ENTER ${lp.packageName} pid=${android.os.Process.myPid()}")

        runCatching { probeClasses(lp) }
            .onFailure { log("probe failed: ${it.message}") }
    }

    private fun probeClasses(lp: XC_LoadPackage.LoadPackageParam) {
        val loader = lp.classLoader ?: run {
            log("classLoader is null"); return
        }

        val candidates = listOf(
            "com.tencent.kinda.framework.widget.base.MMRichText",
            "com.tencent.kinda.framework.widget.base.MMRichTextView",
            "com.tencent.kinda.framework.widget.base.KindaRichText",
            "com.tencent.mm.plugin.wallet_core.ui.view.WcPayMoneyTextView",
            "com.tencent.mm.ui.widget.MMTextView",
            "com.tencent.mm.ui.base.MMTextView",
            "com.alipay.mobile.nebula.webview.APWebView"
        )

        var found = 0
        candidates.forEach { name ->
            val cls = runCatching { Class.forName(name, false, loader) }.getOrNull()
            if (cls == null) {
                log("missing $name")
                return@forEach
            }
            found++
            log("FOUND $name")
            cls.declaredMethods.take(40).forEach { m ->
                log("   .${m.name}(${m.parameterTypes.joinToString { it.simpleName }})")
            }
        }

        if (found == 0) {
            log("没有候选类命中。需要在运行时枚举 Kinda 包下的类名。")
        }
    }

    /** 同时写系统日志和文件，确保探针一定留痕 */
    private fun log(msg: String) {
        val line = "[YimuHook] $msg"
        runCatching { XposedBridge.log(line) }
        runCatching { File(LOG_PATH).appendText("$line\n") }
    }

    companion object {
        private const val LOG_PATH = "/data/local/tmp/yimuhook.log"
        private val TARGETS = setOf(
            "com.tencent.mm",
            "com.eg.android.AlipayGphone"
        )
    }
}