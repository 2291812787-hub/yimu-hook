package de.robv.android.xposed

/**
 * 编译期 stub。
 * 运行期由 LSPosed 注入真实实现，这里只要保证签名一致。
 */
class XC_MethodHook {
    class MethodHookParam {
        @JvmField var method: java.lang.reflect.Member? = null
        @JvmField var thisObject: Any? = null
        @JvmField var args: Array<Any?> = emptyArray()
        @JvmField var result: Any? = null

        fun getObjectExtra(key: String): Any? = null
        fun setObjectExtra(key: String, value: Any?) { }
    }

    open fun beforeHookedMethod(param: MethodHookParam) { }
    open fun afterHookedMethod(param: MethodHookParam) { }
}