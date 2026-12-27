# AndroidJUnitRunner discovers test entry points by class name and annotations.
-keepclasseswithmembers,allowoptimization class ** {
    public <init>(...);
    @org.junit.Test <methods>;
}
-keepclassmembers,allowoptimization class ** {
    @org.junit.** <methods>;
    @org.junit.** <fields>;
}
-keep,allowoptimization class ** extends org.junit.runner.Runner {
    public <init>(...);
}

# AndroidX Window 1.5 keeps reflection guards for optional OEM extensions.
# The test APK must tolerate devices without those vendor-provided APIs.
-dontwarn androidx.window.extensions.area.ExtensionWindowAreaPresentation
-dontwarn androidx.window.extensions.core.util.function.Consumer
-dontwarn androidx.window.extensions.core.util.function.Function
-dontwarn androidx.window.extensions.core.util.function.Predicate

# This test-owned projection model is constructed only through Resource reflection.
-keep class org.lsposed.lsprivilege.data.plugin.DiagnoseCallerRuntimeDeviceTest$PlanHeading { *; }
