package org.lsposed.lsprivilege.buildlogic.androidplugin

import org.gradle.api.file.ConfigurableFileCollection
import org.gradle.api.provider.Property
import org.gradle.api.tasks.Input
import org.gradle.api.tasks.InputFiles
import org.gradle.api.tasks.PathSensitive
import org.gradle.api.tasks.PathSensitivity
import org.jetbrains.kotlin.konan.target.KonanTarget

/** A producer's existing output, with only the information required to package it. */
abstract class NativeLibraryInput {
    @get:Input abstract val platform: Property<String>
    @get:Input abstract val directory: Property<String>
    @get:Input abstract val module: Property<String>
    @get:InputFiles @get:PathSensitive(PathSensitivity.RELATIVE)
    abstract val files: ConfigurableFileCollection

    internal fun target(target: KonanTarget) {
        val path = when (target) {
            KonanTarget.ANDROID_ARM64 -> "jni/arm64-v8a"
            KonanTarget.ANDROID_ARM32 -> "jni/armeabi-v7a"
            KonanTarget.ANDROID_X64 -> "jni/x86_64"
            KonanTarget.ANDROID_X86 -> "jni/x86"
            KonanTarget.LINUX_X64 -> "native/linux-x86-64"
            KonanTarget.LINUX_ARM64 -> "native/linux-aarch64"
            KonanTarget.MACOS_X64 -> "native/darwin-x86-64"
            KonanTarget.MACOS_ARM64 -> "native/darwin-aarch64"
            KonanTarget.MINGW_X64 -> "native/win32-x86-64"
            else -> error("No Android/JVM native artifact mapping for Kotlin target ${target.name}")
        }
        directory.set(path)
        platform.set(if (path.startsWith("jni/")) "android" else "jvm")
    }

    internal companion object {
        fun isLibrary(name: String): Boolean = name.endsWith(".so") || name.contains(".so.") ||
            name.endsWith(".dylib") || name.endsWith(".dll")
    }
}
