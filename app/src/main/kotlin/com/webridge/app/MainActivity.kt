package com.webridge.app

import android.content.Intent
import android.graphics.Color as AndroidColor
import android.os.Build
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.viewModels
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.webridge.app.ui.AppRoot
import com.webridge.app.ui.BridgeTheme

class MainActivity : ComponentActivity() {

    private val pendingLink = mutableStateOf<String?>(null)
    private val vm: AppViewModel by viewModels()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge(
            statusBarStyle = SystemBarStyle.light(AndroidColor.TRANSPARENT, AndroidColor.BLACK),
            navigationBarStyle = SystemBarStyle.light(AndroidColor.TRANSPARENT, AndroidColor.BLACK),
        )
        handleIntent(intent)

        setContent {
            BridgeTheme {
                val state by vm.state.collectAsStateWithLifecycle()
                val link by pendingLink

                LaunchedEffect(link) {
                    link?.let {
                        vm.addByLink(it)
                        pendingLink.value = null
                    }
                }

                AppRoot(state = state, actions = vm)
            }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        handleIntent(intent)
    }

    override fun onResume() {
        super.onResume()
        vm.refreshStorage()
    }

    /** 从 Steam、浏览器、Steam App 直接分享作品链接进来。 */
    private fun handleIntent(intent: Intent?) {
        when (intent?.action) {
            Intent.ACTION_SEND -> {
                val text = intent.getStringExtra(Intent.EXTRA_TEXT).orEmpty()
                if (text.isNotBlank()) pendingLink.value = text
            }
            Intent.ACTION_VIEW -> {
                val text = intent.dataString.orEmpty()
                if (text.isNotBlank()) pendingLink.value = text
            }
        }
    }

    @Suppress("unused")
    private fun isModern() = Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU
}
