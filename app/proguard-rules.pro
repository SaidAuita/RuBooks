# Preserve line numbers and annotations for diagnostics (AppDebugLog) and reflection
-keepattributes SourceFile,LineNumberTable,*Annotation*,Signature,InnerClasses,EnclosingMethod

# ---------------------------------------------------------------------------
# 1. libtorrent4j (SWIG JNI bridge: native C++ accesses Java fields/methods/ctors)
# ---------------------------------------------------------------------------
-keep class org.libtorrent4j.** { *; }
-dontwarn org.libtorrent4j.**

# ---------------------------------------------------------------------------
# 2. SMBJ + ASN.1 + MBassador event bus (uses @Handler reflection & Class.forName)
# ---------------------------------------------------------------------------
-keep class com.hierynomus.** { *; }
-keep class net.engio.mbassy.** { *; }
-dontwarn com.hierynomus.**
-dontwarn net.engio.mbassy.**

# BouncyCastle: SMBJ BCSecurityProvider instantiates lightweight org.bouncycastle.crypto.*
# directly; suppress optional/unused JVM-only references inside bcprov-jdk18on.
-dontwarn org.bouncycastle.**

# SLF4J (used by SMBJ)
-keep class org.slf4j.** { *; }
-dontwarn org.slf4j.**

# ---------------------------------------------------------------------------
# 3. Kotlinx Serialization (R8 full mode safe rules + app @Serializable models/enums)
# ---------------------------------------------------------------------------
-keepattributes RuntimeVisibleAnnotations,AnnotationDefault
-keep @kotlinx.serialization.Serializable class com.rubooks.app.** { *; }
-keep class com.rubooks.app.**$$serializer { *; }
-if @kotlinx.serialization.Serializable class **
-keepclassmembers class <1> {
    static <1>$Companion Companion;
}
-if @kotlinx.serialization.Serializable class ** {
    static **$* *;
}
-keepclassmembers class <2>$<3> {
    kotlinx.serialization.KSerializer serializer(...);
}
-if @kotlinx.serialization.Serializable class **
-keep @kotlinx.serialization.internal.GeneratedSerializer class <1>$$serializer {
    static <1>$$serializer INSTANCE;
    kotlinx.serialization.descriptors.SerialDescriptor getDescriptor();
}
-keepclassmembers class com.rubooks.app.** {
    *** Companion;
}

# ---------------------------------------------------------------------------
# 4. Android Components & WorkManager reflection constructors
# ---------------------------------------------------------------------------
-keep public class * extends androidx.work.ListenableWorker {
    public <init>(android.content.Context, androidx.work.WorkerParameters);
}
-keep class com.rubooks.app.player.PlaybackService { *; }
-keep class com.rubooks.app.torrent.TorrentDownloadService { *; }

# OkHttp / Conscrypt / Graal / AnimalSniffer optional platform warnings
-dontwarn okhttp3.internal.platform.**
-dontwarn org.conscrypt.**
-dontwarn org.bouncycastle.jsse.**
-dontwarn org.openjsse.**
