# Separately compiled plugins link this ABI after the Host has been optimized.
# This includes generated factory SPI and Kotlin default/suspend entry points.
-keep class org.lsposed.lsprivilege.plugin.api.** { *; }
-keepattributes Signature,InnerClasses,EnclosingMethod,*Annotation*,MethodParameters

# These are the Host-shared libraries exported by plugin-devel/api, not private Host implementation.
# Retain callable entry points even when no Host source calls a particular overload.
-keep class kotlin.** { public protected *; }
-keep class kotlinx.coroutines.** { public protected *; }
-keep class kotlinx.serialization.** { public protected *; }
-keep class androidx.datastore.** { public protected *; }
-keep class !org.apache.logging.log4j.core.**,org.apache.logging.log4j.** { public protected *; }
-keep interface org.osgi.service.feature.ID { *; }

# JNA additionally resolves its own fields and methods through JNI/reflection.
-keep class com.sun.jna.** { *; }

# JNA's desktop window-handle helpers are not available on Android.
-dontwarn java.awt.Component
-dontwarn java.awt.GraphicsEnvironment
-dontwarn java.awt.HeadlessException
-dontwarn java.awt.Window
