plugins {
    `java-library`
    id("org.lsposed.lsprivilege.android-plugin")
}

dependencies {
    api("org.lsposed.lsprivilege.local:lsprivilege-plugin-api:1.0.0")
}

androidPlugin {
    exportedPackages.add("example.scan.api;version=1.0.0")
}
