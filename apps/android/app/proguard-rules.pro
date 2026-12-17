# kotlinx.serialization keeps what it needs through its own rules; nothing extra yet.
-repackageclasses
-allowaccessmodification
-renamesourcefileattribute ""

# ML Kit constructs its registrars by the names in the manifest. The firebase-components it
# brings (16.1.0) keeps the classes but not their constructors, and with none 打码 finds nothing.
-keep class com.google.mlkit.** implements com.google.firebase.components.ComponentRegistrar { void <init>(); }

# Strip ML Kit's background Firelog telemetry pings and their generated event-schema encoders.
-assumenosideeffects class com.google.android.gms.internal.mlkit_common.zzsh { void zz*(...); }
-assumenosideeffects class com.google.android.gms.internal.mlkit_common.zzrz { void zz*(...); }
-assumenosideeffects class com.google.android.gms.internal.mlkit_vision_common.zzmj { void zz*(...); }
-assumenosideeffects class com.google.android.gms.internal.mlkit_vision_common.zzmc { void zz*(...); }
-assumenosideeffects class com.google.android.gms.internal.mlkit_vision_face.zzoc { void zz*(...); }
-assumenosideeffects class com.google.android.gms.internal.mlkit_vision_face.zzob { void zz*(...); }
-assumenosideeffects class com.google.android.gms.internal.mlkit_vision_face.zzoe { void zzc(...); }
-assumenosideeffects class com.google.mlkit.vision.face.internal.zzh { void zzg(com.google.android.gms.internal.mlkit_vision_face.zzks, long, com.google.mlkit.vision.common.InputImage, int, int); }
-assumenosideeffects class com.google.android.gms.internal.mlkit_vision_text_common.zzxc { void zz*(...); }
-assumenosideeffects class com.google.android.gms.internal.mlkit_vision_text_common.zzwr { void zz*(...); }
-assumenosideeffects class com.google.android.gms.internal.mlkit_vision_text_common.zzxe { void zzb(...); }
-assumenosideeffects class com.google.mlkit.vision.text.internal.TextRecognizerTaskWithResource { void zzf(com.google.android.gms.internal.mlkit_vision_text_common.zzqn, long, com.google.mlkit.vision.common.InputImage); }
-assumenosideeffects class com.google.mlkit.vision.text.internal.LoggingUtils { void zzb(...); }
-assumevalues class com.google.android.gms.internal.mlkit_vision_text_common.zzqo { static com.google.android.gms.internal.mlkit_vision_text_common.zzqo * return null; }
-assumevalues class com.google.android.gms.internal.mlkit_vision_text_common.zzqn { static com.google.android.gms.internal.mlkit_vision_text_common.zzqn * return null; }
-assumevalues class com.google.android.gms.internal.mlkit_vision_face.zzks { static com.google.android.gms.internal.mlkit_vision_face.zzks * return null; }
-assumenosideeffects interface com.google.android.datatransport.Transport { void send(...); void schedule(...); }
-assumenosideeffects class com.google.android.datatransport.runtime.TransportRuntime { void initialize(...); }
-assumenosideeffects class com.google.android.datatransport.cct.CctBackendFactory { com.google.android.datatransport.runtime.backends.TransportBackend create(...) return null; }
-assumenosideeffects class com.google.android.datatransport.cct.CctTransportBackend {
    com.google.android.datatransport.runtime.backends.BackendResponse send(...) return null;
    com.google.android.datatransport.runtime.EventInternal decorate(...) return null;
}
-assumenosideeffects class com.google.android.datatransport.cct.internal.AutoBatchedLogRequestEncoder { void configure(...); }

# EmojiCompatInitializer is removed from the manifest; fold its check and default config so R8 drops emoji2.
-assumenosideeffects class androidx.emoji2.text.EmojiCompat { boolean isConfigured() return false; }
-assumenosideeffects class androidx.emoji2.text.DefaultEmojiCompatConfig { androidx.emoji2.text.FontRequestEmojiCompatConfig create(...) return null; }
-assumenosideeffects class androidx.emoji2.text.EmojiCompatInitializer { void delayUntilFirstResume(...); void loadEmojiCompat(...); }

# The phone app reads EXIF metadata only (location blanking uses @hyoban/data-spec / Location.kt).
-assumenosideeffects class androidx.exifinterface.media.ExifInterface { void saveAttributes(); }

# Android 13 (API 33) is minSdk; let R8 fold pre-API-33 compatibility branches while keeping >= 34 runtime checks.
-assumevalues class android.os.Build$VERSION {
    static int SDK_INT return 33..2147483647;
}

# Fold OkHttp's JVM and pre-Android-10 platform checks on Android 13+ so R8 drops BouncyCastle, Conscrypt, OpenJSSE, Jdk9 and legacy AndroidPlatform adapters.
-assumenosideeffects class okhttp3.internal.platform.Platform$Companion { boolean isAndroid() return true; }

# Shizuku constructs the shell service by its manifest-independent class name.
-keep class cc.hyoban.moments.sidekey.KeyBridge { *; }
