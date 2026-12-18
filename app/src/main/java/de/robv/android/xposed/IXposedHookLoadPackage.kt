package de.robv.android.xposed

/** 编译期 stub，运行期由框架替换 */
interface IXposedHookLoadPackage {
    @Throws(Throwable::class)
    fun handleLoadPackage(lpparam: XC_LoadPackage.LoadPackageParam)
}