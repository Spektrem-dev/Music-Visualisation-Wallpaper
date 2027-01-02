# Prysm R8 / ProGuard rules
# Activities, Services, WallpaperServices, and BroadcastReceivers declared in
# AndroidManifest.xml are kept automatically by AAPT2's generated rules.

# Keep readable line numbers in Aurora diagnostics crash stack traces
-keepattributes SourceFile,LineNumberTable

# Keep Shizuku UserService, AIDL stub, and HiddenApiBypass intact for release builds
-keep class com.example.spectrum.shizuku.ShizukuAudioUserService {
    public <init>(...);
    *;
}
-keep class com.example.spectrum.shizuku.IShizukuAudioService** { *; }
-keep class org.lsposed.hiddenapibypass.** { *; }
-keep class rikka.shizuku.** { *; }
