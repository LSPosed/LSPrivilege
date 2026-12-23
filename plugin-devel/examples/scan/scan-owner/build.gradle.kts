plugins { id("org.lsposed.lsprivilege.android-plugin") }

dependencies { implementation(project(":scan-api")) }

androidPlugin {
    exportedPackages.add("example.scan.owner;version=1.0.0")
}
