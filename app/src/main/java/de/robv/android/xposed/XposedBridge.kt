package de.robv.android.xposed

/**
 * Xposed API 的最小 stub。
 *
 * 为什么自己写：Xposed API 不在 Maven Central，CI 拉不到。
 * 编译期只需签名，运行期由 LSPosed 注入真实实现。
 */
object XposedBridge {

    @JvmStatic
    fun log(msg: String) {
        // 运行期本方法被框架替换。这里同时落盘，保证探针一定留痕。
        try {
            java.io.File("/data/local/tmp/yimuhook.log").appendText("$msg\n")
        } catch (_: Throwable) { }
    }
}