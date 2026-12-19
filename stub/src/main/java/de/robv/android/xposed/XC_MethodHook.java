package de.robv.android.xposed;

public class XC_MethodHook {
    public static class MethodHookParam {
        public java.lang.reflect.Member method;
        public Object thisObject;
        public Object[] args;
        public Object result;
        public Object getObjectExtra(String key) { return null; }
        public void setObjectExtra(String key, Object value) { }
    }
    protected void beforeHookedMethod(MethodHookParam param) throws Throwable { }
    protected void afterHookedMethod(MethodHookParam param) throws Throwable { }
}
