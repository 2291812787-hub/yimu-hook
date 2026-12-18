package de.robv.android.xposed.callbacks

/**
 * 编译期 stub，签名必须与 LSPosed 运行时真实类一致。
 * 不一致会导致运行时 NoSuchMethodError / NoSuchFieldError。
 */
object XC_LoadPackage {

    open class LoadPackageParam {
        @JvmField var packageName: String = ""
        @JvmField var processName: String = ""
        @JvmField var classLoader: ClassLoader? = null
        @JvmField var isFirstApplication: Boolean = false
        @JvmField var appInfo: Any? = null
        @JvmField var isSystemServer: Boolean = false
        @JvmField var appInfoUnsafe: Any? = null
    }
}