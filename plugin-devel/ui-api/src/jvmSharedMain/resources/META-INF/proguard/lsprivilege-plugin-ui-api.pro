# Plugin composables are loaded separately from the optimized Host application.
-keep class org.lsposed.lsprivilege.plugin.ui.** { *; }
-keep class androidx.compose.runtime.** { public protected *; }
