import java.nio.file.Files

plugins {
    id("com.android.application") version "9.1.0" apply false
    id("com.android.library") version "9.1.0" apply false
    id("com.android.kotlin.multiplatform.library") version "9.1.0" apply false
    id("org.jetbrains.kotlin.multiplatform") version "2.4.20" apply false
    id("org.jetbrains.kotlin.plugin.serialization") version "2.4.20" apply false
    id("org.jetbrains.kotlin.plugin.compose") version "2.4.20" apply false
    id("org.jetbrains.compose") version "1.12.2" apply false
    id("org.jetbrains.kotlin.jvm") version "2.4.20" apply false
    id("org.jetbrains.kotlinx.rpc.plugin") version "0.10.4" apply false
    id("com.google.devtools.ksp") version "2.3.14" apply false
}


/*
 * Gradle outputs stay INSIDE the repository, under each module build/
 * directory (the Gradle default: <module>/build/, plus the root build/).
 *
 * The build directory used to be redirected to an external root under the
 * user home. That is no longer allowed: builds and caches must live under
 * build/ only, so the layout below is deliberately the default one and
 * nothing is redirected.
 *
 * NOTE (macOS File Provider): this checkout can sit in an iCloud Drive
 * container whose sync daemons materialise conflict copies inside build
 * trees. If that reappears, keep everything under build/ and make the
 * build directories non-syncing (a .nosync marker) instead of redirecting
 * outputs out of the repository.
 *
 * The Make/NDK artifacts still land in build/ (see core/Makefile), and the
 * root clean removes every module build/ directory.
 */

/**
 * 找一个可执行工具：先看 -P<NAME>= 属性，再看同名环境变量，再扫 PATH 与 Homebrew 的常见位置。
 *
 * 为什么需要它：Gradle 守护进程的 PATH 往往不含 /opt/homebrew/bin（本机 cmake/ctest/ninja 都在那里），
 * 直接 exec("cmake") 会以 "A problem occurred starting process" 失败（2026-10-14 实测）。
 */
private fun resolveTool(name: String): String {
    providers.gradleProperty(name).orNull?.takeIf(String::isNotBlank)?.let { return it }
    System.getenv(name)?.takeIf(String::isNotBlank)?.let { return it }
    val win = System.getProperty("os.name").lowercase().contains("windows")
    val names = if (win) listOf(name + ".exe", name) else listOf(name)
    val onPath = System.getenv("PATH").orEmpty().split(File.pathSeparator)
        .asSequence().flatMap { dir -> names.asSequence().map { File(dir, it) } }
        .firstOrNull { it.isFile && it.canExecute() }
    if (onPath != null) return onPath.absolutePath
    for (dir in listOf("/opt/homebrew/bin", "/usr/local/bin", "/usr/bin")) {
        val candidate = File(dir, name)
        if (candidate.isFile && candidate.canExecute()) return candidate.absolutePath
    }
    return name
}
// Every module's output lives under the root build/ directory (native,
// host-test, extract, profiles, app). Delete the whole tree here so a
// single root `clean` resets all of them.
tasks.register<Delete>("clean") {
    description = "Delete every module build/ directory."
    dependsOn(gradle.includedBuild("package-gradle-plugin").task(":clean"))
    delete(layout.buildDirectory)
    subprojects.forEach { delete(it.layout.buildDirectory) }
}

/* ---------------------------------------------------------------------------
 * Native 构建（CMake）与测试（CTest）：Gradle 是唯一入口。
 *
 * 取代旧 Makefile 路径（make -C core host/check/android，Makefile 已删除）以及 root 里那两条
 * 指向早已不存在的 <repo>/src 的任务。分工：CMake 负责编译与注册测试，Gradle 负责"谁跑、
 * 跑哪些、什么时候"（见 docs/analysis/jni-two-backend-plan.md）。
 *
 * 目录（全部在仓库 build/ 下）：
 *   build/cmake/host     宿主构建树（Ninja）      build/host     宿主产物（lsprivilege + 各 *_test）
 *   build/cmake/android  NDK 构建树               build/native   设备产物（lsprivilege + liblsprivilege_jni.so）
 * ------------------------------------------------------------------------- */

private val glCmake = resolveTool("cmake")
private val glCtest = resolveTool("ctest")
private val glNinja = resolveTool("ninja")

/** Delegates report generation and status modeling to the pinned Allure CLI. */
abstract class AllureReportTask : org.gradle.api.DefaultTask() {
    @get:org.gradle.api.tasks.InputFile
    abstract val reportBridge: org.gradle.api.file.RegularFileProperty

    @get:org.gradle.api.tasks.OutputDirectory
    abstract val reportDirectory: org.gradle.api.file.DirectoryProperty

    @get:javax.inject.Inject
    abstract val execOps: org.gradle.process.ExecOperations

    fun report(scope: String, directories: List<File>, runnerFailed: Boolean = false) = execOps.exec {
        commandLine(listOf("python3", reportBridge.get().asFile.absolutePath,
            "--scope", scope, "--output", reportDirectory.get().asFile.absolutePath,
            "--ctest", "--allow-skips") + (if (runnerFailed) listOf("--runner-failed") else emptyList()) +
            directories.map { it.absolutePath })
        isIgnoreExitValue = true
    }
}

// One dependency installation per Gradle graph, including parallel root/app reporting.
val prepareAllure = tasks.register<Exec>("prepareAllure") {
    val bridge = layout.projectDirectory.file("tools/allure_report.py")
    val packageMetadata = layout.buildDirectory.file("tooling/allure/node_modules/allure/package.json")
    val executable = layout.buildDirectory.file("tooling/allure/node_modules/.bin/allure")
    inputs.file(bridge)
    outputs.files(packageMetadata, executable)
    // Missing output files are otherwise a stable Gradle snapshot after `clean`.
    outputs.upToDateWhen { packageMetadata.get().asFile.isFile && executable.get().asFile.isFile }
    commandLine("python3", bridge.asFile.absolutePath, "--install")
}

tasks.withType<AllureReportTask>().configureEach {
    dependsOn(prepareAllure)
    reportBridge.set(layout.projectDirectory.file("tools/allure_report.py"))
    reportDirectory.set(layout.buildDirectory.dir("reports/allure/$name"))
    outputs.upToDateWhen { false }
}

// A build service is recreated on cache reuse; task-local mutable properties are not shared.
abstract class NativeTestResults : org.gradle.api.services.BuildService<org.gradle.api.services.BuildServiceParameters.None> {
    val completed = java.util.concurrent.ConcurrentHashMap<String, File>()
}

gradle.sharedServices.registerIfAbsent("nativeTestResults", NativeTestResults::class) {}

/**
 * Configures, builds, and executes one module-owned host CTest tree.
 *
 * Inputs include the complete module source boundary, the three resolved tool
 * paths, and every fixed option. The task deliberately reruns CTest on every
 * invocation; an incremental compile is allowed, a cached test result is not.
 */
abstract class NativeHostCmakeTestTask : AllureReportTask() {
    @get:org.gradle.api.tasks.Internal
    abstract val aggregateReportDirectory: org.gradle.api.file.DirectoryProperty

    @get:org.gradle.api.tasks.InputDirectory
    @get:org.gradle.api.tasks.PathSensitive(org.gradle.api.tasks.PathSensitivity.RELATIVE)
    abstract val sourceDir: org.gradle.api.file.DirectoryProperty

    @get:org.gradle.api.tasks.InputFiles
    @get:org.gradle.api.tasks.PathSensitive(org.gradle.api.tasks.PathSensitivity.RELATIVE)
    abstract val sourceInputs: org.gradle.api.file.ConfigurableFileCollection

    @get:org.gradle.api.tasks.Input
    abstract val cmakeExecutable: org.gradle.api.provider.Property<String>

    @get:org.gradle.api.tasks.Input
    abstract val ctestExecutable: org.gradle.api.provider.Property<String>

    @get:org.gradle.api.tasks.Input
    abstract val ninjaExecutable: org.gradle.api.provider.Property<String>

    @get:org.gradle.api.tasks.Input
    abstract val configureOptions: org.gradle.api.provider.ListProperty<String>

    @get:org.gradle.api.tasks.Input
    abstract val buildOptions: org.gradle.api.provider.ListProperty<String>

    @get:org.gradle.api.tasks.Input
    abstract val buildTargets: org.gradle.api.provider.ListProperty<String>

    @get:org.gradle.api.tasks.Input
    abstract val ctestOptions: org.gradle.api.provider.ListProperty<String>

    @get:org.gradle.api.tasks.OutputDirectory
    abstract val outputDir: org.gradle.api.file.DirectoryProperty

    @get:org.gradle.api.services.ServiceReference("nativeTestResults")
    abstract val results: org.gradle.api.provider.Property<NativeTestResults>

    /** Runs configure, build, then CTest; the first non-zero process stops the gate. */
    @org.gradle.api.tasks.TaskAction
    fun runGate() {
        val source = sourceDir.get().asFile.absolutePath
        val output = outputDir.get().asFile.absolutePath
        val report = outputDir.file("test-results/ctest-results.xml").get().asFile
        report.parentFile.mkdirs()
        reportDirectory.get().asFile.deleteRecursively()
        aggregateReportDirectory.get().asFile.deleteRecursively()
        results.get().completed.remove(name)
        Files.deleteIfExists(report.toPath())
        val configureCommand = buildList {
            add(cmakeExecutable.get())
            addAll(configureOptions.get())
            add("-DCMAKE_MAKE_PROGRAM=${ninjaExecutable.get()}")
            addAll(listOf("-S", source, "-B", output))
        }
        execOps.exec {
            commandLine(*configureCommand.toTypedArray())
        }.assertNormalExitValue()

        val buildCommand = buildList {
            addAll(listOf(cmakeExecutable.get(), "--build", output))
            addAll(buildOptions.get())
            val targets = buildTargets.get()
            if (targets.isNotEmpty()) {
                add("--target")
                addAll(targets)
            }
        }
        execOps.exec {
            commandLine(*buildCommand.toTypedArray())
        }.assertNormalExitValue()

        val ctestCommand = buildList {
            addAll(listOf(ctestExecutable.get(), "--test-dir", output))
            addAll(ctestOptions.get())
            addAll(listOf("--output-junit", report.absolutePath))
        }
        val result = execOps.exec {
            commandLine(*ctestCommand.toTypedArray())
            isIgnoreExitValue = true
        }
        logger.lifecycle("CTEST_MODULE={} CTEST_EXIT={}", name, result.exitValue)
        val reported = try {
            report(name, listOf(report.parentFile), result.exitValue != 0)
        } catch (error: Exception) {
            result.assertNormalExitValue()
            throw error
        }
        // Report success never replaces the original runner exit status.
        result.assertNormalExitValue()
        reported.assertNormalExitValue()
        results.get().completed[name] = report.parentFile
    }
}

tasks.withType<NativeHostCmakeTestTask>().configureEach {
    aggregateReportDirectory.set(layout.buildDirectory.dir("reports/allure/host-native"))
}

abstract class NativeTestHostSummaryTask : AllureReportTask() {
    @get:org.gradle.api.tasks.Input
    abstract val expectedModules: org.gradle.api.provider.SetProperty<String>

    @get:org.gradle.api.services.ServiceReference("nativeTestResults")
    abstract val results: org.gradle.api.provider.Property<NativeTestResults>

    @org.gradle.api.tasks.TaskAction
    fun summarize() {
        reportDirectory.get().asFile.deleteRecursively()
        val completed = results.get().completed
        val expected = expectedModules.get()
        check(expected.isNotEmpty() && completed.keys == expected) {
            "missing current-run host test results: ${expected - completed.keys}"
        }
        report("host-native", expected.sorted().map { completed.getValue(it) }).assertNormalExitValue()
    }
}

/**
 * Proves that every current native test/probe candidate has one explicit
 * disposition and that the host modules retain their frozen totals.
 */
abstract class VerifyNativeTestInventoryTask : org.gradle.api.DefaultTask() {
    @get:org.gradle.api.tasks.Internal
    abstract val repoRoot: org.gradle.api.file.DirectoryProperty

    @get:org.gradle.api.tasks.InputFiles
    @get:org.gradle.api.tasks.PathSensitive(org.gradle.api.tasks.PathSensitivity.RELATIVE)
    abstract val candidateFiles: org.gradle.api.file.ConfigurableFileCollection

    @get:org.gradle.api.tasks.InputFile
    @get:org.gradle.api.tasks.PathSensitive(org.gradle.api.tasks.PathSensitivity.RELATIVE)
    abstract val dispositionFile: org.gradle.api.file.RegularFileProperty

    @get:org.gradle.api.tasks.Input
    abstract val allowedRows: org.gradle.api.provider.SetProperty<String>

    @get:org.gradle.api.tasks.Input
    abstract val expectedHostCounts: org.gradle.api.provider.MapProperty<String, Int>

    /** Parses the four-column TSV and compares its path set with live discovery. */
    @org.gradle.api.tasks.TaskAction
    fun verifyInventory() {
        val root = repoRoot.get().asFile.canonicalFile
        val rootPath = root.toPath()
        val candidates = candidateFiles.files.map { file ->
            check(!Files.isSymbolicLink(file.toPath())) {
                "native candidate must not be a symlink: $file"
            }
            val canonical = file.canonicalFile
            check(canonical.isFile) { "native candidate is not a regular file: $canonical" }
            check(canonical.toPath().startsWith(rootPath)) {
                "native candidate escapes repository: $canonical"
            }
            canonical.relativeTo(root).invariantSeparatorsPath
        }.toSet()

        val lines = dispositionFile.get().asFile.readLines()
        check(lines.isNotEmpty()) { "native disposition is empty" }
        check(lines.first() == "relative_path\tstatus\tmodule\treplacement_gate") {
            "native disposition header mismatch: ${lines.first()}"
        }
        val rowsByPath = linkedMapOf<String, List<String>>()
        lines.drop(1).forEachIndexed { index, rawLine ->
            val lineNumber = index + 2
            check(rawLine.isNotBlank()) { "blank disposition row at line $lineNumber" }
            val fields = rawLine.split('\t')
            check(fields.size == 4 && fields.all(String::isNotBlank)) {
                "disposition line $lineNumber must contain four non-empty fields"
            }
            val path = fields[0]
            check(!path.startsWith('/') && '\\' !in path) {
                "disposition path is not normalized at line $lineNumber: $path"
            }
            val segments = path.split('/')
            check(segments.none { it.isEmpty() || it == "." || it == ".." }) {
                "disposition path has forbidden segments at line $lineNumber: $path"
            }
            check(rowsByPath.put(path, fields) == null) {
                "duplicate disposition path at line $lineNumber: $path"
            }
            val unresolvedSource = root.resolve(path)
            check(!Files.isSymbolicLink(unresolvedSource.toPath())) {
                "disposition path must not be a symlink: $path"
            }
            val source = unresolvedSource.canonicalFile
            check(source.isFile && source.toPath().startsWith(rootPath)) {
                "disposition path is missing or escapes repository: $path"
            }
            val rowKind = fields.drop(1).joinToString("\t")
            check(rowKind in allowedRows.get()) {
                "unknown native disposition at line $lineNumber: $rowKind"
            }
        }

        val manifestPaths = rowsByPath.keys
        check(manifestPaths == candidates) {
            val missingRows = (candidates - manifestPaths).sorted()
            val staleRows = (manifestPaths - candidates).sorted()
            "native disposition drift: missing_rows=$missingRows stale_rows=$staleRows"
        }

        val actualHostCounts = rowsByPath.values.groupingBy { fields ->
            "${fields[1]}:${fields[2]}"
        }.eachCount()
        expectedHostCounts.get().forEach { (key, expected) ->
            check(actualHostCounts[key] == expected) {
                "native host count mismatch for $key: expected=$expected actual=${actualHostCounts[key]}"
            }
        }
        val expectedHostKeys = expectedHostCounts.get().keys
        val unexpectedHostKeys = actualHostCounts.keys.filter { key ->
            (key.startsWith("host-ctest:") || key.startsWith("existing-host-ctest:")) &&
                key !in expectedHostKeys
        }
        check(unexpectedHostKeys.isEmpty()) {
            "unexpected host disposition groups: ${unexpectedHostKeys.sorted()}"
        }

        logger.lifecycle(
            "NATIVE_TEST_INVENTORY=PASS CANDIDATES={} HOST_SOURCES={} GROUPS={}",
            candidates.size,
            expectedHostKeys.sumOf { actualHostCounts.getValue(it) },
            actualHostCounts.filterKeys { it in expectedHostKeys }.toSortedMap(),
        )
    }
}

val verifyNativeTestInventory = tasks.register<VerifyNativeTestInventoryTask>("verifyNativeTestInventory") {
    group = "verification"
    description = "Verifies the complete current-tree native test/probe disposition."
    repoRoot.set(layout.projectDirectory)
    dispositionFile.set(layout.projectDirectory.file("tools/tests/native-test-disposition.tsv"))
    candidateFiles.from(
        fileTree("tools") {
            include("**/*_test.c", "**/*_test.cc", "**/*_test.cpp")
            include("**/test_*.c", "**/test_*.cc", "**/test_*.cpp")
            include("**/*_probe.c", "**/*_probe.cpp")
        },
    )
    allowedRows.set(
        setOf(
            "host-ctest\tnative-contracts\tnativeTestContractsHost",
            "existing-host-ctest\tavbcheck\tavbcheck",
            "retired-orphan\tnone\tmissing-glk-log-owner",
            "retired-orphan\tnone\tmissing-kernelsnitch-owner",
            "manual-linux-probe\tnone\tmanual-perf-policy-probe",
            "manual-diagnostic\tnone\tmanual-perf-task-probe",
        ),
    )
    expectedHostCounts.set(
        mapOf(
            "host-ctest:native-contracts" to 3,
            "existing-host-ctest:avbcheck" to 1,
        ),
    )
    outputs.upToDateWhen { false }
}




val avbcheck = tasks.register<NativeHostCmakeTestTask>("avbcheck") {
    group = "verification"
    description = "Builds and tests the host side of tools/avbcheck (offline cross-check + unit test)"
    sourceDir.set(layout.projectDirectory.dir("tools/avbcheck"))
    outputDir.set(layout.buildDirectory.dir("avbcheck-host"))
    cmakeExecutable.set(glCmake)
    ctestExecutable.set(glCtest)
    ninjaExecutable.set(glNinja)
    configureOptions.set(listOf("-G", "Ninja", "-DCMAKE_BUILD_TYPE=RelWithDebInfo"))
    buildOptions.set(listOf("--parallel"))
    buildTargets.set(listOf("avbcheck-host", "avbcheck-tests"))
    ctestOptions.set(listOf("--output-on-failure"))
    dependsOn(verifyNativeTestInventory)
    outputs.upToDateWhen { false }
}

val nativeTestContractsHost = tasks.register<NativeHostCmakeTestTask>("nativeTestContractsHost") {
    group = "verification"
    description = "Builds and executes the repository-wide native logging and handoff CTests."
    sourceDir.set(layout.projectDirectory.dir("tools/tests"))
    sourceInputs.from(
        fileTree("tools/tests") {
            include("**/*.c", "**/*.cc", "**/*.cpp", "**/*.h", "**/*.hpp", "CMakeLists.txt", "*.tsv")
        },
        fileTree("plugin-devel/native-source/common/common") {
            include("gl_log.c", "gl_log.h", "gl_log_sink.c", "gl_log_sink.h", "run_handoff.c", "run_handoff.h")
        },
    )
    cmakeExecutable.set(glCmake)
    ctestExecutable.set(glCtest)
    ninjaExecutable.set(glNinja)
    configureOptions.set(listOf("-G", "Ninja", "-DCMAKE_BUILD_TYPE=RelWithDebInfo"))
    buildOptions.set(listOf("--parallel"))
    buildTargets.set(emptyList())
    ctestOptions.set(listOf("--output-on-failure"))
    outputDir.set(layout.buildDirectory.dir("cmake/host-contracts"))
    dependsOn(verifyNativeTestInventory)
    outputs.upToDateWhen { false }
}

val kernelSnitchNativeHost = tasks.register<NativeHostCmakeTestTask>("kernelSnitchNativeHost") {
    group = "verification"
    description = "Builds and executes the host-portable KernelSnitch native contract tests."
    sourceDir.set(layout.projectDirectory.dir("bundled-plugins/kernel-snitch-native/src/main/cpp"))
    sourceInputs.from(
        fileTree("bundled-plugins/kernel-snitch-native/src/main/cpp") {
            include("**/*.c", "**/*.h", "CMakeLists.txt")
        },
        fileTree("bundled-plugins/kernel-snitch-native/src/test/cpp") {
            include("**/*.c", "**/*.h")
        },
    )
    cmakeExecutable.set(glCmake)
    ctestExecutable.set(glCtest)
    ninjaExecutable.set(glNinja)
    configureOptions.set(listOf("-G", "Ninja", "-DCMAKE_BUILD_TYPE=RelWithDebInfo", "-DGLKS_BUILD_TESTS=ON"))
    buildOptions.set(listOf("--parallel"))
    buildTargets.set(listOf("glks_contract_test"))
    ctestOptions.set(listOf("--output-on-failure"))
    outputDir.set(layout.buildDirectory.dir("cmake/kernel-snitch-host"))
    dependsOn(verifyNativeTestInventory)
    outputs.upToDateWhen { false }
}

tasks.register<NativeTestHostSummaryTask>("nativeTestHost") {
    group = "verification"
    description = "Runs and reports the complete current-tree host-native aggregate with Allure."
    reportDirectory.set(layout.buildDirectory.dir("reports/allure/host-native"))
    dependsOn(verifyNativeTestInventory, nativeTestContractsHost, avbcheck, kernelSnitchNativeHost)
    expectedModules.set(listOf(nativeTestContractsHost.name, avbcheck.name, kernelSnitchNativeHost.name))
}

/**
 *  avbcheck 的设备侧：NDK aarch64 静态可执行（原 Makefile 的默认目标）。
 *
 *  同样是任务类（configuration cache）。NDK 路径走既有解析：环境变量 ANDROID_NDK_HOME / ANDROID_NDK_ROOT，
 *  都没有就**具名失败**并说明怎么设 —— 不在任何文件里写死本机路径（原 Makefile 就是在这里硬编码了一个）。
 */
abstract class AvbcheckDeviceTask : org.gradle.api.DefaultTask() {
    @get:org.gradle.api.tasks.InputDirectory
    abstract val sourceDir: org.gradle.api.file.DirectoryProperty

    @get:org.gradle.api.tasks.OutputDirectory
    abstract val outputDir: org.gradle.api.file.DirectoryProperty

    @get:javax.inject.Inject
    abstract val execOps: org.gradle.process.ExecOperations

    @org.gradle.api.tasks.TaskAction
    fun run() {
        val ndk = System.getenv("ANDROID_NDK_HOME") ?: System.getenv("ANDROID_NDK_ROOT")
            ?: throw org.gradle.api.GradleException(
                "avbcheckDevice needs an NDK: set ANDROID_NDK_HOME (or ANDROID_NDK_ROOT). " +
                    "The toolchain file comes from \$NDK/build/cmake/android.toolchain.cmake.",
            )
        val source = sourceDir.get().asFile.absolutePath
        val out = outputDir.get().asFile.absolutePath
        execOps.exec {
            commandLine(
                "cmake", "-S", source, "-B", out, "-G", "Ninja",
                "-DCMAKE_TOOLCHAIN_FILE=$ndk/build/cmake/android.toolchain.cmake",
                "-DANDROID_ABI=arm64-v8a", "-DANDROID_PLATFORM=android-34",
            )
        }
        execOps.exec {
            commandLine("cmake", "--build", out, "-j", "8", "--target", "avbcheck-device")
        }
        val built = java.io.File(out, "avbcheck-device")
        logger.lifecycle("avbcheckDevice: {} bytes at {}", built.length(), built)
    }
}

val avbcheckDevice = tasks.register<AvbcheckDeviceTask>("avbcheckDevice") {
    group = "verification"
    description = "Builds the on-device aarch64 static avbcheck via the NDK toolchain"
    sourceDir.set(layout.projectDirectory.dir("tools/avbcheck"))
    outputDir.set(layout.buildDirectory.dir("avbcheck-device"))
}
