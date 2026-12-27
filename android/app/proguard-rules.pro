# ViNext Tactile R8 / ProGuard Rules

# Preserve JNI entry points
-keepclasseswithmembernames class com.vinext.tactile.core.NativeTactileEngine {
    native <methods>;
}
-keep class com.vinext.tactile.core.NativeTactileEngine { *; }

# Preserve Accessibility, Overlay, and Quick Settings services referenced by Manifest
-keep class com.vinext.tactile.service.** { *; }

# Keep reflective Shizuku / hidden DisplayManagerGlobal hooks safely optional
-dontwarn rikka.shizuku.**
-dontwarn android.view.SurfaceControl
-dontwarn android.hardware.display.DisplayManagerGlobal

# Keep Kotlin metadata minimally intact for reflection & crash readability
-keepattributes SourceFile,LineNumberTable
-renamesourcefileattribute SourceFile
