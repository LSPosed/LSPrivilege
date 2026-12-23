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
            dependencies {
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
                fun platform(): Int = android.os.Build.VERSION.SDK_INT
                external fun nativeMarker(): Int
            }
            class Helper
        """)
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
                    assertFalse(entries.any { it.name.startsWith("libs/") }, "This bounded fixture does not qualify embedded library code")
                    assertTrue(entries.any { it.name.startsWith("res/") })
                    assertTrue(entries.any { it.name == "assets/qualification.txt" })
                    assertTrue(entries.any { it.name == "proguard.txt" })
                    entries.forEach { entry ->
                        val bytes = aar.getInputStream(entry).use { it.readBytes() }
                        val preserved = dex.getEntry(entry.name)
                        assertNotNull(preserved, entry.name)
                        assertArrayEquals(bytes, dex.getInputStream(preserved).use { it.readBytes() }, entry.name)
                    }
                    val native = entries.single { it.name == "jni/arm64-v8a/libqualification.so" }
                    assertArrayEquals(byteArrayOf(0x7f, 0x45, 0x4c, 0x46), aar.getInputStream(native).use { it.readNBytes(4) })
                }
            }
        }
    }
}
