package org.lsposed.lsprivilege.buildlogic.pluginpackage

import java.nio.file.Path
import java.nio.file.Files
import java.util.jar.Manifest
import java.util.zip.ZipFile
import org.junit.jupiter.api.Assertions.*
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir

/** One actual AGP/KSP/CMake build. Native payload preservation is not native execution. */
class AndroidLibraryProducerQualificationTest {
    @TempDir lateinit var directory: Path

    @Test fun `normal AGP variant feeds standard bundle without a Java component or dropped AAR entries`() {
        val author = AndroidPluginBuildTest().also { it.directory = directory; it.fixture() }
        Files.writeString(directory.resolve("settings.gradle.kts"), "\ninclude(\"embedded\")\n", java.nio.file.StandardOpenOption.APPEND)
        author.write("embedded/build.gradle.kts", "plugins { `java-library` }; java { toolchain.languageVersion.set(JavaLanguageVersion.of(21)) }; tasks.withType<JavaCompile>().configureEach { options.release.set(17) }")
        author.write("embedded/src/main/java/fixture/embedded/EmbeddedValue.java", """
            package fixture.embedded;
            public class EmbeddedValue { public static int value() { return 7; } }
        """)
        author.write("embedded/src/main/resources/fixture/embedded/about.txt", "Embedded implementation resource")
        author.write("owner/build.gradle.kts", """
            plugins {
                id("com.android.library") version "9.1.0"
                id("org.lsposed.lsprivilege.android-plugin")
            }
            group = "fixture.android"
            version = "1.0.0"
            android {
                namespace = "fixture.android"
                compileSdk = 37
                buildToolsVersion = "37.0.0"
                ndkVersion = "30.0.16248370"
                defaultConfig {
                    minSdk = 34
                    ndk { abiFilters += "arm64-v8a" }
                    consumerProguardFiles("consumer-rules.pro")
                }
                externalNativeBuild { cmake { path = file("src/main/cpp/CMakeLists.txt"); version = "3.22.1" } }
            }
            androidPlugin { exportedPackages.add("fixture.android;version=1.0.0") }
            val embeddedJar by configurations.creating {
                isCanBeConsumed = false
                isTransitive = false
                attributes {
                    attribute(Usage.USAGE_ATTRIBUTE, objects.named(Usage.JAVA_RUNTIME))
                    attribute(LibraryElements.LIBRARY_ELEMENTS_ATTRIBUTE, objects.named(LibraryElements.JAR))
                }
            }
            dependencies {
                add(embeddedJar.name, project(":embedded"))
                implementation(files(embeddedJar))
                implementation("org.lsposed.lsprivilege.test:sdk-api:1.0")
                add("androidPluginProcessor", "org.lsposed.lsprivilege.test:operation-processor:1.0")
            }
            publishing {
                publications.named<MavenPublication>("androidPlugin") { artifactId = "android-work" }
                repositories { maven { name = "qualification"; url = uri(layout.buildDirectory.dir("qualification-maven")) } }
            }
        """)
        author.write("owner/bnd.bnd", "Require-Capability: fixture.author;filter:=\"(value=kept)\"\n-sdk-android-min: 21")
        author.write("owner/src/main/kotlin/example/scan/owner/Owner.kt", """
            package fixture.android
            import org.lsposed.lsprivilege.plugin.api.Operation
            @Operation(id = "fixture.android.work") class AndroidWork {
                fun platform(): Int = android.os.Build.VERSION.SDK_INT + fixture.embedded.EmbeddedValue.value()
                external fun nativeMarker(): Int
            }
            class Helper
        """)
        author.write("owner/src/main/kotlin/classes/fixture/android/RootOnly.kt", "package classes.fixture.android; class RootOnly")
        author.write("owner/src/main/AndroidManifest.xml", """
            <manifest xmlns:android="http://schemas.android.com/apk/res/android">
                <application><meta-data android:name="qualification" android:value="preserved"/></application>
            </manifest>
        """)
        author.write("owner/src/main/res/values/strings.xml", "<resources><string name=\"qualification\">Preserved</string></resources>")
        author.write("owner/src/main/assets/qualification.txt", "Android asset bytes")
        author.write("owner/consumer-rules.pro", "-keep class fixture.android.** { *; }")
        author.write("owner/src/main/cpp/CMakeLists.txt", """
            cmake_minimum_required(VERSION 3.22.1)
            project(qualification C)
            add_library(qualification SHARED qualification.c)
        """)
        author.write("owner/src/main/cpp/qualification.c", """
            #include <jni.h>
            JNIEXPORT jint JNICALL Java_fixture_android_AndroidWork_nativeMarker(JNIEnv *env, jobject receiver) { return 7; }
        """)
        val result = author.run(":owner:androidPluginDistribution", ":owner:publishAndroidPluginPublicationToQualificationRepository")
        assertTrue(result.output.contains("AAR entry classes.jar: classes and Java resources analyzed by bnd"))
        assertTrue(result.output.contains("native execution UNQUALIFIED"))
        assertFalse(result.output.contains(":owner:compileJava"))
        val published = directory.resolve("owner/build/qualification-maven/fixture/android/android-work/1.0.0")
        ZipFile(published.resolve("android-work-1.0.0.aar").toFile()).use { aar ->
            ZipFile(published.resolve("android-work-1.0.0-jvm.jar").toFile()).use { jvm ->
                ZipFile(published.resolve("android-work-1.0.0-android.jar").toFile()).use { dex ->
                    assertNotNull(jvm.getEntry("fixture/android/AndroidWork.class"))
                    assertNull(jvm.getEntry("org/lsposed/lsprivilege/plugin/api/PluginContext.class"))
                    assertNull(jvm.getEntry("com/android/build/api/variant/AndroidComponentsExtension.class"))
                    assertNull(jvm.getEntry("com/google/devtools/ksp/gradle/KspExtension.class"))
                    assertNull(jvm.getEntry("aQute/bnd/osgi/Builder.class"))
                    assertNotNull(dex.getEntry("classes.dex"))
                    assertArrayEquals(Files.readAllBytes(directory.resolve("owner/src/main/resources/fixture/owner.txt")),
                        dex.getInputStream(dex.getEntry("fixture/owner.txt")).use { it.readBytes() })
                    val manifest = dex.getInputStream(dex.getEntry("META-INF/MANIFEST.MF")).use(::Manifest)
                    val requirements = manifest.mainAttributes.getValue("Require-Capability")
                    assertTrue(requirements.contains("sdk>=34"), requirements)
                    assertTrue(requirements.contains("fixture.author"), requirements)
                    assertFalse(requirements.contains("osgi.ee"), requirements)
                    val component = "OSGI-INF/lsprivilege/fixture.android.AndroidWork.xml"
                    assertTrue(manifest.mainAttributes.getValue("Service-Component").contains(component))
                    assertNotNull(dex.getEntry(component))
                    assertNotNull(dex.getEntry("META-INF/lsprivilege/declarations.json"))
                    assertNotNull(dex.getEntry("META-INF/lsprivilege/content.json"))
                    val entries = aar.entries().asSequence().filter { !it.isDirectory && it.name != "classes.jar" }.toList()
                    val embedded = entries.single { it.name.startsWith("libs/") && it.name.endsWith(".jar") }
                    assertEquals(".," + embedded.name, manifest.mainAttributes.getValue("Bundle-ClassPath"))
                    assertFalse(manifest.mainAttributes.getValue("Import-Package").orEmpty().contains("fixture.embedded"))
                    val embeddedJvm = readAndroidArchive(aar.getInputStream(embedded).use { it.readBytes() })
                    val embeddedAndroid = readAndroidArchive(dex.getInputStream(dex.getEntry(embedded.name)).use { it.readBytes() })
                    assertNotNull(embeddedJvm["fixture/embedded/EmbeddedValue.class"])
                    assertNull(embeddedAndroid["fixture/embedded/EmbeddedValue.class"])
                    assertNotNull(embeddedAndroid["classes.dex"])
                    val embeddedResourcePath = "fixture/embedded/about.txt"
                    val originalResource = Files.readAllBytes(directory.resolve("embedded/src/main/resources/$embeddedResourcePath"))
                    val aarClasses = readAndroidArchive(aar.getInputStream(aar.getEntry("classes.jar")).use { it.readBytes() })
                    assertNotNull(aarClasses[embeddedResourcePath], "AGP hoists local-JAR Java resources into classes.jar")
                    assertArrayEquals(originalResource, aarClasses[embeddedResourcePath])
                    assertArrayEquals(originalResource, jvm.getInputStream(jvm.getEntry(embeddedResourcePath)).use { it.readBytes() })
                    assertArrayEquals(originalResource, dex.getInputStream(dex.getEntry(embeddedResourcePath)).use { it.readBytes() })
                    assertNull(embeddedJvm[embeddedResourcePath])
                    assertNull(embeddedAndroid[embeddedResourcePath])
                    assertNull(dex.getEntry("fixture/embedded/EmbeddedValue.class"))
                    assertDirectoryViews(jvm)
                    assertTrue(entries.any { it.name.startsWith("res/") })
                    assertTrue(entries.any { it.name == "assets/qualification.txt" })
                    assertTrue(entries.any { it.name == "proguard.txt" })
                    entries.forEach { entry ->
                        val bytes = aar.getInputStream(entry).use { it.readBytes() }
                        val preserved = dex.getEntry(entry.name)
                        assertNotNull(preserved, entry.name)
                        if (entry.name != embedded.name) assertArrayEquals(bytes, dex.getInputStream(preserved).use { it.readBytes() }, entry.name)
                        else assertArrayEquals(bytes, jvm.getInputStream(jvm.getEntry(entry.name)).use { it.readBytes() }, entry.name)
                    }
                    val native = entries.single { it.name == "jni/arm64-v8a/libqualification.so" }
                    assertArrayEquals(byteArrayOf(0x7f, 0x45, 0x4c, 0x46), aar.getInputStream(native).use { it.readNBytes(4) })
                }
            }
        }
        val selectedJar = ZipFile(published.resolve("android-work-1.0.0-jvm.jar").toFile()).use { jar ->
            val header = jar.getInputStream(jar.getEntry("META-INF/MANIFEST.MF")).use(::Manifest).mainAttributes.getValue("Bundle-ClassPath")
            aQute.bnd.header.Parameters(header).keys.single { it != "." }
        }
        val retainedResource = "Author nested resource, physically inside this JAR\n".toByteArray()
        val nestedClass = ZipFile(published.resolve("android-work-1.0.0-jvm.jar").toFile()).use { jar ->
            jar.getInputStream(jar.getEntry("fixture/android/Helper.class")).use { it.readBytes() }
        }
        Files.write(directory.resolve("owner/resource.jar"), writeAndroidArchive(linkedMapOf(
            "fixture/android/Helper.class" to nestedClass, "fixture/nested/about.txt" to retainedResource,
        )))
        // A deliberate author BCP does not activate the outer project classes implicitly.
        // This standard bnd include has not been stripped of resources by AGP's local-JAR processing.
        author.write("owner/bnd.bnd", "Bundle-ClassPath: $selectedJar,lib/resources.jar\n-includeresource: lib/resources.jar=resource.jar\nRequire-Capability: fixture.author;filter:=\"(value=kept)\"")
        author.run(":owner:androidPluginDistribution", ":owner:publishAndroidPluginPublicationToQualificationRepository")
        ZipFile(published.resolve("android-work-1.0.0-android.jar").toFile()).use { bundle ->
            val manifest = bundle.getInputStream(bundle.getEntry("META-INF/MANIFEST.MF")).use(::Manifest)
            assertEquals("$selectedJar,lib/resources.jar", manifest.mainAttributes.getValue("Bundle-ClassPath"))
            assertNull(bundle.getEntry("classes.dex"))
            assertNotNull(bundle.getEntry("fixture/android/AndroidWork.class"), "An unselected class remains an ordinary outer resource")
            val nested = readAndroidArchive(bundle.getInputStream(bundle.getEntry(selectedJar)).use { it.readBytes() })
            assertNotNull(nested["classes.dex"])
            assertNull(nested["fixture/embedded/about.txt"])
            val originalResource = Files.readAllBytes(directory.resolve("embedded/src/main/resources/fixture/embedded/about.txt"))
            assertArrayEquals(originalResource, bundle.getInputStream(bundle.getEntry("fixture/embedded/about.txt")).use { it.readBytes() })
            val sourceNested = readAndroidArchive(Files.readAllBytes(directory.resolve("owner/resource.jar")))
            ZipFile(published.resolve("android-work-1.0.0-jvm.jar").toFile()).use { jvm ->
                val beforeDex = readAndroidArchive(jvm.getInputStream(jvm.getEntry("lib/resources.jar")).use { it.readBytes() })
                assertNotNull(beforeDex["fixture/nested/about.txt"])
                assertArrayEquals(sourceNested["fixture/nested/about.txt"], beforeDex["fixture/nested/about.txt"])
            }
            val afterDex = readAndroidArchive(bundle.getInputStream(bundle.getEntry("lib/resources.jar")).use { it.readBytes() })
            assertNotNull(afterDex["classes.dex"])
            assertNull(afterDex["fixture/android/Helper.class"])
            assertNotNull(afterDex["fixture/nested/about.txt"])
            assertArrayEquals(retainedResource, afterDex["fixture/nested/about.txt"])
        }
    }

    private fun assertDirectoryViews(jvm: ZipFile) {
        fun bytes(path: String) = jvm.getInputStream(jvm.getEntry(path)).use { it.readBytes() }
        val contents = linkedMapOf(
            "META-INF/MANIFEST.MF" to "Manifest-Version: 1.0\r\nBundle-ClassPath: .,classes/,missing\r\n\r\n".toByteArray(),
            // The first is directory-relative; the second really belongs to the outer root.
            "classes/fixture/android/AndroidWork.class" to bytes("fixture/android/AndroidWork.class"),
            "classes/fixture/android/RootOnly.class" to bytes("classes/fixture/android/RootOnly.class"),
        )
        val roots = androidCodeRoots(contents)
        assertEquals(listOf(".", "classes/"), roots.map { it.path })
        assertEquals(setOf("classes/fixture/android/RootOnly.class"), roots[0].classes.keys)
        assertEquals(setOf("fixture/android/AndroidWork.class"), roots[1].classes.keys)
        contents["META-INF/MANIFEST.MF"] = "Manifest-Version: 1.0\r\nBundle-ClassPath: classes/;missing\r\n\r\n".toByteArray()
        assertEquals(listOf("classes/"), androidCodeRoots(contents).map { it.path }, "Aliases expand; missing roots do not force '.'")
    }

}
