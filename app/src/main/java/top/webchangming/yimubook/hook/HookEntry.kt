package top.webchangming.yimubook.hook

import de.robv.android.xposed.IXposedHookLoadPackage
import de.robv.android.xposed.XposedBridge
import de.robv.android.xposed.callbacks.XC_LoadPackage
import java.io.File
import java.lang.reflect.Method

/**
 * 探针 v5：LSPosed 把 Xposed API 全部混淆重命名了。
 * 已知真实类名：q.ipzYi.rbR.u.RuOnzi.l.XposedBridge（每次编译可能变）。
 *
 * 做法：从 LoadPackageParam 所在包名推导 XposedBridge 的真实类名 ——
 *   q.ipzYi.rbR.u.RuOnzi.l.callbacks.XC_LoadPackage$LoadPackageParam
 *   → q.ipzYi.rbR.u.RuOnzi.l.XposedBridge
 */
class HookEntry : IXposedHookLoadPackage {

    override fun handleLoadPackage(lp: XC_LoadPackage.LoadPackageParam) {
        if (lp.packageName != "com.tencent.mm") return
        log("ENTER")

        try {
            val paramCls = lp.javaClass
            val frameLoader = paramCls.classLoader
            // 从 ...callbacks.XC_LoadPackage$LoadPackageParam 推出根包
            val full = paramCls.name                      // q.ipzYi.rbR.u.RuOnzi.l.callbacks.XC_LoadPackage$LoadPackageParam
            val root = full.substringBefore(".callbacks")  // q.ipzYi.rbR.u.RuOnzi.l
            log("root=$root")

            val bridge = Class.forName("$root.XposedBridge", false, frameLoader)
            log("bridge=$bridge")

            bridge.declaredMethods.forEach { m ->
                log("API ${m.returnType.name} ${m.name}(${m.parameterTypes.joinToString(",") { it.name }})")
            }
        } catch (t: Throwable) {
            log("FAIL ${t.javaClass.simpleName}: ${t.message}")
        }
    }

    private fun log(msg: String) {
        runCatching { XposedBridge.log("[YimuHook] $msg") }
        runCatching { File("/data/local/tmp/yimuhook.log").appendText("[YimuHook] $msg\n") }
    }
}