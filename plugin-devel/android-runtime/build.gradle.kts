import java.util.Properties

plugins {
    id("org.lsposed.lsprivilege.android-platform-runtime")
}

val androidSdkPath = providers.environmentVariable("ANDROID_HOME")
    .orElse(providers.environmentVariable("ANDROID_SDK_ROOT"))
    .orElse(providers.provider {
        val local = rootProject.file("local.properties")
        val properties = Properties()
        if (local.isFile) local.inputStream().use(properties::load)
        requireNotNull(properties.getProperty("sdk.dir")) {
            "Set ANDROID_HOME, ANDROID_SDK_ROOT or sdk.dir in root local.properties"
        }
    })

androidPlatformRuntime {
    sdkDirectory.set(layout.dir(androidSdkPath.map(::File)))
    compileSdk.set("37.0")
    buildToolsVersion.set("37.0.0")
    minSdk.set(31)
}
