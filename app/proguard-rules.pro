# =====================================================================
# LanLink R8 / ProGuard Rules — Preserves 100% of Runtime Functionality
# =====================================================================

# Keep kotlinx.serialization annotations, companions, and all LanLink protocol models
-keepattributes *Annotation*, InnerClasses, Signature, EnclosingMethod
-dontnote kotlinx.serialization.AnnotationsKt
-keepclassmembers class kotlinx.serialization.json.** {
    *** Companion;
}
-keepclasseswithmembers class * {
    public static kotlinx.serialization.KSerializer serializer(...);
}
-keep,includedescriptorclasses class com.lanlink.domain.model.**$$serializer { *; }
-keep,includedescriptorclasses class com.lanlink.network.protocol.**$$serializer { *; }
-keep,includedescriptorclasses class com.lanlink.network.security.**$$serializer { *; }
-keep,includedescriptorclasses class com.lanlink.network.discovery.**$$serializer { *; }
-keep,includedescriptorclasses class com.lanlink.network.transfer.**$$serializer { *; }
-keep class com.lanlink.domain.model.** { *; }
-keep class com.lanlink.network.protocol.** { *; }
-keep class com.lanlink.network.security.HandshakeMessage { *; }
-keep class com.lanlink.network.discovery.UdpHeartbeatBeacon { *; }
-keep class com.lanlink.network.transfer.TransferStreamRequest { *; }
-keep class com.lanlink.network.transfer.TransferStreamHeader { *; }

# Keep Room database & generated _Impl classes
-keep class * extends androidx.room.RoomDatabase
-keep @androidx.room.Entity class *
-keep class com.lanlink.data.local.db.** { *; }

# Keep WebRTC native JNI bindings (required for host-only voice & video calls)
-keep class org.webrtc.** { *; }
-dontwarn org.webrtc.**

# Keep CameraX camera2 & video capture internals (required for 1:1 circular video notes)
-keep class androidx.camera.** { *; }
-dontwarn androidx.camera.**

# Keep BouncyCastle Ed25519 / X25519 / HKDF / SHA-256 primitives we use; let R8 strip the rest
-keep class org.bouncycastle.crypto.generators.Ed25519KeyPairGenerator { *; }
-keep class org.bouncycastle.crypto.generators.X25519KeyPairGenerator { *; }
-keep class org.bouncycastle.crypto.generators.HKDFBytesGenerator { *; }
-keep class org.bouncycastle.crypto.signers.Ed25519Signer { *; }
-keep class org.bouncycastle.crypto.digests.SHA256Digest { *; }
-keep class org.bouncycastle.crypto.params.Ed25519** { *; }
-keep class org.bouncycastle.crypto.params.X25519** { *; }
-keep class org.bouncycastle.crypto.params.HKDFParameters { *; }
-keep class org.bouncycastle.math.ec.rfc7748.** { *; }
-keep class org.bouncycastle.math.ec.rfc8032.** { *; }
-dontwarn org.bouncycastle.**
