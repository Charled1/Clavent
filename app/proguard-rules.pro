# Release build. The app's own code is small and reached by name from several places (Shizuku user
# service, AIDL, accessibility/notification services, kotlinx.serialization), so it is kept whole; R8 shrinks and
# optimises the libraries.
-keep class dev.clavent.** { *; }

# Shizuku starts the user service by class name in another process and talks to it over AIDL.
-keep class rikka.shizuku.** { *; }
-keep class moe.shizuku.** { *; }

# Ktor / coroutines reference optional classes that are not on Android.
-dontwarn org.slf4j.**
-dontwarn io.netty.**
-dontwarn java.lang.management.**
-dontwarn javax.management.**
-dontwarn kotlinx.coroutines.debug.**
-dontwarn io.ktor.util.debug.**
-keepclassmembers class io.ktor.** { volatile <fields>; }
-keepclassmembers class kotlinx.coroutines.** { volatile <fields>; }
-keepnames class io.ktor.** { *; }

-keepattributes *Annotation*, InnerClasses, Signature, SourceFile, LineNumberTable

# sherpa-onnx (ADR-0052): the native library reads config fields and calls callbacks by their Kotlin names.
-keep class com.k2fsa.sherpa.onnx.** { *; }

# Media forge (ADR-0056): UniFFI bindings call into libclavent_forge.so through JNA, which looks up
# Structure fields, callback interfaces and native methods by name at runtime. R8 renaming or removing
# them made every forge tool fail in release ("native library is unavailable") while debug builds worked.
-keep class com.sun.jna.** { *; }
-keep class * implements com.sun.jna.** { *; }
-keep class uniffi.clavent_forge.** { *; }
-dontwarn java.awt.**

# The Blood brain: jni.c finds this class, its native method and the five calls it answers by name.
-keep class dev.clavent.brain.ChartGeometry { *; }
-keep class dev.clavent.brain.BrainNative { *; }
-keep class dev.clavent.brain.MiniEngine { *; }
