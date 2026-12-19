package de.robv.android.xposed;

public final class XposedHelpers {
    private XposedHelpers() {}
    public static Class<?> findClass(String name, ClassLoader loader) { return null; }
    public static void findAndHookMethod(Class<?> c, String name, Object... params) { }
    public static void findAndHookMethod(String className, ClassLoader loader, String name, Object... params) { }
}
