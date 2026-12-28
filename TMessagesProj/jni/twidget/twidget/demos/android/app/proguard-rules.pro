# The native code looks these up by name and signature.
-keepclasseswithmembernames,includedescriptorclasses class * {
    native <methods>;
}
-keep class org.appakabar.widgetsandbox.litehtml.LitehtmlBackend {
    public <methods>;
}
-keep interface org.appakabar.widgets.WidgetHostNative$RendererBridge { *; }
-keep interface org.appakabar.widgets.WidgetHostNative$Listener { *; }
-keep class * implements org.appakabar.widgets.WidgetHostNative$RendererBridge { public <methods>; }
-keep class * implements org.appakabar.widgets.WidgetHostNative$Listener { public <methods>; }
