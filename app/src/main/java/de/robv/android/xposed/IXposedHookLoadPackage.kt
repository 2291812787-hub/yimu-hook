package de.robv.android.xposed

import de.robv.android.xposed.callbacks.XC_LoadPackage

/** 编译期 stub，签名与 LSPosed 运行时一致 */
interface IXposedHookLoadPackage {
    @Throws(Throwable::class)
    fun handleLoadPackage(lpparam: XC_LoadPackage.LoadPackageParam)
}