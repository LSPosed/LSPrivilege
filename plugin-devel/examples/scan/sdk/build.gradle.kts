plugins {
    id("org.jetbrains.kotlin.jvm") apply false
    id("org.jetbrains.kotlin.plugin.serialization") apply false
}

allprojects {
    group = "org.lsposed.lsprivilege.local"
    version = "1.0.0"
    // The same production sources also participate in the application build. This
    // composite owns separate outputs so the two producers never share a write path.
    if (this != rootProject) {
        layout.buildDirectory.set(rootProject.layout.buildDirectory.dir("projects/" + path.trimStart(':').replace(':', '/')))
    }
}
