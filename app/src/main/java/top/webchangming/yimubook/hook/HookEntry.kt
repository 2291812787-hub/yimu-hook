package top.webchangming.yimubook.hook

import de.robv.android.xposed.IXposedHookLoadPackage
import de.robv.android.xposed.XposedBridge
import de.robv.android.xposed.callbacks.XC_LoadPackage
import java.io.File

/**
 * 探针 v3：不再猜 XposedBridge 的方法签名，
 * 直接把它的全部方法（含返回类型）打印出来。
 */
class HookEntry : IXposedHookLoadPackage {

    override fun handleLoadPackage(lp: XC_LoadPackage.LoadPackageParam) {
        if (lp.packageName != "com.tencent.mm") return
        log("ENTER ${lp.packageName}")
        try {
            // XposedBridge 在运行时被混淆，按已知全名找不到，
            // 但可以通过我们自己声明的接口所在包拿到同包下的类
            val bridge = Class.forName("de.robv.android.xposed.XposedBridge", false, lp.classLoader)
            log("bridge=$bridge")
            bridge.declaredMethods.forEach { m ->
                val params = m.parameterTypes.joinToString(",") { it.simpleName }
                log("API ${m.returnType.simpleName} ${m.name}($params)")
            }
            bridge.declaredFields.forEach { f ->
                log("FIELD ${f.type.simpleName} ${f.name}")
            }
        } catch (t: Throwable) {
            log("probe failed ${t.javaClass.name}: ${t.message}")
            t.stackTrace.take(4).forEach { log("  at $it") }
        }
    }

    private fun log(msg: String) {
        runCatching { XposedBridge.log("[YimuHook] $msg") }
        runCatching { File("/data/local/tmp/yimuhook.log").appendText("[YimuHook] $msg\n") }
    }
}