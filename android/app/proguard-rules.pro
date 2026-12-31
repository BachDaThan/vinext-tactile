# Retain the independent legacy JNI entry points; launcher startup never calls them.
-keepclasseswithmembernames class com.vinext.tactile.core.NativeTactileEngine {
    native <methods>;
}
-keep class com.vinext.tactile.core.NativeTactileEngine { *; }

# Activities are manifest-kept. No service / Shizuku reflection or bridge rules.
-keepattributes SourceFile,LineNumberTable
-renamesourcefileattribute SourceFile
