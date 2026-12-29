package org.lsposed.lsprivilege.plugin.core

enum class PlatformModel { ANDROID, DESKTOP_LINUX, DESKTOP_MACOS, DESKTOP_WINDOWS, UNIVERSAL }

enum class ArchitectureModel { ARM64, ARMV7, X86, X86_64, UNIVERSAL }

data class TargetModel(
    val platform: PlatformModel,
    val architecture: ArchitectureModel,
    val minimumPlatformVersion: Int?,
)

enum class FileKindModel { FILE, DIRECTORY }

data class FileModel(
    val path: String,
    val usage: String,
    val kind: FileKindModel,
    val target: TargetModel?,
    val sha256: String?,
)

data class ResourceModel(
    val id: String,
    val path: String,
    val mediaType: String?,
    val typeId: String? = null,
    val contractId: String? = null,
)

data class I18nBundleModel(
    val namespace: String,
    val locale: String,
    val path: String,
    val isDefault: Boolean,
)
