package org.lsposed.lsprivilege.plugin.operation.ksp

import java.nio.file.Files
import java.nio.file.Path
import org.gradle.testkit.runner.GradleRunner
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir

class LocalCallableGenerationTest {
    @TempDir
    lateinit var project: Path

    @Test
    fun `generated typed proxy dispatches ordinary suspend and overloaded callables`() {
        val apiJar = Path.of(requireNotNull(System.getProperty("lsprivilege.plugin.api.jar")))
        val processorJar = Path.of(requireNotNull(System.getProperty("lsprivilege.operation.processor.jar")))
        Files.copy(apiJar, project.resolve("plugin-api.jar"))
        Files.copy(processorJar, project.resolve("operation-ksp.jar"))
        write("settings.gradle.kts", """
            pluginManagement { repositories { gradlePluginPortal(); mavenCentral() } }
            dependencyResolutionManagement { repositories { mavenCentral() } }
            rootProject.name = "local-operation-contract"
        """)
        write("build.gradle.kts", """
            plugins {
                application
                id("org.jetbrains.kotlin.jvm") version "2.5.0"
                id("com.google.devtools.ksp") version "2.3.14"
            }
            application { mainClass.set("fixture.CheckKt") }
            repositories { mavenCentral() }
            dependencies {
                implementation(files("plugin-api.jar"))
                implementation("org.jetbrains.kotlinx:kotlinx-coroutines-core:1.10.2")
                ksp(files("operation-ksp.jar"))
                ksp("org.jetbrains.kotlinx:kotlinx-serialization-json:1.12.0")
            }
            ksp {
                arg("lsprivilege.pluginId", "fixture.sdk")
                arg("lsprivilege.groupId", "dev.fixture")
                arg("lsprivilege.moduleId", "main")
                arg("lsprivilege.operationModuleByContract", "fixture.factory=main")
            }
        """)
        write("src/main/kotlin/fixture/LocalOperations.kt", """
            package fixture

            import org.lsposed.lsprivilege.plugin.api.*

            @Operation
            fun addValues(left: Int, right: Int): Int = left + right

            @Operation
            fun classify(value: Int): String = "number:${'$'}value"

            @Operation
            fun classify(value: String): String = "text:${'$'}value"

            object ObjectFunctions {
                @Operation
                fun triple(value: Int): Int = value * 3
            }

            class CompanionFunctions {
                companion object {
                    @Operation
                    fun cube(value: Int): Int = value * value * value

                    @JvmStatic
                    @Operation
                    fun square(value: Int): Int = value * value
                }
            }

            @Operation
            interface LocalOperations {
                fun add(left: Int, right: Int): Int
                suspend fun combine(prefix: String, count: Int): String
                fun select(value: Int): String
                fun select(value: String): String
                fun nullableList(value: List<String?>?): List<String?>?
            }

            @Contribution
            class LocalOperationsImpl : LocalOperations {
                override fun add(left: Int, right: Int) = left + right
                override suspend fun combine(prefix: String, count: Int) = prefix.repeat(count)
                override fun select(value: Int) = "int:${'$'}value"
                override fun select(value: String) = "string:${'$'}value"
                override fun nullableList(value: List<String?>?) = value
            }

            @Operation
            @Contribution
            class FinalOperations {
                fun multiply(left: Int, right: Int): Int = left * right
            }

            @Operation(id = "fixture.factory")
            interface FactoryContract {
                fun value(): String
            }

            private val existing: FactoryContract = object : FactoryContract {
                override fun value() = "factory"
            }
            var factoryBindings = 0

            @Contribution
            fun bindFactory(): FactoryContract {
                factoryBindings++
                return existing
            }

            fun existingFactoryValue(): FactoryContract = existing
        """)
        write("src/main/kotlin/fixture/Check.kt", """
            package fixture

            import org.lsposed.lsprivilege.plugin.api.*
            import kotlinx.coroutines.runBlocking
            import java.util.ServiceLoader

            fun main() = runBlocking {
                val module = ServiceLoader.load(GeneratedOperationModule::class.java).single()
                val contracts = module.contracts()
                val identity = PluginIdentity(PluginCoordinate("fixture.sdk", "fixture"), 1, PluginRuntimeTarget(PluginPlatform.ANDROID, PluginArchitecture.ARM64, 26))
                val context = object : PluginContext {
                    override val plugin = identity
                    override val module = ModuleIdentity(identity, "main")
                    override val operations get() = error("unused")
                    override val extensions get() = error("unused")
                    override val localization get() = error("unused")
                    override val resourceLibrary get() = error("unused")
                    override val storage get() = error("unused")
                    override val files get() = error("unused")
                    override val settings get() = error("unused")
                    override fun logger(name: String) = error("unused")
                }
                val generated = contracts.single { it.contractId == "main.fixture.LocalOperations" }
                @Suppress("UNCHECKED_CAST")
                val contract = generated as GeneratedOperationContract<LocalOperations>
                check(contract.contractId == "main.fixture.LocalOperations")
                val target = LocalOperationsImpl()
                val operationKeys = mutableSetOf<String>()
                val route = object : GeneratedOperationRoute {
                    override fun invokeBlocking(ref: OperationRef<*, *>, arguments: List<Any?>): Any? {
                        operationKeys += ref.dispatchKey
                        return contract.localDispatcher.invokeBlocking(ref, target, arguments)
                    }
                    override suspend fun invoke(ref: OperationRef<*, *>, arguments: List<Any?>): Any? {
                        operationKeys += ref.dispatchKey
                        return contract.localDispatcher.invoke(ref, target, arguments)
                    }
                }
                val proxy = contract.createProxy(route)
                check(proxy.add(2, 3) == 5)
                check(proxy.combine("x", 3) == "xxx")
                check(proxy.select(7) == "int:7")
                check(proxy.select("a") == "string:a")
                check(proxy.nullableList(listOf("x", null)) == listOf("x", null))
                check(generated.shape.contains("kotlin.collections.List")) { generated.shape }
                check(generated.shape.contains("kotlin.String?")) { generated.shape }
                check(generated.shape.contains("->kotlin.collections.List")) { generated.shape }
                java.io.File("build/local-operation-identity.txt").writeText(
                    contract.contractId + "\n" + contract.shape + "\n" +
                        operationKeys.sorted().joinToString("\n")
                )

                fun operationsFor(id: String): Operations {
                    check(contracts.any { it.contractId == id }) { "missing operation ${'$'}id; found ${'$'}{contracts.map { it.contractId }}" }
                    val operationContract = contracts.single { it.contractId == id }
                    val contribution = module.contributions().single { it.contractId == id }
                    val implementation = contribution.create(context)
                    val dispatchRoute = object : GeneratedOperationRoute {
                        override fun invokeBlocking(ref: OperationRef<*, *>, arguments: List<Any?>): Any? =
                            operationContract.localDispatcher.invokeBlocking(ref, implementation, arguments)
                        override suspend fun invoke(ref: OperationRef<*, *>, arguments: List<Any?>): Any? =
                            operationContract.localDispatcher.invoke(ref, implementation, arguments)
                    }
                    return object : Operations {
                        @Suppress("UNCHECKED_CAST")
                        override fun <T : Any> resolve(contract: Class<T>): T =
                            operationContract.createProxy(dispatchRoute) as T
                    }
                }
                check(operationsFor("main.fixture.addValues").addValues(4, 5) == 9)
                val classify = contracts.single { it.contractId == "main.fixture.classify" }
                check(classify.shape.contains("classify|classify|(I)Ljava/lang/String;")) { classify.shape }
                check(classify.shape.contains("classify|classify|(Ljava/lang/String;)Ljava/lang/String;")) { classify.shape }
                check(operationsFor("main.fixture.classify").classify(8) == "number:8")
                check(operationsFor("main.fixture.classify").classify("x") == "text:x")
                check(operationsFor("main.fixture.ObjectFunctions.triple").triple(4) == 12)
                check(operationsFor("main.fixture.CompanionFunctions.Companion.cube").cube(3) == 27)
                check(operationsFor("main.fixture.CompanionFunctions.square").square(5) == 25)
                check(contracts.single { it.contractId == "main.fixture.CompanionFunctions.square" }
                    .shape.contains("|STATIC|"))
                check(contracts.single { it.contractId == "main.fixture.CompanionFunctions.Companion.cube" }
                    .shape.contains("|COMPANION|"))
                val classContract = contracts.single { it.contractId == "main.fixture.FinalOperations" }
                check(classContract.contractClass == FinalOperationsOperations::class.java)
                val classTarget = module.contributions().single { it.contractId == "main.fixture.FinalOperations" }.create(context)
                val classProxy = classContract.createProxy(object : GeneratedOperationRoute {
                    override fun invokeBlocking(ref: OperationRef<*, *>, arguments: List<Any?>): Any? =
                        classContract.localDispatcher.invokeBlocking(ref, classTarget, arguments)
                    override suspend fun invoke(ref: OperationRef<*, *>, arguments: List<Any?>): Any? =
                        classContract.localDispatcher.invoke(ref, classTarget, arguments)
                }) as FinalOperationsOperations
                check(classProxy.multiply(3, 4) == 12)

                val factoryContract = contracts.single { it.contractId == "fixture.factory" }
                val factoryContribution = module.contributions().single { it.contractId == "fixture.factory" }
                val before = factoryBindings
                val bound = factoryContribution.create(context) as FactoryContract
                check(factoryBindings == before + 1)
                check(bound === existingFactoryValue())
            }
        """)
        val result = try {
            GradleRunner.create()
                .withProjectDir(project.toFile())
                .withArguments("run", "--stacktrace", "--no-configuration-cache")
                .build()
        } catch (failure: org.gradle.testkit.runner.UnexpectedBuildFailure) {
            val generated = project.resolve("build/generated/ksp/main/kotlin/fixture")
            val sources = if (Files.exists(generated)) Files.list(generated).use { paths ->
                paths.filter { it.fileName.toString().contains("FinalOperations") }
                    .map { it.fileName.toString() + "\n" + Files.readString(it) }
                    .toList().joinToString("\n")
            } else ""
            throw AssertionError(failure.message + "\nGENERATED SOURCES:\n" + sources, failure)
        }
        assertTrue(result.output.contains("BUILD SUCCESSFUL"), result.output)
        assertEquals(0, result.tasks.count { it.outcome == org.gradle.testkit.runner.TaskOutcome.FAILED })
        val firstIdentity = Files.readString(project.resolve("build/local-operation-identity.txt"))
        val cleanBuild = GradleRunner.create()
            .withProjectDir(project.toFile())
            .withArguments("clean", "run", "--stacktrace", "--no-configuration-cache")
            .build()
        assertTrue(cleanBuild.output.contains("BUILD SUCCESSFUL"), cleanBuild.output)
        assertEquals(firstIdentity, Files.readString(project.resolve("build/local-operation-identity.txt")))
    }

    @Test
    fun `same explicit contract id with incompatible callable shape reports a conflict`() {
        val apiJar = Path.of(requireNotNull(System.getProperty("lsprivilege.plugin.api.jar")))
        val processorJar = Path.of(requireNotNull(System.getProperty("lsprivilege.operation.processor.jar")))
        Files.copy(apiJar, project.resolve("plugin-api.jar"))
        Files.copy(processorJar, project.resolve("operation-ksp.jar"))
        write("settings.gradle.kts", """
            pluginManagement { repositories { gradlePluginPortal(); mavenCentral() } }
            rootProject.name = "operation-shape-conflict"
        """)
        write("build.gradle.kts", """
            plugins {
                id("org.jetbrains.kotlin.jvm") version "2.5.0"
                id("com.google.devtools.ksp") version "2.3.14"
            }
            repositories { mavenCentral() }
            dependencies {
                implementation(files("plugin-api.jar"))
                ksp(files("operation-ksp.jar"))
                ksp("org.jetbrains.kotlinx:kotlinx-serialization-json:1.12.0")
            }
            ksp {
                arg("lsprivilege.pluginId", "fixture.sdk")
                arg("lsprivilege.groupId", "dev.fixture")
                arg("lsprivilege.operationModuleByContract", "fixture.shared=main")
            }
        """)
        write("src/main/kotlin/fixture/Conflicting.kt", """
            package fixture
            import org.lsposed.lsprivilege.plugin.api.*

            @Operation(id = "fixture.shared")
            interface FirstContract { fun run(value: Int): Int }
            @Contribution class FirstImpl : FirstContract { override fun run(value: Int) = value }

            @Operation(id = "fixture.shared")
            interface SecondContract { fun run(value: String): String }
            @Contribution class SecondImpl : SecondContract { override fun run(value: String) = value }
        """)
        val result = GradleRunner.create()
            .withProjectDir(project.toFile())
            .withArguments("kspKotlin", "--stacktrace", "--no-configuration-cache")
            .buildAndFail()
        assertTrue(result.output.contains("operation contract id fixture.shared has conflicting or duplicate callable shape"), result.output)
    }

    @Test
    fun `signature change changes generated shape and dispatch key`() {
        val shapeProject = project.resolve("signature-change")
        Files.createDirectories(shapeProject)
        val apiJar = Path.of(requireNotNull(System.getProperty("lsprivilege.plugin.api.jar")))
        val processorJar = Path.of(requireNotNull(System.getProperty("lsprivilege.operation.processor.jar")))
        Files.copy(apiJar, shapeProject.resolve("plugin-api.jar"))
        Files.copy(processorJar, shapeProject.resolve("operation-ksp.jar"))
        writeAt(shapeProject, "settings.gradle.kts", """
            pluginManagement { repositories { gradlePluginPortal(); mavenCentral() } }
            rootProject.name = "operation-signature-change"
        """)
        writeAt(shapeProject, "build.gradle.kts", """
            plugins {
                application
                id("org.jetbrains.kotlin.jvm") version "2.5.0"
                id("com.google.devtools.ksp") version "2.3.14"
            }
            application { mainClass.set("fixture.CheckKt") }
            repositories { mavenCentral() }
            dependencies { implementation(files("plugin-api.jar")); ksp(files("operation-ksp.jar")); ksp("org.jetbrains.kotlinx:kotlinx-serialization-json:1.12.0") }
            ksp {
                arg("lsprivilege.pluginId", "fixture.sdk")
                arg("lsprivilege.groupId", "dev.fixture")
                arg("lsprivilege.operationModuleByContract", "fixture.signature=main")
            }
        """)
        writeAt(shapeProject, "src/main/kotlin/fixture/Signature.kt", signatureFixture("Int"))
        writeAt(shapeProject, "src/main/kotlin/fixture/Check.kt", """
            package fixture
            import org.lsposed.lsprivilege.plugin.api.*
            import java.util.ServiceLoader

            fun main() {
                val contract = ServiceLoader.load(GeneratedOperationModule::class.java).single().contracts().single()
                val keys = mutableListOf<String>()
                val route = object : GeneratedOperationRoute {
                    override fun invokeBlocking(ref: OperationRef<*, *>, arguments: List<Any?>): Any? {
                        keys += ref.dispatchKey
                        return arguments.single()
                    }
                    override suspend fun invoke(ref: OperationRef<*, *>, arguments: List<Any?>): Any? = invokeBlocking(ref, arguments)
                }
                val proxy = contract.createProxy(route)
                val method = contract.contractClass.methods.single { it.name == "run" }
                val argument: Any = if (method.parameterTypes.single() == Long::class.javaPrimitiveType) 9L else 9
                method.invoke(proxy, argument)
                println("identity=${'$'}{contract.shape}|${'$'}{keys.single()}")
            }
        """)
        val first = GradleRunner.create().withProjectDir(shapeProject.toFile())
            .withArguments("run", "--no-configuration-cache").build()
        assertTrue(first.output.contains("BUILD SUCCESSFUL"), first.output)
        val firstIdentity = first.output.lineSequence().single { it.startsWith("identity=") }

        writeAt(shapeProject, "src/main/kotlin/fixture/Signature.kt", signatureFixture("Long"))
        val second = GradleRunner.create().withProjectDir(shapeProject.toFile())
            .withArguments("clean", "run", "--no-configuration-cache").build()
        assertTrue(second.output.contains("BUILD SUCCESSFUL"), second.output)
        val secondIdentity = second.output.lineSequence().single { it.startsWith("identity=") }
        assertTrue(firstIdentity != secondIdentity, "signature change must change shape and dispatch key")
    }

    @Test
    fun `incremental generation tracks every callable and contribution source`() {
        val incremental = project.resolve("incremental-origins")
        Files.createDirectories(incremental)
        Files.copy(Path.of(requireNotNull(System.getProperty("lsprivilege.plugin.api.jar"))), incremental.resolve("plugin-api.jar"))
        Files.copy(Path.of(requireNotNull(System.getProperty("lsprivilege.operation.processor.jar"))), incremental.resolve("operation-ksp.jar"))
        writeAt(incremental, "settings.gradle.kts", """
            pluginManagement { repositories { gradlePluginPortal(); mavenCentral() } }
            rootProject.name = "operation-incremental-origins"
        """)
        writeAt(incremental, "build.gradle.kts", """
            plugins {
                id("org.jetbrains.kotlin.jvm") version "2.5.0"
                id("com.google.devtools.ksp") version "2.3.14"
            }
            repositories { mavenCentral() }
            dependencies { implementation(files("plugin-api.jar")); ksp(files("operation-ksp.jar")); ksp("org.jetbrains.kotlinx:kotlinx-serialization-json:1.12.0") }
            ksp {
                arg("lsprivilege.pluginId", "fixture.sdk")
                arg("lsprivilege.groupId", "dev.fixture")
                arg("lsprivilege.moduleId", "main")
            }
        """)
        writeAt(incremental, "src/main/kotlin/fixture/FirstCallable.kt", """
            package fixture
            import org.lsposed.lsprivilege.plugin.api.*
            @Operation(id = "fixture.split") fun first(value: Int): Int = value
        """)
        val secondCallable = incremental.resolve("src/main/kotlin/fixture/SecondCallable.kt")
        writeAt(incremental, "src/main/kotlin/fixture/SecondCallable.kt", """
            package fixture
            import org.lsposed.lsprivilege.plugin.api.*
            @Operation(id = "fixture.split") fun second(value: String): String = value
        """)
        writeAt(incremental, "src/main/kotlin/fixture/Contract.kt", """
            package fixture
            import org.lsposed.lsprivilege.plugin.api.*
            @Operation(id = "fixture.bound") interface BoundContract { fun value(): String }
        """)
        writeAt(incremental, "src/main/kotlin/fixture/Contribution.kt", contributionFixture(asObject = false))

        val runner = GradleRunner.create().withProjectDir(incremental.toFile())
        val first = runner.withArguments("kspKotlin", "--no-configuration-cache").build()
        assertTrue(first.output.contains("BUILD SUCCESSFUL"), first.output)
        assertTrue(generatedKotlin(incremental).contains("second"))
        assertTrue(generatedKotlin(incremental).contains("BoundImpl()"))

        Files.delete(secondCallable)
        val afterDelete = runner.withArguments("kspKotlin", "--no-configuration-cache").build()
        assertTrue(afterDelete.output.contains("BUILD SUCCESSFUL"), afterDelete.output)
        assertTrue(!generatedKotlin(incremental).contains("second"), "deleted callable must leave no generated dispatch")

        writeAt(incremental, "src/main/kotlin/fixture/Contribution.kt", contributionFixture(asObject = true))
        val afterContributionChange = runner.withArguments("kspKotlin", "--no-configuration-cache").build()
        assertTrue(afterContributionChange.output.contains("BUILD SUCCESSFUL"), afterContributionChange.output)
        val generated = generatedKotlin(incremental)
        assertTrue(generated.contains("return fixture.BoundImpl"))
        assertTrue(!generated.contains("return fixture.BoundImpl()"), "contribution binding must be regenerated from its own source")
    }

    private fun contributionFixture(asObject: Boolean): String = """
        package fixture
        import org.lsposed.lsprivilege.plugin.api.*
        @Contribution ${if (asObject) "object" else "class"} BoundImpl : BoundContract {
            override fun value(): String = "bound"
        }
    """.trimIndent()

    private fun generatedKotlin(root: Path): String {
        val generated = root.resolve("build/generated/ksp/main/kotlin")
        return Files.walk(generated).use { paths ->
            paths.filter { Files.isRegularFile(it) && it.fileName.toString().endsWith(".kt") }
                .map(Files::readString)
                .toList()
                .joinToString("\n")
        }
    }

    private fun signatureFixture(type: String) = """
        package fixture
        import org.lsposed.lsprivilege.plugin.api.*
        @Operation(id = "fixture.signature")
        interface SignatureContract { fun run(value: $type): $type }
        @Contribution class SignatureImpl : SignatureContract { override fun run(value: $type) = value }
    """.trimIndent()

    private fun writeAt(root: Path, relative: String, content: String) {
        val path = root.resolve(relative)
        Files.createDirectories(path.parent)
        Files.writeString(path, content)
    }

    private fun write(relative: String, content: String) {
        val path = project.resolve(relative)
        Files.createDirectories(path.parent)
        Files.writeString(path, content)
    }
}
