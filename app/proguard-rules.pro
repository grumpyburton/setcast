# RootEncoder logs RTMP publish commands, which contain the stream key. Drop those logs.
-assumenosideeffects class android.util.Log {
    public static int v(...);
    public static int d(...);
    public static int i(...);
}
# Called from native code.
-keep class com.serenegiant.usb.** { *; }
-keep class com.herohan.uvcapp.** { *; }
-dontwarn org.slf4j.**
-dontwarn org.bouncycastle.**

# FanoutStream reads this field to run preview changes on the render thread.
-keepclassmembers class com.pedro.library.view.GlStreamInterface { java.util.concurrent.ExecutorService executor; }
