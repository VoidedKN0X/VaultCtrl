# kotlinx.serialization models (library ships its own rules; these keep saved history and routes intact).
-keepattributes *Annotation*, InnerClasses, Signature, EnclosingMethod
-keep,includedescriptorclasses class com.vknxworks.vaultctrl.**$$serializer { *; }
-keepclassmembers class com.vknxworks.vaultctrl.** {
    *** Companion;
}
-keepclasseswithmembers class com.vknxworks.vaultctrl.** {
    kotlinx.serialization.KSerializer serializer(...);
}

# Google-free: Guava's listenablefuture jar is excluded from the build (see app/build.gradle.kts).
# AndroidX's concurrent-futures still names its interface in classes VaultCtrl never uses.
-dontwarn com.google.common.util.concurrent.ListenableFuture

# No debug, verbose or info logging in release builds (VaultCtrl's own code doesn't log; this also
# silences libraries).
-assumenosideeffects class android.util.Log {
    public static int v(...);
    public static int d(...);
    public static int i(...);
}
