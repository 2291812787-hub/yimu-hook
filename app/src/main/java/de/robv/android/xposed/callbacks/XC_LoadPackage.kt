package de.robv.android.xposed.callbacks

import de.robv.android.xposed.XC_MethodHook

/** 编译期 stub */
object XC_LoadPackage {

    class LoadPackageParam {
        @JvmField var packageName: String = ""
        @JvmField var processName: String = ""
        @JvmField var classLoader: ClassLoader? = null
        @JvmField var isFirstApplication: Boolean = false
        @JvmField var appInfo: Any? = null
    }
}