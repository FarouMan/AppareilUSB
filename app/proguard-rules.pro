# Preserve stack trace line numbers for diagnostics
-keepattributes SourceFile,LineNumberTable
-renamesourcefileattribute SourceFile

# Preserve ViewModels instantiated via reflection by Lifecycle / Compose
-keepclassmembers class * extends androidx.lifecycle.ViewModel {
    <init>(...);
}
-keepclassmembers class * extends androidx.lifecycle.AndroidViewModel {
    <init>(android.app.Application);
}

# Preserve DataStore Preferences protobuf / runtime classes
-keepclassmembers class * extends androidx.datastore.preferences.protobuf.GeneratedMessageLite {
    <fields>;
}

# Preserve ABX core models, app_process daemon entry point, and Binder provider
-keep class com.example.abx.core.** { *; }
-keep class com.example.abx.privilege.AbxDaemonMain {
    public static void main(java.lang.String[]);
}
-keep class com.example.abx.privilege.AbxPrivilegeProvider { *; }
-keep class com.example.abx.privilege.AbxBinderService { *; }
-keep class com.example.data.** { *; }
