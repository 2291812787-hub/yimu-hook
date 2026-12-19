package top.webchangming.yimubook.hook

import de.robv.android.xposed.IXposedHookLoadPackage
import de.robv.android.xposed.XposedBridge
import de.robv.android.xposed.callbacks.XC_LoadPackage
import java.io.File

/**
 * 探针 v2：微信 8.0.80 里支付页用的是 MMKRichText（不是老的 MMRichText）。
 * 这里把它的方法列表完整打印出来，确定 hook 点。
 */
class HookEntry : IXposedHookLoadPackage {

    override fun handleLoadPackage(lp: XC_LoadPackage.LoadPackageParam) {
        if (lp.packageName !in TARGETS) return
        log("ENTER ${lp.packageName} pid=${android.os.Process.myPid()}")
        runCatching { probe(lp) }.onFailure { log("probe failed: ${it.message}") }
    }

    private fun probe(lp: XC_LoadPackage.LoadPackageParam) {
        val loader = lp.classLoader ?: return

        val candidates = listOf(
            "com.tencent.kinda.framework.widget.base.MMKRichText",
            "com.tencent.kinda.framework.widget.base.MMKTextView",
            "com.tencent.kinda.framework.widget.base.KindaTextView",
            "com.tencent.mm.ui.widget.MMTextView"
        )

        for (name in candidates) {
            val cls = runCatching { Class.forName(name, false, loader) }.getOrNull()
            if (cls == null) { log("missing $name"); continue }
            log("FOUND $name")
            runCatching {
                // 打印所有方法签名，重点找 setText/appendText/append
                cls.declaredMethods
                    .filter { m ->
                        val n = m.name
                        n.contains("Text", true) || n.contains("append", true) ||
                                n.contains("set", true) && m.parameterTypes.size == 1
                    }
                    .take(30)
                    .forEach { m ->
                        log("   .${m.name}(${m.parameterTypes.joinToString { it.simpleName }})")
                    }
            }
            // 父类也看一眼
            runCatching { log("   super=${cls.superclass?.name}") }
        }
    }

    private fun log(msg: String) {
        runCatching { XposedBridge.log("[YimuHook] $msg") }
        runCatching { File(LOG).appendText("[YimuHook] $msg\n") }
    }

    companion object {
        private const val LOG = "/data/local/tmp/yimuhook.log"
        private val TARGETS = setOf("com.tencent.mm", "com.eg.android.AlipayGphone")
    }
}