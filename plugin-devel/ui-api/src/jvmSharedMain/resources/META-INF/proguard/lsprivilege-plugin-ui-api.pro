# Plugin composables are loaded separately from the optimized Host application.
-keep class org.lsposed.lsprivilege.plugin.ui.** { *; }
-keep,includedescriptorclasses class androidx.compose.** { public protected *; }
-keep,includedescriptorclasses class androidx.lifecycle.Lifecycle { public protected *; }
-keep,includedescriptorclasses class androidx.lifecycle.Lifecycle$* { public protected *; }

# Public component signatures and shared theme state use the Host Miuix classes.
-keep,includedescriptorclasses class top.yukonga.miuix.** { public protected *; }
