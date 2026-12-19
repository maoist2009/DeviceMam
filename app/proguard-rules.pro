-dontobfuscate
-dontoptimize
-keepattributes SourceFile,LineNumberTable,*Annotation*,Signature,InnerClasses,EnclosingMethod

# WorkGuard & OrgPolicy Bridges & Shizuku/DPM Reflection
-keep class com.workguard.orgpolicy.OrgGovernancePolicy { *; }
-keep class com.workguard.orgpolicy.OrgPackagePolicy { *; }
-keep class com.workguard.orgpolicy.OrgBridgeRegistry { *; }
-keep class * extends android.os.Binder { *; }
-keep class * implements android.os.IInterface { *; }

# Shizuku, Dhizuku, libsu, HiddenApiBypass
-keep class rikka.shizuku.** { *; }
-keep class com.rosan.dhizuku.** { *; }
-keep class com.rosan.app_process.** { *; }
-keep class com.topjohnwu.superuser.** { *; }
-keep class org.lsposed.hiddenapibypass.** { *; }

# OwnDroid AIDL & Shizuku UserService
-keep class com.bintianqi.owndroid.feature.privilege.ActivationService { *; }
-keep class * extends com.bintianqi.owndroid.IActivationService$Stub { *; }

# Exclave Go JNI & Kryo & SnakeYaml & Preferences & Fragments
-keep class go.** { *; }
-keep class libexclavecore.** { *; }
-keep class io.nekohasekai.sagernet.fmt.** { *; }
-keep class io.nekohasekai.sagernet.database.** { *; }
-keep class com.github.shadowsocks.** { *; }
-keep class com.github.exclavenetwork.** { *; }
-keep class org.yaml.snakeyaml.** { *; }
-keep class com.esotericsoftware.kryo.** { *; }
-keep class * implements io.nekohasekai.sagernet.fmt.Serializable { *; }
-keep class * extends androidx.fragment.app.Fragment {
    public <init>();
}
-keepclassmembers class * extends androidx.preference.Preference {
    public <init>(android.content.Context, android.util.AttributeSet);
    public <init>(android.content.Context, android.util.AttributeSet, int);
}

# InstallerX Privileged Services, Koin, Room3, ViewModels, Zip Compat
-keep class com.rosan.installer.framework.privileged.** { *; }
-keep class com.rosan.installer.util.io.ZipEntryTimeCompat { *; }
-keep class * extends androidx.room.RoomDatabase { *; }
-keep class * extends androidx.room3.RoomDatabase { *; }
-keep class * extends androidx.lifecycle.ViewModel { *; }

# kotlinx.serialization (scoped to project packages instead of global wildcard)
-dontnote kotlinx.serialization.SerializationKt
-keep,includedescriptorclasses class com.workguard.orgpolicy.**$$serializer { *; }
-keep,includedescriptorclasses class com.bintianqi.owndroid.**$$serializer { *; }
-keep,includedescriptorclasses class com.rosan.installer.**$$serializer { *; }
-keep,includedescriptorclasses class com.example.**$$serializer { *; }
-if @kotlinx.serialization.Serializable class com.workguard.orgpolicy.**
-keepclassmembers class <1> {
    static <1>$Companion Companion;
    public static kotlinx.serialization.KSerializer serializer(...);
}
-if @kotlinx.serialization.Serializable class com.bintianqi.owndroid.**
-keepclassmembers class <1> {
    static <1>$Companion Companion;
    public static kotlinx.serialization.KSerializer serializer(...);
}
-if @kotlinx.serialization.Serializable class com.rosan.installer.**
-keepclassmembers class <1> {
    static <1>$Companion Companion;
    public static kotlinx.serialization.KSerializer serializer(...);
}
-if @kotlinx.serialization.Serializable class com.example.**
-keepclassmembers class <1> {
    static <1>$Companion Companion;
    public static kotlinx.serialization.KSerializer serializer(...);
}

# Suppress harmless warnings from upstream submodules & desktop JRE refs
-dontwarn android.app.ActivityThread
-dontwarn android.app.ContextImpl
-dontwarn android.app.LoadedApk
-dontwarn java.beans.**
-dontwarn javax.naming.**
-dontwarn javax.swing.**
-dontwarn org.bouncycastle.**
-dontwarn org.conscrypt.**
-dontwarn org.openjsse.**
-dontwarn org.slf4j.**
-dontwarn sun.misc.Unsafe
-dontwarn sun.nio.ch.DirectBuffer
-dontwarn android.app.IActivityManager$Stub
-dontwarn android.app.IActivityManager
-dontwarn android.app.IApplicationThread
-dontwarn android.app.ProfilerInfo
-dontwarn android.content.pm.IPackageInstallerSession$Stub
-dontwarn android.content.pm.IPackageInstallerSession
-dontwarn android.content.pm.IPackageManager$Stub
-dontwarn android.content.pm.IPackageManager
-dontwarn android.content.pm.ParceledListSlice
-dontwarn android.content.pm.UserInfo
-dontwarn android.content.res.ApkAssets
-dontwarn android.content.res.AssetManager$Builder
-dontwarn android.net.IConnectivityManager$Stub
-dontwarn android.net.IConnectivityManager
-dontwarn android.os.IUserManager$Stub
-dontwarn android.os.IUserManager
-dontwarn android.os.SystemProperties
