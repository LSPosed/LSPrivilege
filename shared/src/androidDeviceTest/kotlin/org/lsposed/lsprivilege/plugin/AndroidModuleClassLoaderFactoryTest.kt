package org.lsposed.lsprivilege.plugin

import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import org.lsposed.lsprivilege.plugin.api.PluginContext
import org.lsposed.lsprivilege.plugin.api.PluginIdentity
import org.lsposed.lsprivilege.plugin.api.PluginReleaseIdentity
import org.lsposed.lsprivilege.plugin.host.AndroidModuleClassLoaderFactory
import org.lsposed.lsprivilege.plugin.host.ModuleCodeSource
import org.lsposed.lsprivilege.plugin.host.RuntimeModuleId
import java.nio.file.Path
import java.lang.reflect.Proxy
import java.util.Collections
import org.apache.logging.log4j.Logger
import org.apache.logging.log4j.core.LogEvent
import org.apache.logging.log4j.core.appender.AbstractAppender
import org.lsposed.lsprivilege.logging.runtime.Log4jRuntime
import java.util.concurrent.TimeUnit
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotSame
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class AndroidModuleClassLoaderFactoryTest {
    @Test
    fun loadsClassFromTestApkWithAnIndependentDexClassLoader() {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val testApk = Path.of(instrumentation.context.applicationInfo.sourceDir)
        val optimizedDirectory = instrumentation.targetContext.cacheDir.resolve("h2-dex").toPath()
        val loader = AndroidModuleClassLoaderFactory(optimizedDirectory).open(
            source = ModuleCodeSource(RuntimeModuleId(
                PluginIdentity(
                    PluginReleaseIdentity("dev.fixture.author", "dev.lsprivilege.android.fixture", "h2-avd", 1L, "a".repeat(64))),
                "main",
            ), listOf(testApk)),
            dependencies = emptyList(),
            platformLoader = requireNotNull(PluginContext::class.java.classLoader),
        )

        loader.use {
            val loaded = it.classLoader.loadClass(DexFixture::class.java.name)
            assertNotSame(DexFixture::class.java, loaded)
            assertSame(Logger::class.java, it.classLoader.loadClass(Logger::class.java.name))
            val instance = loaded.getDeclaredConstructor().newInstance()
            assertEquals("avd", loaded.getMethod("value").invoke(instance))
        }
    }

    @Test
    fun isolatedPluginModuleLoggerUsesSharedApiAndConfiguredAppenderOnce() {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val testApk = Path.of(instrumentation.context.applicationInfo.sourceDir)
        val optimizedDirectory = instrumentation.targetContext.cacheDir.resolve("h2-logger-dex").toPath()
        val loader = AndroidModuleClassLoaderFactory(optimizedDirectory).open(
            source = ModuleCodeSource(RuntimeModuleId(
                PluginIdentity(
                    PluginReleaseIdentity("dev.fixture.author", "dev.lsprivilege.android.fixture", "logger-avd", 1L, "a".repeat(64))),
                "main",
            ), listOf(testApk)),
            dependencies = emptyList(),
            platformLoader = requireNotNull(PluginContext::class.java.classLoader),
        )
        val events = Collections.synchronizedList(mutableListOf<LogEvent>())
        val appender = CapturingAppender(events)
        var stopped = false
        try {
            Log4jRuntime.start(listOf(appender))
            val pluginContext = Proxy.newProxyInstance(
                org.lsposed.lsprivilege.plugin.api.PluginModule::class.java.classLoader,
                arrayOf(org.lsposed.lsprivilege.plugin.api.PluginModule::class.java),
            ) { _, method, arguments ->
                when (method.name) {
                    "logger" -> Log4jRuntime.getLogger(arguments?.single() as String)
                    else -> error("unexpected PluginContext call ${method.name}")
                }
            } as org.lsposed.lsprivilege.plugin.api.PluginModule
            loader.use {
                val fixture = it.classLoader.loadClass(DexPluginLoggerFixture::class.java.name)
                assertNotSame(DexPluginLoggerFixture::class.java, fixture)
                assertSame(Logger::class.java, it.classLoader.loadClass(Logger::class.java.name))
                fixture.getDeclaredConstructor().newInstance().let { instance ->
                    fixture.getMethod("emit", org.lsposed.lsprivilege.plugin.api.PluginModule::class.java).invoke(instance, pluginContext)
                }
            }
            stopped = Log4jRuntime.stop(3, TimeUnit.SECONDS)
            assertTrue(stopped)
            assertEquals(1, events.count { it.message.formattedMessage == "ANDROID_PLUGIN_CONTEXT_LOGGER" })
        } finally {
            if (!stopped) Log4jRuntime.stop(3, TimeUnit.SECONDS)
            loader.close()
        }
    }
}

class DexFixture {
    fun value(): String = "avd"
}

class DexPluginLoggerFixture {
    fun emit(context: org.lsposed.lsprivilege.plugin.api.PluginModule) {
        context.logger("dev.lsprivilege.android.fixture").info("ANDROID_PLUGIN_CONTEXT_LOGGER")
    }
}

private class CapturingAppender(
    private val events: MutableList<LogEvent>,
) : AbstractAppender("android-isolated-plugin-capture", null, null, true, emptyArray()) {
    override fun append(event: LogEvent) {
        events += event.toImmutable()
    }
}
