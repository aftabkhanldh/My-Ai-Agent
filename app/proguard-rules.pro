# RUAK AGENT Release R8 / ProGuard keep rules (AGP 9.4 full mode)

# Preserve generic signatures, annotations, and inner/enclosing class metadata
# required by kotlinx.serialization, Retrofit, Koin, Room, and OkHttp.
-keepattributes Signature,InnerClasses,EnclosingMethod
-keepattributes RuntimeVisibleAnnotations,RuntimeVisibleParameterAnnotations,AnnotationDefault,*Annotation*

# kotlinx.serialization (AGP 9 strict full mode requires explicit member keeps)
-keepclassmembers class kotlinx.serialization.json.** {
    *** Companion;
}
-keepclasseswithmembers class kotlinx.serialization.json.** {
    kotlinx.serialization.KSerializer serializer(...);
}
-keep class kotlinx.serialization.** { *; }
-keep,includedescriptorclasses class **$$serializer { *; }
-keepclassmembers class * {
    @kotlinx.serialization.Serializable <fields>;
}
-keepclassmembers @kotlinx.serialization.Serializable class * {
    *** Companion;
    <init>(...);
    kotlinx.serialization.KSerializer serializer(...);
}
-keepclassmembers class * extends kotlinx.serialization.internal.GeneratedSerializer {
    *;
}
-keepclassmembers class * {
    static ** Companion;
}
-keepclasseswithmembers class * {
    public static kotlinx.serialization.KSerializer serializer(...);
}

# App network DTOs, GitHub/Codespace/Bridge models, Settings, Agent V2, and AI SDK models
-keep class me.rerere.rikkahub.data.github.** { *; }
-keep class me.rerere.rikkahub.codespace.** { *; }
-keep class me.rerere.rikkahub.data.datastore.** { *; }
-keep class me.rerere.rikkahub.data.agent.** { *; }
-keep class me.rerere.rikkahub.data.connectors.** { *; }
-keep class me.rerere.rikkahub.data.model.** { *; }
-keep class me.rerere.rikkahub.data.sync.** { *; }
-keep class me.rerere.rikkahub.data.remote.** { *; }
-keep class me.rerere.rikkahub.agentv2.** { *; }
-keep class me.rerere.rikkahub.voice.VoiceSettingsSnapshot { *; }
-keep class me.rerere.rikkahub.voice.LiveUi { *; }
-keep class me.rerere.rikkahub.voice.LiveState { *; }
-keep class me.rerere.rikkahub.utils.SecretCipher { *; }
-keep class me.rerere.rikkahub.utils.SecretStringCodec { *; }
-keep class me.rerere.ai.** { *; }
-keep class me.rerere.common.security.** { *; }
-keep class me.rerere.common.http.** { *; }

# Room entities, DAOs, database, and migrations
-keep class * extends androidx.room.RoomDatabase {
    <init>();
}
-keep @androidx.room.Entity class * { *; }
-keep @androidx.room.Dao interface * { *; }
-keep class me.rerere.rikkahub.data.db.entity.** { *; }
-keep class me.rerere.rikkahub.data.db.dao.** { *; }

# org.json (used by CodespaceConnect, CodespaceTools, and BridgeClient)
-keep class org.json.** { *; }

# OkHttp, Okio, Retrofit, and Ktor HTTP client
-keep class okhttp3.** { *; }
-keep interface okhttp3.** { *; }
-keep class okio.** { *; }
-keep class retrofit2.** { *; }
-keepattributes Exceptions
-keepclassmembers,allowshrinking,allowobfuscation interface * {
    @retrofit2.http.* <methods>;
}
-keep class io.ktor.** { *; }

# AndroidX DataStore and Security / Keystore / Crypto
-keep class androidx.datastore.** { *; }
-keep class javax.crypto.** { *; }
-keep class android.security.keystore.** { *; }

# Keep enum values/valueOf (used in settings & serialization)
-keepclassmembers enum * {
    public static **[] values();
    public static ** valueOf(java.lang.String);
}

# Keep optional Termux / native bridge callbacks intact
-keep class com.termux.terminal.** { *; }

# Suppress optional desktop/TLS-provider warnings pulled in transitively by OkHttp/Ktor/JMDNS
-dontwarn okhttp3.**
-dontwarn okio.**
-dontwarn retrofit2.**
-dontwarn org.conscrypt.**
-dontwarn org.bouncycastle.**
-dontwarn org.openjsse.**
-dontwarn javax.annotation.**
-dontwarn kotlin.reflect.**
-dontwarn io.ktor.**
-dontwarn org.slf4j.**
