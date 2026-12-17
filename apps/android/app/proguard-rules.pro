# kotlinx.serialization keeps what it needs through its own rules; nothing extra yet.

# ML Kit constructs its registrars by the names in the manifest. The firebase-components it
# brings (16.1.0) keeps the classes but not their constructors, and with none 打码 finds nothing.
-keep class * implements com.google.firebase.components.ComponentRegistrar { void <init>(); }

# Strip ML Kit's background Firelog telemetry pings and their generated event-schema encoders.
-assumenosideeffects class com.google.android.gms.internal.mlkit_common.zzsh { void zz*(...); }
-assumenosideeffects class com.google.android.gms.internal.mlkit_common.zzrz { void zz*(...); }
-assumenosideeffects class com.google.android.gms.internal.mlkit_vision_common.zzmj { void zz*(...); }
-assumenosideeffects class com.google.android.gms.internal.mlkit_vision_common.zzmc { void zz*(...); }
-assumenosideeffects class com.google.android.gms.internal.mlkit_vision_face.zzoc { void zz*(...); }
-assumenosideeffects class com.google.android.gms.internal.mlkit_vision_face.zzob { void zz*(...); }
-assumenosideeffects class com.google.android.gms.internal.mlkit_vision_text_common.zzxc { void zz*(...); }
-assumenosideeffects class com.google.android.gms.internal.mlkit_vision_text_common.zzwr { void zz*(...); }
-assumenosideeffects interface com.google.android.datatransport.Transport { void send(...); void schedule(...); }

# Shizuku constructs the shell service by its manifest-independent class name.
-keep class cc.hyoban.moments.sidekey.KeyBridge { *; }
