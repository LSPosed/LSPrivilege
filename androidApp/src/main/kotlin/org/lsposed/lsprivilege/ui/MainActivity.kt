package org.lsposed.lsprivilege.ui

import org.lsposed.lsprivilege.plugin.ui.*

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.viewModels
import androidx.core.splashscreen.SplashScreen.Companion.installSplashScreen
import androidx.lifecycle.lifecycleScope
import kotlinx.coroutines.launch
import org.lsposed.lsprivilege.LSPrivilegeApp
import org.lsposed.lsprivilege.logging.runtime.Log4jRuntime
import org.lsposed.lsprivilege.ui.viewmodel.MainScreenViewModel

/** Android lifecycle entry; all portable Compose ownership lives in [LSPrivilegeAppRoot]. */
class MainActivity : ComponentActivity() {

    private var contentReady = false
    private val mainActivityViewModel by viewModels<MainScreenViewModel> {
        (application as LSPrivilegeApp).container.viewModelFactory
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        val splashScreen = installSplashScreen()
        super.onCreate(savedInstanceState)
        /* 图标动画已移除（2026-10-19）：只等首帧内容，不再固定停留 500ms。 */
        splashScreen.setKeepOnScreenCondition { !contentReady }

        val applicationRoot = application as LSPrivilegeApp
        lifecycleScope.launch {
            try {
                applicationRoot.container.initialize()
                if (isFinishing) return@launch
                setContent {
                    LSPrivilegeAppRoot(
                        uiCompositionOwner = applicationRoot,
                        appBuildInfo = applicationRoot.buildInfo,
                        viewModel = mainActivityViewModel,
                        onContentReady = { contentReady = true },
                    )
                }
            } catch (problem: Throwable) {
                Log4jRuntime.getLogger("lsprivilege.ui.startup")
                    .error("application initialization failed", problem)
                contentReady = true
                finish()
            }
        }
    }
}
