import java.util.jar.Manifest
import java.net.URI
import java.time.Duration
import java.util.zip.CRC32
import java.util.zip.ZipEntry
import java.util.zip.ZipFile
import java.util.zip.ZipOutputStream

plugins { java }
repositories { mavenCentral() }
abstract class ProbeProcesses {
    @get:javax.inject.Inject abstract val exec: org.gradle.process.ExecOperations
}
val probeProcesses = objects.newInstance<ProbeProcesses>()
java {
    toolchain.languageVersion.set(JavaLanguageVersion.of(21))
}
tasks.withType<JavaExec>().configureEach { timeout.set(Duration.ofSeconds(45)) }
tasks.withType<JavaCompile>().configureEach { options.release.set(17) }

val hybridScr = configurations.create("hybridScr")
dependencies {
    add(hybridScr.name, "org.apache.felix:org.apache.felix.scr:2.1.30") { isTransitive = false }
    implementation("org.apache.felix:org.apache.felix.framework:8.1.0")
    runtimeOnly("org.apache.felix:org.apache.felix.scr:2.3.0")
    runtimeOnly("org.osgi:org.osgi.service.component:1.5.1")
    runtimeOnly("org.osgi:org.osgi.util.function:1.2.0")
    runtimeOnly("org.osgi:org.osgi.util.promise:1.3.0")
}

val data = layout.buildDirectory.dir("qualification")
val connectProbe = providers.gradleProperty("connectProbe").isPresent
val nativeProbe = tasks.register("nativeProbe") {
    onlyIf { connectProbe }
    doLast {
        val sdk = file(providers.gradleProperty("androidSdk").get())
        val clang = sdk.resolve("ndk/28.2.13676358/toolchains/llvm/prebuilt/darwin-x86_64/bin/aarch64-linux-android26-clang")
        for (version in 1..3) {
            val output = data.get().dir("native/provider$version").asFile.apply { mkdirs() }
            probeProcesses.exec.exec {
                commandLine(clang, "-shared", "-fPIC", "-DPROBE_VERSION=$version", "-Wl,-soname,libprobe_dependency.so",
                    "-Wl,-z,max-page-size=16384", file("src/native/dependency.c"), "-o", output.resolve("libprobe_dependency.so"))
            }.assertNormalExitValue()
            probeProcesses.exec.exec {
                commandLine(clang, "-shared", "-fPIC", "-DPROBE_VERSION=$version", "-Wl,-soname,libprobe.so",
                    "-L${output.path}", "-lprobe_dependency",
                    "-Wl,-z,max-page-size=16384", file("src/native/probe.c"), "-o", output.resolve("libprobe.so"))
            }.assertNormalExitValue()
        }
    }
}
val prepareBundles = tasks.register<JavaExec>("prepareBundles") {
    dependsOn(tasks.classes, nativeProbe)
    classpath = sourceSets.main.get().runtimeClasspath
    mainClass.set("qualification.PrepareBundles")
    args(data.get().asFile.absolutePath)
}
val copyRuntime = tasks.register<Copy>("copyRuntime") {
    from(configurations.runtimeClasspath, hybridScr)
    into(data.map { it.dir("runtime") })
}
tasks.register<JavaExec>("qualifyJvm") {
    dependsOn(prepareBundles, copyRuntime)
    classpath = sourceSets.main.get().output + files(configurations.runtimeClasspath.get().filter {
        it.name.startsWith("org.apache.felix.framework-")
    })
    mainClass.set("qualification.RuntimeProbe")
    args(data.get().asFile.absolutePath)
}

// Only the bootstrap harness and framework enter the Android process classpath.
// Provider/contract/DS bundles remain separate external DEX archives.
tasks.register("dexArtifacts") {
    dependsOn(prepareBundles, copyRuntime, tasks.jar)
    doLast {
        val sdk = file(providers.gradleProperty("androidSdk").get())
        val d8 = sdk.resolve("build-tools/36.1.0/lib/d8.jar")
        val android = sdk.resolve("platforms/android-35/android.jar")
        val inputs = data.get().asFile.resolve("runtime").listFiles()!!.filter { it.extension == "jar" } +
            data.get().asFile.resolve("bundles").listFiles()!!.filter { it.extension == "jar" } +
            tasks.jar.get().archiveFile.get().asFile
        val output = data.get().asFile.resolve("android").apply { mkdirs() }
        for (input in inputs) {
            val dex = layout.buildDirectory.dir("dex/${input.nameWithoutExtension}").get().asFile.apply { mkdirs() }
            probeProcesses.exec.javaexec {
                classpath = files(d8)
                mainClass.set("com.android.tools.r8.D8")
                args("--min-api", "26", "--lib", android.absolutePath, "--output", dex.absolutePath, input.absolutePath)
            }.assertNormalExitValue()
            ZipOutputStream(output.resolve(input.name).outputStream()).use { target ->
                ZipFile(input).use { original ->
                    original.entries().asSequence().filter { !it.isDirectory && !it.name.endsWith(".class") }.forEach { entry ->
                        target.putNextEntry(ZipEntry(entry.name))
                        original.getInputStream(entry).use { source ->
                            if (entry.name.equals("META-INF/MANIFEST.MF", ignoreCase = true)) {
                                val manifest = Manifest(source)
                                val required = manifest.mainAttributes.getValue("Require-Capability")
                                if (required != null) {
                                    // Same EE adaptation as Knopflerfish bundledexify for DEX-only bundles.
                                    manifest.mainAttributes.putValue("Require-Capability", required.replace(
                                        Regex("""\(&\(osgi.ee=JavaSE\)\(version[>=]+[^)]+\)\)"""),
                                        "(&(osgi.ee=Android)(version>=26))"))
                                }
                                manifest.write(target)
                            } else source.copyTo(target)
                        }
                        target.closeEntry()
                    }
                }
                dex.listFiles()!!.filter { it.extension == "dex" }.forEach { file ->
                    target.putNextEntry(ZipEntry(file.name))
                    file.inputStream().use { it.copyTo(target) }
                    target.closeEntry()
                }
            }
        }
    }
}

val downloadKnopflerfish = tasks.register("downloadKnopflerfish") {
    val artifacts = mapOf(
        "framework.jar" to "framework.jar",
        "component_all-6.0.7.jar" to "jars/component/component_all-6.0.7.jar",
        "cm_api-5.1.0.jar" to "jars/cm/cm_api-5.1.0.jar",
        "log_api-6.0.0.jar" to "jars/log/log_api-6.0.0.jar",
        "promise-1.0.0.jar" to "jars/promise/promise-1.0.0.jar",
        "kxml-2.3.0.kf4-001.jar" to "jars/kxml/kxml-2.3.0.kf4-001.jar"
    )
    outputs.files(artifacts.keys.map { layout.buildDirectory.file("knopflerfish/$it") })
    doLast {
        val runtime = layout.buildDirectory.dir("knopflerfish").get().asFile.apply { mkdirs() }
        artifacts.forEach { (name, path) ->
            URI("https://www.knopflerfish.org/releases/6.1.5/osgi/$path").toURL().openConnection().apply { connectTimeout = 15000; readTimeout = 30000 }.getInputStream().use { source ->
                runtime.resolve(name).outputStream().use { source.copyTo(it) }
            }
        }
    }
}
copyRuntime.configure {
    dependsOn(downloadKnopflerfish)
    from(layout.buildDirectory.dir("knopflerfish"))
}
tasks.register<JavaExec>("qualifyKnopflerfishJvm") {
    dependsOn(prepareBundles, downloadKnopflerfish, copyRuntime)
    classpath = sourceSets.main.get().output + files(data.get().file("runtime/framework.jar"))
    mainClass.set("qualification.RuntimeProbe")
    systemProperty("probe.framework", "knopflerfish")
    args(data.get().asFile.absolutePath)
}
tasks.named("dexArtifacts") { dependsOn(downloadKnopflerfish) }

tasks.register<JavaExec>("qualifyHybridJvm") {
    dependsOn(prepareBundles, downloadKnopflerfish, copyRuntime)
    classpath = sourceSets.main.get().output + files(data.get().file("runtime/framework.jar"))
    mainClass.set("qualification.RuntimeProbe")
    systemProperty("probe.framework", "knopflerfish")
    systemProperty("probe.scr", "felix")
    args(data.get().asFile.absolutePath)
}

// Standalone qualification APK; no product source or product build configuration is used.
tasks.register("assembleAndroidProbe") {
    dependsOn("dexArtifacts")
    doLast {
        val sdk = file(providers.gradleProperty("androidSdk").get())
        val buildTools = sdk.resolve("build-tools/36.1.0")
        val android = sdk.resolve("platforms/android-35/android.jar")
        val output = layout.buildDirectory.dir(if (connectProbe) "android-connect" else "android-app").get().asFile.apply { mkdirs() }
        val classes = output.resolve("classes").apply { mkdirs() }
        val dex = output.resolve("dex").apply { mkdirs() }
        val jdk = javaToolchains.compilerFor { languageVersion.set(JavaLanguageVersion.of(21)) }.get().metadata.installationPath.asFile
        probeProcesses.exec.exec {
            commandLine(jdk.resolve("bin/javac"), "--release", "17", "-classpath",
                android.path + File.pathSeparator + sourceSets.main.get().output.classesDirs.asPath,
                "-d", classes.path, file("src/android/java/qualification/AndroidProbe.java").path)
        }.assertNormalExitValue()
        probeProcesses.exec.javaexec {
            classpath = files(buildTools.resolve("lib/d8.jar"))
            mainClass.set("com.android.tools.r8.D8")
            args("--min-api", "26", "--lib", android.path, "--output", dex.path,
                classes.resolve("qualification/AndroidProbe.class").path,
                tasks.jar.get().archiveFile.get().asFile.path,
                data.get().file(if (connectProbe) "runtime/org.apache.felix.framework-8.1.0.jar" else "runtime/framework.jar").asFile.path)
        }.assertNormalExitValue()
        val base = output.resolve("base.apk")
        probeProcesses.exec.exec {
            commandLine(buildTools.resolve("aapt2"), "link", "-o", base.path, "-I", android.path,
                "--manifest", file("src/android/AndroidManifest.xml").path)
        }.assertNormalExitValue()
        val unsigned = output.resolve("unsigned.apk")
        ZipOutputStream(unsigned.outputStream()).use { target ->
            fun add(name: String, input: java.io.InputStream) {
                val bytes = input.use { it.readBytes() }
                val entry = ZipEntry(name)
                if (name == "resources.arsc") {
                    entry.method = ZipEntry.STORED
                    entry.size = bytes.size.toLong()
                    entry.crc = CRC32().apply { update(bytes) }.value
                }
                target.putNextEntry(entry); target.write(bytes); target.closeEntry()
            }
            ZipFile(base).use { archive -> archive.entries().asSequence().filter { !it.isDirectory }.forEach {
                add(it.name, archive.getInputStream(it))
            } }
            ZipFile(data.get().file(if (connectProbe) "runtime/org.apache.felix.framework-8.1.0.jar" else "runtime/framework.jar").asFile).use { archive ->
                archive.entries().asSequence().filter { !it.isDirectory && !it.name.endsWith(".class") }.forEach {
                    add(it.name, archive.getInputStream(it))
                }
            }
            dex.listFiles()!!.filter { it.extension == "dex" }.forEach { add(it.name, it.inputStream()) }
            val bundles = setOf("contract.jar", "consumer.jar", "provider1.jar", "provider2.jar", "provider3.jar")
            val runtime = if (connectProbe) setOf("org.osgi.util.function-1.2.0.jar", "org.osgi.util.promise-1.3.0.jar",
                "org.osgi.service.component-1.5.1.jar", "org.apache.felix.scr-2.3.0.jar")
                else setOf("promise-1.0.0.jar", "org.apache.felix.scr-2.1.30.jar")
            data.get().dir("android").asFile.listFiles()!!.filter { it.name in bundles || it.name in runtime }.forEach {
                add("assets/${if (it.name in bundles) "bundles" else "runtime"}/${it.name}", it.inputStream())
            }
        }
        val aligned = output.resolve("aligned.apk")
        probeProcesses.exec.exec { commandLine(buildTools.resolve("zipalign"), "-f", "4", unsigned.path, aligned.path) }.assertNormalExitValue()
        probeProcesses.exec.exec {
            commandLine(buildTools.resolve("apksigner"), "sign", "--ks", providers.gradleProperty("debugKeystore").get(),
                "--ks-key-alias", "androiddebugkey", "--ks-pass", "pass:android", "--key-pass", "pass:android",
                "--out", output.resolve("qualification.apk").path, aligned.path)
        }.assertNormalExitValue()
    }
}
