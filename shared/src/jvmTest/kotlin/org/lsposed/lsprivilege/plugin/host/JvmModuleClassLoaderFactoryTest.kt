package org.lsposed.lsprivilege.plugin.host

import com.sun.jna.Native
import com.sun.jna.Pointer
import java.nio.file.Files
import java.nio.file.Path
import java.util.jar.JarOutputStream
import kotlin.io.path.createTempDirectory
import kotlin.test.Test
import kotlin.test.assertSame
import kotlin.test.assertEquals
import kotlin.test.assertNull

class JvmModuleClassLoaderFactoryTest {
    @Test
    fun dependentPluginModulesResolveTheSharedHostJnaClasses() {
        val root = createTempDirectory("shared-jna-classloader")
        val firstCode = emptyJar(root.resolve("first.jar"))
        val secondCode = emptyJar(root.resolve("second.jar"))
        val factory = JvmModuleClassLoaderFactory()
        val hostJnaLoader = Native::class.java.classLoader
        val first = factory.open(
            ModuleCodeSource(runtimeModuleId("fixture.first", "main"), listOf(firstCode)),
            emptyList(),
            hostJnaLoader,
        )
        val second = factory.open(
            ModuleCodeSource(runtimeModuleId("fixture.second", "main"), listOf(secondCode)),
            listOf(first),
            hostJnaLoader,
        )

        try {
            val firstPointer = first.classLoader.loadClass(Pointer::class.java.name)
            val secondPointer = second.classLoader.loadClass(Pointer::class.java.name)
            assertSame(Pointer::class.java, firstPointer)
            assertSame(firstPointer, secondPointer)
            assertSame(hostJnaLoader, firstPointer.classLoader)
        } finally {
            second.close()
            first.close()
        }
    }

    @Test
    fun jvmPluginLoaderUsesItsHostSuppliedNativeSearchDirectories() {
        val root = createTempDirectory("module-native-search-path")
        val library = root.resolve(System.mapLibraryName("fixture_native"))
        Files.write(library, byteArrayOf(1, 2, 3))
        val factory = JvmModuleClassLoaderFactory()
        val loader = factory.open(
            ModuleCodeSource(
                runtimeModuleId("fixture.native", "main"),
                listOf(emptyJar(root.resolve("native-owner.jar"))),
                listOf(root),
            ),
            emptyList(),
            Native::class.java.classLoader,
        )
        try {
            val findLibrary = loader.classLoader.javaClass.getDeclaredMethod("findLibrary", String::class.java)
            findLibrary.isAccessible = true
            assertEquals(library.toString(), findLibrary.invoke(loader.classLoader, "fixture_native"))
            assertNull(findLibrary.invoke(loader.classLoader, "not_packaged"))
        } finally {
            loader.close()
        }
    }

    @Test
    fun eachModuleSearchesItsOwnSameNamedLibraryBeforeDependenciesAndExcludesUnrelatedModules() {
        val root = createTempDirectory("module-native-closure")
        val ownerDirectory = Files.createDirectories(root.resolve("owner"))
        val dependencyDirectory = Files.createDirectories(root.resolve("dependency"))
        val unrelatedDirectory = Files.createDirectories(root.resolve("unrelated"))
        val libraryName = System.mapLibraryName("fixture_same")
        val ownerLibrary = ownerDirectory.resolve(libraryName).also { Files.write(it, byteArrayOf(1)) }
        val dependencyLibrary = dependencyDirectory.resolve(libraryName).also { Files.write(it, byteArrayOf(2)) }
        val dependencyOnlyLibrary = dependencyDirectory.resolve(System.mapLibraryName("fixture_dependency_only"))
            .also { Files.write(it, byteArrayOf(4)) }
        val unrelatedLibrary = unrelatedDirectory.resolve(libraryName).also { Files.write(it, byteArrayOf(3)) }
        val factory = JvmModuleClassLoaderFactory()
        val platform = Native::class.java.classLoader
        val dependency = factory.open(
            ModuleCodeSource(
                runtimeModuleId("fixture.dependency", "main"),
                listOf(emptyJar(root.resolve("dependency.jar"))),
                listOf(dependencyDirectory),
            ),
            emptyList(),
            platform,
        )
        val owner = factory.open(
            ModuleCodeSource(
                runtimeModuleId("fixture.owner", "main"),
                listOf(emptyJar(root.resolve("owner.jar"))),
                listOf(ownerDirectory, dependencyDirectory),
            ),
            listOf(dependency),
            platform,
        )
        val unrelated = factory.open(
            ModuleCodeSource(
                runtimeModuleId("fixture.unrelated", "main"),
                listOf(emptyJar(root.resolve("unrelated.jar"))),
                listOf(unrelatedDirectory),
            ),
            emptyList(),
            platform,
        )
        try {
            fun resolved(loader: ModuleRuntimeClassLoader): String? {
                val method = loader.classLoader.javaClass.getDeclaredMethod("findLibrary", String::class.java)
                method.isAccessible = true
                return method.invoke(loader.classLoader, "fixture_same") as String?
            }
            fun searchPath(loader: ModuleRuntimeClassLoader): List<Path> {
                val field = loader.classLoader.javaClass.getDeclaredField("nativeLibrarySearchPath")
                field.isAccessible = true
                @Suppress("UNCHECKED_CAST")
                return field.get(loader.classLoader) as List<Path>
            }
            assertEquals(ownerLibrary.toString(), resolved(owner))
            assertEquals(dependencyLibrary.toString(), resolved(dependency))
            assertEquals(unrelatedLibrary.toString(), resolved(unrelated))
            val findLibrary = owner.classLoader.javaClass.getDeclaredMethod("findLibrary", String::class.java)
            findLibrary.isAccessible = true
            assertEquals(dependencyOnlyLibrary.toString(), findLibrary.invoke(owner.classLoader, "fixture_dependency_only"))
            assertEquals(listOf(ownerDirectory, dependencyDirectory), searchPath(owner))
            assertEquals(listOf(unrelatedDirectory), searchPath(unrelated))
        } finally {
            unrelated.close()
            owner.close()
            dependency.close()
        }
    }

    @Test
    fun runtimeNativeClosureKeepsOwnerFirstDependencyVisibleAndUnrelatedAbsent() {
        val owner = runtimeModuleId("fixture.owner", "main")
        val dependency = runtimeModuleId("fixture.dependency", "main")
        val unrelated = runtimeModuleId("fixture.unrelated", "main")
        val ownerPath = Path.of("/frozen/owner")
        val dependencyPath = Path.of("/frozen/dependency")
        val unrelatedPath = Path.of("/frozen/unrelated")
        val paths = mapOf(
            owner to listOf(ownerPath),
            dependency to listOf(dependencyPath),
            unrelated to listOf(unrelatedPath),
        )
        val graph = mapOf(owner to listOf(dependency), dependency to emptyList(), unrelated to emptyList())

        assertEquals(
            listOf(ownerPath, dependencyPath),
            moduleNativeSearchPath(owner, graph, listOf(dependency, owner, unrelated), paths),
        )
        assertEquals(listOf(dependencyPath), moduleNativeSearchPath(dependency, graph, listOf(dependency, owner, unrelated), paths))
        assertEquals(listOf(unrelatedPath), moduleNativeSearchPath(unrelated, graph, listOf(dependency, owner, unrelated), paths))
    }

    private fun runtimeModuleId(pluginId: String, moduleId: String) = RuntimeModuleId(
        org.lsposed.lsprivilege.plugin.api.PluginIdentity(
            org.lsposed.lsprivilege.plugin.api.PluginReleaseIdentity("dev.fixture.author", "fixture", pluginId, 1L, "a".repeat(64))),
        moduleId,
    )

    private fun emptyJar(path: Path): Path {
        Files.newOutputStream(path).use { output -> JarOutputStream(output).use { } }
        return path
    }
}
