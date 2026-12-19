package de.robv.android.xposed;

public final class XposedBridge {
    private XposedBridge() {}
    public static void log(String text) { }
    public static void log(Throwable t) { }

    public static class Unhook {
        public void unhook() { }
    }

    public static Unhook hookAllMethods(Class<?> c, String methodName, XC_MethodHook hook) { return null; }
}
