package org.lsposed.lsprivilege.data

import android.app.Application
import androidx.core.content.edit
import kotlinx.coroutines.runBlocking
import org.lsposed.lsprivilege.domain.model.CpuPair
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import java.nio.file.Files

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class Legacy419ExperimentalProfileTest {
    private val context: Application = RuntimeEnvironment.getApplication()
    private val release = "4.19.157-perf+"
    private val pair = CpuPair(primary = 0, consumer = 1)

    @Test
    fun `experimental 4_19 profile imports cleanly`() = runBlocking {
        val root = Files.createTempDirectory("legacy419-profile").toFile()
        try {
            val text = AssetConfigLoader(context)
                .load("kernel_profiles/experimental/4.19.157-perf+.conf")
            val store = UserProfileStore(
                directory = root.resolve("user_profiles"),
                assetLoader = AssetConfigLoader(context),
            )
            store.save("4.19.157-perf+.conf", text)
            val controller = AndroidProfileConfigController(
                context = context,
                filesDir = root,
                userProfiles = store,
                preferences = context.getSharedPreferences("legacy419-profile", 0)
                    .also { it.edit().clear().commit() },
            )
            controller.selectUserProfile("4.19.157-perf+.conf", release, pair)
            val config = controller.load(release, pair)
            assertTrue("profile did not resolve", config.hasProfile)
            assertEquals("4.19.157-perf+", config.release)
            assertEquals("multicast_waiter", config.route)
            assertEquals("invalid fields ${config.invalidPaths}", emptySet<String>(), config.invalidPaths)
        } finally {
            root.deleteRecursively()
        }
    }
}
