# ============================================================
# 2nd Mind — Offline AI Memory (primary-app) R8 / ProGuard Rules
# ============================================================
-keepattributes *Annotation*, InnerClasses, Signature, EnclosingMethod
-dontnote kotlinx.serialization.AnnotationsKt

# kotlinx.serialization (BLE protocol, Keystore bundle, Local AI DTOs & Benchmarks)
-keepclassmembers class kotlinx.serialization.json.** {
    *** Companion;
}
-keepclasseswithmembers class kotlinx.serialization.json.** {
    kotlinx.serialization.KSerializer serializer(...);
}

-keep,includedescriptorclasses class com.personalai.**$$serializer { *; }
-keepclassmembers class com.personalai.** {
    *** Companion;
}
-keepclasseswithmembers class com.personalai.** {
    kotlinx.serialization.KSerializer serializer(...);
}
-keep @kotlinx.serialization.Serializable class com.personalai.** { *; }

# Keep WorkManager workers & Hilt EntryPoints instantiated via reflection
-keep class * extends androidx.work.CoroutineWorker { *; }
-keep class * extends androidx.work.ListenableWorker { *; }
-keep @dagger.hilt.EntryPoint interface com.personalai.** { *; }

# Keep Room entities/enums serialized by name
-keepclassmembers enum com.personalai.** {
    public static **[] values();
    public static ** valueOf(java.lang.String);
}

# Keep dynamic feature AI runtime bridge and factory entrypoint
-keep @androidx.annotation.Keep class * { *; }
-keep class * implements com.personalai.primary.ai.contracts.DynamicAiRuntimeFactory {
    public <init>();
    *;
}
-keep class com.personalai.ai_runtime.** { *; }
-keep class com.personalai.recorder.audio.SileroOnnxVadEngine {
    public <init>(byte[], int, int);
    *;
}

# Keep in-app local AI runtimes (LiteRT-LM, ONNX Runtime, sherpa-onnx, whisper)
-keep class com.google.ai.edge.litertlm.** { *; }
-keep class ai.onnxruntime.** { *; }
-keep class com.k2fsa.sherpa.onnx.** { *; }
-keep class dev.ffmpegkit.whisper.** { *; }
-keep class net.zetetic.** { *; }
-dontwarn net.zetetic.**
-dontwarn com.google.ai.edge.litertlm.**
-dontwarn javax.annotation.**
-dontwarn org.conscrypt.**
-dontwarn org.bouncycastle.**
-dontwarn org.openjsse.**

# Keep Gson classes used internally by LiteRT-LM OpenApiTool JSON parsing
-keep class com.google.gson.** { *; }
-dontwarn com.google.gson.**

# Strip verbose/debug logging in release builds (privacy + DEX size)
-assumenosideeffects class android.util.Log {
    public static boolean isLoggable(java.lang.String, int);
    public static int v(...);
    public static int d(...);
}
