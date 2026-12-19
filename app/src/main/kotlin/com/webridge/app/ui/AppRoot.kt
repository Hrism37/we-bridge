package com.webridge.app.ui

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.consumeWindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Home
import androidx.compose.material.icons.outlined.Settings
import androidx.compose.material.icons.outlined.Wallpaper
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.NavigationBarItemDefaults
import androidx.compose.material3.NavigationRail
import androidx.compose.material3.NavigationRailItem
import androidx.compose.material3.NavigationRailItemDefaults
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Snackbar
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.unit.dp

private val TabLabels = listOf("首页", "作品库", "设置")
private val TabIcons: List<ImageVector> = listOf(
    Icons.Outlined.Home,
    Icons.Outlined.Wallpaper,
    Icons.Outlined.Settings,
)

// 窗口宽度断点（dp）。
private const val CompactMaxWidthDp = 600
private const val ExpandedMinWidthDp = 840
private val ContentMaxWidth = 720.dp

@Composable
fun AppRoot(state: AppState, actions: Actions) {
    var tab by rememberSaveable { mutableIntStateOf(0) }
    val snackbar = remember { SnackbarHostState() }

    LaunchedEffect(state.toast) {
        state.toast?.let {
            snackbar.showSnackbar(it)
            actions.clearToast()
        }
    }

    // 开始下载后自动跳到作品库，少点一次。
    LaunchedEffect(state.wallpapers.any { it.stage == Stage.DOWNLOADING }) {
        if (state.wallpapers.any { it.stage == Stage.DOWNLOADING }) tab = 1
    }

    val snackbarHost: @Composable () -> Unit = {
        SnackbarHost(snackbar) { data ->
            Snackbar(
                snackbarData = data,
                containerColor = MaterialTheme.colorScheme.inverseSurface,
                contentColor = MaterialTheme.colorScheme.inverseOnSurface,
            )
        }
    }

    BoxWithConstraints(
        modifier = Modifier
            .fillMaxSize()
            .background(bridgeBackground()),
    ) {
        val compact = maxWidth < CompactMaxWidthDp.dp
        val expanded = maxWidth >= ExpandedMinWidthDp.dp
        val screenPadding = if (compact) 16.dp else 24.dp

        Box(
            modifier = Modifier
                .fillMaxSize()
                .windowInsetsPadding(WindowInsets.safeDrawing),
        ) {
            CompositionLocalProvider(LocalScreenPadding provides screenPadding) {
                if (compact) {
                    Scaffold(
                        containerColor = Color.Transparent,
                        contentWindowInsets = WindowInsets(0, 0, 0, 0),
                        snackbarHost = snackbarHost,
                        bottomBar = {
                            AppNavigationBar(tab = tab, onSelect = { tab = it })
                        },
                    ) { inner ->
                        ScreenHost(
                            tab = tab,
                            state = state,
                            actions = actions,
                            limitWidth = false,
                            modifier = Modifier
                                .padding(inner)
                                .consumeWindowInsets(inner),
                        )
                    }
                } else {
                    Row(modifier = Modifier.fillMaxSize()) {
                        AppNavigationRail(tab = tab, onSelect = { tab = it })
                        Scaffold(
                            modifier = Modifier.weight(1f).fillMaxSize(),
                            containerColor = Color.Transparent,
                            contentWindowInsets = WindowInsets(0, 0, 0, 0),
                            snackbarHost = snackbarHost,
                        ) { inner ->
                            ScreenHost(
                                tab = tab,
                                state = state,
                                actions = actions,
                                limitWidth = expanded,
                                modifier = Modifier
                                    .padding(inner)
                                    .consumeWindowInsets(inner),
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun ScreenHost(
    tab: Int,
    state: AppState,
    actions: Actions,
    limitWidth: Boolean,
    modifier: Modifier = Modifier,
) {
    Box(modifier = modifier.fillMaxSize(), contentAlignment = Alignment.TopCenter) {
        val widthModifier = if (limitWidth) Modifier.widthIn(max = ContentMaxWidth) else Modifier
        AnimatedContent(
            targetState = tab,
            modifier = widthModifier.fillMaxSize(),
            transitionSpec = {
                val dir = if (targetState > initialState) 1 else -1
                (slideInHorizontally(tween(220)) { it / 12 * dir } + fadeIn(tween(200))) togetherWith
                    (slideOutHorizontally(tween(160)) { -it / 12 * dir } + fadeOut(tween(120)))
            },
            label = "tab",
        ) { index ->
            when (index) {
                0 -> HomeScreen(state, actions)
                1 -> LibraryScreen(state, actions)
                else -> SettingsScreen(state, actions)
            }
        }
    }
}

@Composable
private fun AppNavigationBar(tab: Int, onSelect: (Int) -> Unit) {
    NavigationBar(
        containerColor = MaterialTheme.colorScheme.surface,
        tonalElevation = 0.dp,
    ) {
        TabLabels.forEachIndexed { i, label ->
            NavigationBarItem(
                selected = tab == i,
                onClick = { onSelect(i) },
                icon = { Icon(TabIcons[i], contentDescription = null) },
                label = { Text(label, style = MaterialTheme.typography.labelSmall) },
                colors = NavigationBarItemDefaults.colors(
                    selectedIconColor = MaterialTheme.colorScheme.onPrimaryContainer,
                    selectedTextColor = MaterialTheme.colorScheme.onSurface,
                    indicatorColor = MaterialTheme.colorScheme.primaryContainer,
                    unselectedIconColor = MaterialTheme.colorScheme.onSurfaceVariant,
                    unselectedTextColor = MaterialTheme.colorScheme.onSurfaceVariant,
                ),
            )
        }
    }
}

@Composable
private fun AppNavigationRail(tab: Int, onSelect: (Int) -> Unit) {
    NavigationRail(
        containerColor = MaterialTheme.colorScheme.surface,
    ) {
        TabLabels.forEachIndexed { i, label ->
            NavigationRailItem(
                selected = tab == i,
                onClick = { onSelect(i) },
                icon = { Icon(TabIcons[i], contentDescription = null) },
                label = { Text(label, style = MaterialTheme.typography.labelSmall) },
                colors = NavigationRailItemDefaults.colors(
                    selectedIconColor = MaterialTheme.colorScheme.onPrimaryContainer,
                    selectedTextColor = MaterialTheme.colorScheme.onSurface,
                    indicatorColor = MaterialTheme.colorScheme.primaryContainer,
                    unselectedIconColor = MaterialTheme.colorScheme.onSurfaceVariant,
                    unselectedTextColor = MaterialTheme.colorScheme.onSurfaceVariant,
                ),
            )
        }
    }
}
