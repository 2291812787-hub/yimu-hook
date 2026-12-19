package top.webchangming.yimubook.hook

import de.robv.android.xposed.IXposedHookLoadPackage
import de.robv.android.xposed.XposedBridge
import de.robv.android.xposed.callbacks.XC_LoadPackage
import java.io.File

/**
 * 探针 v4：找到真实的 XposedBridge 类（运行时被混淆）。
 *
 * 已知：de.robv.android.xposed.XposedBridge 在运行时不存在，
 * LSPosed 把它混淆成 q.ipzYi.rbR.u.RuOnzi.l.XposedBridge。
 * 所以通过 LoadPackageParam 实例的类加载器去定位。
 */
class HookEntry : IXposedHookLoadPackage {

    override fun handleLoadPackage(lp: XC_LoadPackage.LoadPackageParam) {
        if (lp.packageName != "com.tencent.mm") return
        log("ENTER ${lp.packageName}")

        try {
            // lp 这个实例是框架创建的，它的 Class 来自框架 ClassLoader
            val frameCls = lp.javaClass
            log("param class = ${frameCls.name}")
            log("param loader = ${frameCls.classLoader}")

            val bridge = Class.forName("de.robv.android.xposed.XposedBridge",
                false, frameCls.classLoader)
            log("bridge = $bridge")
            bridge.declaredMethods.forEach { m ->
                log("API ${m.returnType.simpleName} ${m.name}(${m.parameterTypes.joinToString(",") { it.simpleName }})")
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