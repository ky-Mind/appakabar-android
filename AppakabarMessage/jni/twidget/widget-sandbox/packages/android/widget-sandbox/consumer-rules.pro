# Called from JNI (quickjs_jni.c) by name; @Keep covers them too, this is the belt.
-keepclassmembers class org.appakabar.widgetsandbox.QuickJSContext {
    private java.lang.Object dispatch(int, byte[][]);
    private void raise(byte[]);
}
-keep class org.appakabar.widgetsandbox.HostReturn$ArrayBuffer { byte[] bytes; }
-keep class org.appakabar.widgetsandbox.HostReturn$Null { *; }
-keepclassmembers class org.appakabar.widgetsandbox.RendererWebView$Bridge {
    @android.webkit.JavascriptInterface <methods>;
}
