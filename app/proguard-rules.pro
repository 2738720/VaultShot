# VaultShot ProGuard / R8 Rules

# Keep stack trace line numbers readable
-keepattributes SourceFile,LineNumberTable
-keepattributes Signature,InnerClasses,EnclosingMethod,RuntimeVisibleAnnotations,RuntimeVisibleParameterAnnotations,AnnotationDefault

# Keep JNI native methods across all libraries (ML Kit, SQLite, etc.)
-keepclasseswithmembernames,includedescriptorclasses class * {
    native <methods>;
}

# =====================================================================
# Kotlin Serialization & Type-Safe Navigation Compose Routes
# =====================================================================
-keepattributes *Annotation*, InnerClasses
-dontnote kotlinx.serialization.AnnotationsKt

-keepclassmembers class kotlinx.serialization.json.** {
    *** Companion;
}
-keepclasseswithmembers class kotlinx.serialization.json.** {
    kotlinx.serialization.KSerializer serializer(...);
}

-keep,includedescriptorclasses class com.vaultshot.app.ui.navigation.**$$serializer { *; }
-keepclassmembers class com.vaultshot.app.ui.navigation.** {
    *** Companion;
}
-keepclasseswithmembers class com.vaultshot.app.ui.navigation.** {
    kotlinx.serialization.KSerializer serializer(...);
}
-keep @kotlinx.serialization.Serializable class ** { *; }

# =====================================================================
# Jetpack Compose
# =====================================================================
-keep class androidx.compose.** { *; }
-dontwarn androidx.compose.**

# =====================================================================
# Room Database (Entities, DAOs, Generated Impl, FTS)
# =====================================================================
-keep class * extends androidx.room.RoomDatabase { *; }
-keep @androidx.room.Entity class * { *; }
-keep @androidx.room.Dao class * { *; }
-keep @androidx.room.Database class * { *; }
-keep class com.vaultshot.app.data.local.** { *; }
-dontwarn androidx.room.paging.**

# =====================================================================
# WorkManager & Home Screen AppWidgets
# =====================================================================
-keep class com.vaultshot.app.domain.worker.** { *; }
-keep class com.vaultshot.app.widget.** { *; }

# =====================================================================
# ML Kit (Text Recognition, Barcode Scanning, Object Detection, Image Labeling, Translate, Language ID)
# =====================================================================
-keep class com.google.mlkit.** { *; }
-keep class com.google.mlkit.nl.** { *; }
-keep class com.google.mlkit.nl.translate.** { *; }
-keep class com.google.mlkit.common.model.** { *; }
-keep class com.google.android.gms.internal.mlkit_translate.** { *; }
-keep class com.google.android.gms.internal.mlkit_common.** { *; }
-keep class com.google.android.gms.internal.mlkit_** { *; }
-keep class com.google.android.odml.** { *; }
-keep class com.google.android.libraries.vision.** { *; }
-keep class * implements com.google.firebase.components.ComponentRegistrar { *; }
-dontwarn com.google.mlkit.**
-dontwarn com.google.android.gms.**

# =====================================================================
# ML Kit Subject Segmentation & Face Detection
# =====================================================================
-keep class com.google.mlkit.vision.segmentation.** { *; }
-keep class com.google.mlkit.vision.face.** { *; }
-keep class com.google.android.gms.internal.mlkit_vision_subject_segmentation.** { *; }
-keep class com.google.android.gms.internal.mlkit_vision_face.** { *; }

# =====================================================================
# MediaPipe Tasks Vision (On-Device ImageEmbedder) & Protobuf / Flogger
# =====================================================================
-keep class com.google.mediapipe.** { *; }
-keep class com.google.protobuf.** { *; }
-keep class * extends com.google.protobuf.GeneratedMessageLite { *; }
-keepclassmembers class * extends com.google.protobuf.GeneratedMessageLite { *; }
-keep class com.google.common.flogger.** { *; }
-dontwarn com.google.mediapipe.**
-dontwarn com.google.protobuf.**
-dontwarn com.google.common.flogger.**

# =====================================================================
# Media3 ExoPlayer & UI
# =====================================================================
-keep class androidx.media3.** { *; }
-dontwarn androidx.media3.**

# =====================================================================
# Optional JVM / Networking References (OkHttp / Kotlin Coroutines)
# =====================================================================
-dontwarn org.conscrypt.**
-dontwarn org.bouncycastle.**
-dontwarn org.openjsse.**
-dontwarn javax.annotation.**
-dontwarn java.lang.invoke.**
