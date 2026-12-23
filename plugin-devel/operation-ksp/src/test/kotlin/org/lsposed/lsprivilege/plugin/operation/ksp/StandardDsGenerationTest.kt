package org.lsposed.lsprivilege.plugin.operation.ksp

import java.nio.file.Files
import java.nio.file.Path
import java.util.zip.ZipFile
import javax.xml.parsers.DocumentBuilderFactory
import org.gradle.testkit.runner.GradleRunner
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir

class StandardDsGenerationTest {
    @TempDir lateinit var project: Path

    @Test
    fun `independent API two extensions and aggregate compile directly to standard DS descriptions`() {
        fixture()
        runner(":trailing:jar", ":todo:jar", ":owner:jar").build()
        listOf("trailing" to "example.scan.trailing.TrailingCheck", "todo" to "example.scan.todo.TodoCheck").forEach { (module, implementation) ->
            val component = component(module, implementation)
            assertEquals(implementation, component.getAttribute("name"))
            assertEquals(implementation + "__Definitions", component.getElementsByTagName("implementation").item(0).attributes.getNamedItem("class").nodeValue)
            assertEquals("org.lsposed.lsprivilege.plugin.api.internal.PluginDefinitionProvider", component.getElementsByTagName("provide").item(0).attributes.getNamedItem("interface").nodeValue)
            assertEquals("example.scan.api.TextCheck", property(component, "lsprivilege.service.type"))
            assertEquals(0, component.getElementsByTagName("reference").length)
            assertEquals("example.scan.checks", property(component, "lsprivilege.extension.point"))
            assertEquals("MULTIPLE", property(component, "lsprivilege.extension.cardinality"))
            assertTrue(property(component, "lsprivilege.extension.shape").contains("|inspect|"))
            assertFalse(property(component, "lsprivilege.extension.shape").contains("nonContractHelper"))
        }
        val owner = component("owner", "example.scan.owner.ScanOperationsImpl")
        assertEquals("0", owner.getAttribute("init"))
        assertEquals("org.lsposed.lsprivilege.plugin.api.internal.PluginDefinitionProvider", owner.getElementsByTagName("provide").item(0).attributes.getNamedItem("interface").nodeValue)
        assertEquals("example.scan.api.ScanOperations", property(owner, "lsprivilege.service.type"))
        assertEquals("example.scan.local", property(owner, "lsprivilege.operation.id"))
        assertEquals(0, owner.getElementsByTagName("reference").length)
        listOf("trailing", "todo", "owner").forEach { module ->
            ZipFile(project.resolve("$module/build/libs/$module.jar").toFile()).use { jar ->
                val names = jar.entries().asSequence().map { it.name }.toList()
                assertFalse(names.any { "GeneratedContribution" in it || "ManagedOperationHolder" in it || "LocalDispatcher" in it })
                assertFalse(names.any { it.startsWith("META-INF/lsprivilege/operations/") })
            }
        }
    }

    @Test
    fun `deleting a contribution removes its generated XML and implementation from the next jar`() {
        fixture()
        runner(":todo:jar").build()
        component("todo", "example.scan.todo.TodoCheck")
        Files.delete(project.resolve("todo/src/main/kotlin/example/scan/todo/TodoCheck.kt"))
        runner(":todo:jar").build()
        ZipFile(project.resolve("todo/build/libs/todo.jar").toFile()).use { jar ->
            assertFalse(jar.entries().asSequence().any { it.name.endsWith("TodoCheck.class") || it.name.endsWith("TodoCheck__Definitions.class") || it.name.endsWith("example.scan.todo.TodoCheck.xml") })
        }
    }

    @Test
    fun `unsupported constructor reports the named adapter gap instead of invoking the legacy generator`() {
        fixture()
        write("todo/src/main/kotlin/example/scan/todo/TodoCheck.kt", """
            package example.scan.todo
            import example.scan.api.*
            import org.lsposed.lsprivilege.plugin.api.Contribution
            @Contribution(point = CHECKS_ID)
            class TodoCheck(val unsupported: Int) : TextCheck {
                override fun inspect(text: String): List<Finding> = emptyList()
            }
        """)
        val result = runner(":todo:jar").buildAndFail()
        assertTrue(result.output.contains("explicit configuration adapter"), result.output)
        assertTrue(result.output.contains("example.scan.todo.TodoCheck"), result.output)
        assertFalse(result.output.contains("lsprivilege.groupId is required"), result.output)
    }

    @Test
    fun `all default primary parameters use the public JVM no argument constructor`() {
        fixture()
        write("todo/src/main/kotlin/example/scan/todo/TodoCheck.kt", """
            package example.scan.todo
            import example.scan.api.*
            import org.lsposed.lsprivilege.plugin.api.Contribution
            @Contribution
            class TodoCheck(val label: String = "todo") : TextCheck {
                override fun inspect(text: String): List<Finding> = emptyList()
            }
        """)
        runner(":todo:jar").build()
        assertEquals("0", component("todo", "example.scan.todo.TodoCheck").getAttribute("init"))
    }

    @Test
    fun `public nested contribution inside internal owner is diagnosed before DS publication`() {
        fixture()
        write("todo/src/main/kotlin/example/scan/todo/TodoCheck.kt", """
            package example.scan.todo
            import example.scan.api.*
            import org.lsposed.lsprivilege.plugin.api.Contribution
            internal class HiddenOwner {
                @Contribution
                class TodoCheck : TextCheck {
                    override fun inspect(text: String): List<Finding> = emptyList()
                }
            }
        """)
        val result = runner(":todo:jar").buildAndFail()
        assertTrue(result.output.contains("publicly accessible"), result.output)
        assertTrue(result.output.contains("HiddenOwner"), result.output)
    }

    @Test
    fun `Java public class and constructor emit a direct DS service`() {
        fixture()
        Files.delete(project.resolve("todo/src/main/kotlin/example/scan/todo/TodoCheck.kt"))
        write("todo/src/main/java/example/scan/todo/TodoCheck.java", javaContribution("public class TodoCheck", "public TodoCheck() {}"))
        runner(":todo:jar").build()
        assertEquals("0", component("todo", "example.scan.todo.TodoCheck").getAttribute("init"))
    }

    @Test
    fun `Operation class explicitly publishes itself without Contribution and does not publish helpers`() {
        fixture()
        write("todo/src/main/kotlin/example/scan/todo/TodoCheck.kt", """
            package example.scan.todo
            import org.lsposed.lsprivilege.plugin.api.Operation
            @Operation class ConcreteTask {
                fun run(): Int = Helper().value()
                suspend fun suspended(): Int = 2
            }
            class Helper { fun value(): Int = 1 }
        """)
        runner(":todo:jar").build()
        val component = component("todo", "example.scan.todo.ConcreteTask")
        assertEquals("example.scan.todo.ConcreteTask", property(component, "lsprivilege.operation.id"))
        assertEquals("org.lsposed.lsprivilege.plugin.api.internal.PluginDefinitionProvider", component.getElementsByTagName("provide").item(0).attributes.getNamedItem("interface").nodeValue)
        assertEquals("example.scan.todo.ConcreteTask", property(component, "lsprivilege.service.type"))
        ZipFile(project.resolve("todo/build/libs/todo.jar").toFile()).use { jar ->
            assertEquals(1, jar.entries().asSequence().count { it.name.endsWith(".xml") && it.name.startsWith("OSGI-INF/") })
        }
    }

    @Test
    fun `canonical DS shape ignores bodies and source order but changes with public signatures`() {
        fixture()
        fun source(changed: Boolean) = """
            package example.scan.todo
            import org.lsposed.lsprivilege.plugin.api.Operation
            @Operation(id = "fixture.shared")
            class First : OrdinaryInterface {
                override fun exposed(): Int = 1
                fun normal(text: String, count: Int): String = text.repeat(count)
                fun normal(value: Int): String = value.toString()
                suspend fun waiting(value: String?): String? = value
                private fun privateHelper(): Int = 1
            }
            @Operation(id = "fixture.shared")
            class Second : OrdinaryInterface {
                suspend fun waiting(value: String?): String? = "another body"
                fun normal(value: ${if (changed) "Long" else "Int"}): String = "different"
                fun normal(text: String, count: Int): String = "different"
                private fun excludedHelper(): String = "private"
                override fun exposed(): Int = 2
            }
            interface OrdinaryInterface { fun exposed(): Int }
            class UnpublishedHelper { fun extra(): String = "not a contract" }
        """
        write("todo/src/main/kotlin/example/scan/todo/TodoCheck.kt", source(false))
        runner(":todo:jar").build()
        val first = property(component("todo", "example.scan.todo.First"), "lsprivilege.operation.shape")
        val second = property(component("todo", "example.scan.todo.Second"), "lsprivilege.operation.shape")
        assertEquals(first, second)
        assertTrue(first.contains("|normal|") && first.contains("|waiting|") && first.contains("|suspend|"), first)
        assertTrue(first.contains("kotlin.String?") && first.contains("kotlin.Int"), first)
        assertTrue(first.contains("|exposed|"), first)
        assertTrue(!first.contains("Helper") && !first.contains("extra"), first)
        write("todo/src/main/kotlin/example/scan/todo/TodoCheck.kt", source(true))
        runner(":todo:jar").build()
        assertEquals(first, property(component("todo", "example.scan.todo.First"), "lsprivilege.operation.shape"))
        assertTrue(first != property(component("todo", "example.scan.todo.Second"), "lsprivilege.operation.shape"))
        ZipFile(project.resolve("todo/build/libs/todo.jar").toFile()).use { jar ->
            assertEquals(2, jar.entries().asSequence().count { it.name.startsWith("OSGI-INF/") && it.name.endsWith(".xml") })
        }
    }

    @Test
    fun `unimplemented shape surfaces remain explicit without rejecting the declared service or publishing partial shape`() {
        fixture()
        write("todo/src/main/kotlin/example/scan/todo/TodoCheck.kt", """
            package example.scan.todo
            import org.lsposed.lsprivilege.plugin.api.Operation
            @Operation class NeedsMetadataAdapter {
                val title: String = "public getter"
                fun ordinary(): Int = 1
                fun <T> identity(value: T): T = value
            }
        """)
        runner(":todo:jar").build()
        val xml = component("todo", "example.scan.todo.NeedsMetadataAdapter")
        assertEquals("UNAVAILABLE", property(xml, "lsprivilege.contract.shape.status"))
        val gaps = property(xml, "lsprivilege.contract.shape.gaps")
        assertTrue(gaps.contains("title") && gaps.contains("identity"), gaps)
        val properties = xml.getElementsByTagName("property")
        assertFalse((0 until properties.length).any {
            (properties.item(it) as org.w3c.dom.Element).getAttribute("name") == "lsprivilege.operation.shape"
        })
    }

    @Test
    fun `KSP JVM mapping handles boxed arrays nested classes and inherited member substitution`() {
        fixture()
        fun source(argument: String) = """
            package example.scan.todo
            import org.lsposed.lsprivilege.plugin.api.Operation
            class Nest { class Item }
            open class Base<T> { fun echo(value: T): T = value }
            @Operation(id = "fixture.inherited") class Inherited : Base<$argument>()
            @Operation class Mapped {
                fun boxed(value: Int?): Int? = value
                fun array(value: Array<String>): Array<String> = value
                fun nested(value: Nest.Item): Nest.Item = value
            }
            @JvmInline value class Token(val value: Int)
            @Operation class NeedsValueMapping { fun value(token: Token): Token = token }
        """
        write("todo/src/main/kotlin/example/scan/todo/TodoCheck.kt", source("String"))
        runner(":todo:jar").build()
        val mapped = property(component("todo", "example.scan.todo.Mapped"), "lsprivilege.operation.shape")
        assertTrue(mapped.contains("(Ljava/lang/Integer;)Ljava/lang/Integer;"), mapped)
        assertTrue(mapped.contains("([Ljava/lang/String;)[Ljava/lang/String;"), mapped)
        assertTrue(mapped.contains("example/scan/todo/Nest${'$'}Item"), mapped)
        val inherited = property(component("todo", "example.scan.todo.Inherited"), "lsprivilege.operation.shape")
        assertTrue(inherited.contains("kotlin.String"), inherited)
        assertFalse(inherited.contains("LT;"), inherited)
        val unavailable = component("todo", "example.scan.todo.NeedsValueMapping")
        assertEquals("UNAVAILABLE", property(unavailable, "lsprivilege.contract.shape.status"))
        assertTrue(property(unavailable, "lsprivilege.contract.shape.gaps").contains("value-class"))
        write("todo/src/main/kotlin/example/scan/todo/TodoCheck.kt", source("Int"))
        runner(":todo:jar").build()
        val changed = property(component("todo", "example.scan.todo.Inherited"), "lsprivilege.operation.shape")
        assertTrue(changed.contains("kotlin.Int"), changed)
        assertTrue(changed != inherited)
    }

    @Test
    fun `Java package visibility on a constructor class or enclosing class is not public`() {
        fixture()
        Files.delete(project.resolve("todo/src/main/kotlin/example/scan/todo/TodoCheck.kt"))
        val cases = listOf(
            javaContribution("public class TodoCheck", "TodoCheck() {}") to "unambiguous public constructor",
            javaContribution("class TodoCheck", "public TodoCheck() {}") to "publicly accessible",
            """
                package example.scan.todo;
                class HiddenOwner {
                    @org.lsposed.lsprivilege.plugin.api.Contribution
                    public static class TodoCheck implements example.scan.api.TextCheck {
                        public TodoCheck() {}
                        public java.util.List<example.scan.api.Finding> inspect(String text) {
                            return java.util.Collections.emptyList();
                        }
                    }
                }
            """ to "publicly accessible",
        )
        cases.forEach { (source, diagnostic) ->
            write("todo/src/main/java/example/scan/todo/TodoCheck.java", source)
            val result = runner(":todo:jar").buildAndFail()
            assertTrue(result.output.contains(diagnostic), result.output)
            assertTrue(result.output.contains("TodoCheck"), result.output)
        }
    }

    @Test
    fun `explicit point uses effective Operation identity and disambiguates multiple contracts`() {
        fixture()
        Files.writeString(project.resolve("scan-api/src/main/kotlin/example/scan/api/Contracts.kt"),
            "\n@Operation interface Work { fun work(): String }\n", java.nio.file.StandardOpenOption.APPEND)
        fun implementation(point: String) = """
            package example.scan.todo
            import example.scan.api.*
            import org.lsposed.lsprivilege.plugin.api.Contribution
            @Contribution(point = "$point")
            class TodoCheck : Work, ScanOperations {
                override fun work(): String = "work"
                override fun scan(text: String, includeTodo: Boolean): List<Finding> = emptyList()
            }
        """
        listOf("example.scan.api.Work" to "example.scan.api.Work", "example.scan.local" to "example.scan.api.ScanOperations")
            .forEach { (point, service) ->
                write("todo/src/main/kotlin/example/scan/todo/TodoCheck.kt", implementation(point))
                runner(":todo:jar").build()
                val component = component("todo", "example.scan.todo.TodoCheck")
                assertEquals(point, property(component, "lsprivilege.operation.id"))
                assertEquals("org.lsposed.lsprivilege.plugin.api.internal.PluginDefinitionProvider", component.getElementsByTagName("provide").item(0).attributes.getNamedItem("interface").nodeValue)
                assertEquals(service, property(component, "lsprivilege.service.type"))
            }
        write("todo/src/main/kotlin/example/scan/todo/TodoCheck.kt", implementation(""))
        val result = runner(":todo:jar").buildAndFail()
        assertTrue(result.output.contains("one unambiguous declared contract"), result.output)
    }

    private fun javaContribution(declaration: String, constructor: String) = """
        package example.scan.todo;
        @org.lsposed.lsprivilege.plugin.api.Contribution
        $declaration implements example.scan.api.TextCheck {
            $constructor
            public java.util.List<example.scan.api.Finding> inspect(String text) {
                return java.util.Collections.emptyList();
            }
        }
    """

    private fun fixture() {
        val apiRuntime = requireNotNull(System.getProperty("lsprivilege.plugin.api.runtime.classpath"))
            .split(java.io.File.pathSeparator).joinToString(", ") {
                "\"" + it.replace("\\", "\\\\").replace("\"", "\\\"") + "\""
            }
        Files.copy(Path.of(requireNotNull(System.getProperty("lsprivilege.plugin.api.jar"))), project.resolve("plugin-api.jar"))
        Files.copy(Path.of(requireNotNull(System.getProperty("lsprivilege.operation.processor.jar"))), project.resolve("operation-ksp.jar"))
        // TestKit reuses its daemon across these multi-project KSP builds; its default
        // 384 MiB metaspace was exhausted before the regression cases reached processing.
        write("gradle.properties", """
            org.gradle.jvmargs=-Xmx512m -XX:MaxMetaspaceSize=1024m -Dfile.encoding=UTF-8
        """)
        write("settings.gradle.kts", """
            pluginManagement { repositories { gradlePluginPortal(); mavenCentral() } }
            dependencyResolutionManagement { repositories { mavenCentral() } }
            rootProject.name = "standard-ds-author"
            include("scan-api", "trailing", "todo", "owner")
        """)
        write("build.gradle.kts", """
            plugins {
                id("org.jetbrains.kotlin.jvm") version "2.5.0" apply false
                id("com.google.devtools.ksp") version "2.3.14" apply false
            }
        """)
        listOf("scan-api", "trailing", "todo", "owner").forEach { module ->
            val apiDependency = if (module == "scan-api") "" else "implementation(project(\":scan-api\"))"
            write("$module/build.gradle.kts", """
                plugins {
                    id("org.jetbrains.kotlin.jvm")
                    id("com.google.devtools.ksp")
                }
                dependencies {
                    implementation(files(rootProject.file("plugin-api.jar")))
                    implementation(files($apiRuntime))
                    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-core:1.10.2")
                    $apiDependency
                    ksp(files(rootProject.file("operation-ksp.jar")))
                    ksp("org.jetbrains.kotlinx:kotlinx-serialization-json:1.12.0")
                }
                ksp { arg("lsprivilege.generation", "ds") }
            """)
        }
        write("scan-api/src/main/kotlin/example/scan/api/Contracts.kt", """
            package example.scan.api
            import org.lsposed.lsprivilege.plugin.api.*
            const val CHECKS_ID = "example.scan.checks"
            data class Finding(val ruleId: String, val message: String)
            @ExtensionPoint(id = CHECKS_ID, cardinality = ExtensionCardinality.MULTIPLE)
            interface TextCheck { fun inspect(text: String): List<Finding> }
            val CHECKS = ExtensionPointName(CHECKS_ID, TextCheck::class.java)
            @Operation(id = "example.scan.local")
            interface ScanOperations { fun scan(text: String, includeTodo: Boolean): List<Finding> }
        """)
        write("trailing/src/main/kotlin/example/scan/trailing/TrailingCheck.kt", """
            package example.scan.trailing
            import example.scan.api.*
            import org.lsposed.lsprivilege.plugin.api.Contribution
            @Contribution(point = CHECKS_ID, id = "example.scan.trailing")
            class TrailingCheck : TextCheck {
                fun nonContractHelper(): Int = 7
                override fun inspect(text: String): List<Finding> =
                    if (text.endsWith(" ")) listOf(Finding("trailing", "Trailing whitespace")) else emptyList()
            }
        """)
        write("todo/src/main/kotlin/example/scan/todo/TodoCheck.kt", """
            package example.scan.todo
            import example.scan.api.*
            import org.lsposed.lsprivilege.plugin.api.Contribution
            @Contribution(id = "example.scan.todo")
            class TodoCheck : TextCheck {
                override fun inspect(text: String): List<Finding> =
                    if ("TODO" in text) listOf(Finding("todo", "Pending task")) else emptyList()
            }
        """)
        write("owner/src/main/kotlin/example/scan/owner/ScanOperationsImpl.kt", """
            package example.scan.owner
            import example.scan.api.*
            import org.lsposed.lsprivilege.plugin.api.*
            @Contribution
            class ScanOperationsImpl(private val context: PluginContext) : ScanOperations {
                override fun scan(text: String, includeTodo: Boolean): List<Finding> =
                    context.extensions.extensions(CHECKS).flatMap { it.inspect(text) }
                        .filter { includeTodo || it.ruleId != "todo" }.sortedBy { it.ruleId }
            }
        """)
    }

    private fun component(module: String, implementation: String): org.w3c.dom.Element =
        ZipFile(project.resolve("$module/build/libs/$module.jar").toFile()).use { jar ->
            val entry = requireNotNull(jar.getEntry("OSGI-INF/lsprivilege/$implementation.xml"))
            jar.getInputStream(entry).use { DocumentBuilderFactory.newInstance().apply { isNamespaceAware = true }
                .newDocumentBuilder().parse(it).documentElement }
        }

    private fun property(component: org.w3c.dom.Element, name: String): String {
        val properties = component.getElementsByTagName("property")
        return (0 until properties.length).map { properties.item(it) as org.w3c.dom.Element }
            .single { it.getAttribute("name") == name }.getAttribute("value")
    }

    private fun runner(vararg tasks: String) = GradleRunner.create().withProjectDir(project.toFile())
        .withArguments(*tasks, "--stacktrace", "--max-workers=1")

    private fun write(path: String, text: String) {
        val file = project.resolve(path)
        Files.createDirectories(file.parent)
        Files.writeString(file, text.trimIndent() + "\n")
    }
}
