plugins { id("org.lsposed.lsprivilege.android-plugin") }

dependencies { implementation(project(":scan-api")) }

androidPlugin {
    exportedPackages.add("example.scan.owner;version=1.0.0")
    content {
        file("about", "example/scan/owner/about.txt", "text/plain")
        localization("example.scan.owner", "en", "example/scan/owner/i18n/en.properties", default = true)
    }
}
