# HzPulse R8 / ProGuard optimization rules

# Preserve readable file names and line numbers for CrashLogger diagnostic exports
-keepattributes SourceFile,LineNumberTable
-renamesourcefileattribute SourceFile

# Preserve persisted enum names parsed via valueOf() in CrashLogger & DataStore
-keepclassmembers enum com.example.logging.LogCategory {
    public static **[] values();
    public static ** valueOf(java.lang.String);
}
-keepclassmembers enum com.example.logging.LogSeverity {
    public static **[] values();
    public static ** valueOf(java.lang.String);
}
-keepclassmembers enum com.example.model.RefreshTarget {
    public static **[] values();
    public static ** valueOf(java.lang.String);
}
-keepclassmembers enum com.example.model.ThemePreference {
    public static **[] values();
    public static ** valueOf(java.lang.String);
}
-keepclassmembers enum com.example.model.AutomationRuleSource {
    public static **[] values();
    public static ** valueOf(java.lang.String);
}

# Preserve Android system components referenced by manifest / binder
-keep class com.example.service.DisplayMonitorService { *; }
-keep class com.example.service.HzPulseTileService { *; }
-keep class com.example.service.MotionAccessibilityService { *; }
-keep class com.example.receiver.BootCompletedReceiver { *; }

# Strip verbose and debug logcat calls in release builds while preserving warnings/errors
-assumenosideeffects class android.util.Log {
    public static int v(...);
    public static int d(...);
}

