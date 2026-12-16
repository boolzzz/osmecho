package com.boolzzz.osmecho.ui

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.consumeWindowInsets
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import android.app.Activity
import androidx.activity.compose.BackHandler
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.TextButton
import androidx.compose.ui.platform.LocalContext
import androidx.compose.material3.MaterialTheme
import com.boolzzz.osmecho.ui.screens.ListeningScreen
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Book
import androidx.compose.material.icons.filled.Headphones
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.filled.VideoLibrary
import androidx.compose.material3.Icon
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import com.boolzzz.osmecho.data.repo.OsmechoRepository
import com.boolzzz.osmecho.player.PlayerController
import com.boolzzz.osmecho.ui.screens.LibraryScreen
import com.boolzzz.osmecho.ui.screens.PlayerScreen
import com.boolzzz.osmecho.ui.screens.SettingsScreen
import com.boolzzz.osmecho.ui.screens.VideoVocabScreen
import com.boolzzz.osmecho.ui.screens.VocabGroupsScreen

private enum class MainTab(val label: String, val icon: ImageVector) {
    LIBRARY("语料库", Icons.Default.VideoLibrary),
    VOCAB("词单", Icons.Default.Book),
    PLAYER("精听", Icons.Default.Headphones),
    SETTINGS("设置", Icons.Default.Settings)
}

@Composable
fun OsmechoNavApp(
    repository: OsmechoRepository,
    playerController: PlayerController,
    pendingSharedText: String?,
    onSharedTextConsumed: () -> Unit
) {
    val tabStates = androidx.compose.runtime.saveable.rememberSaveableStateHolder()
    var currentTab by rememberSaveable { mutableStateOf(MainTab.LIBRARY) }
    var inspecting by rememberSaveable { mutableStateOf<Long?>(null) }
    var immersive by rememberSaveable { mutableStateOf(false) }
    val playback by playerController.state.collectAsState()
    val listening by playerController.vocab.active.collectAsState()

    val activity = LocalContext.current as? Activity
    var confirmExit by rememberSaveable { mutableStateOf(false) }

    // Register before child screens so their handlers take precedence.
    BackHandler {
        if (currentTab == MainTab.LIBRARY) confirmExit = true
        else currentTab = MainTab.LIBRARY
    }
    if (confirmExit) {
        AlertDialog(
            onDismissRequest = { confirmExit = false },
            title = { Text("退出 Osmecho") },
            text = { Text("确定要退出 Osmecho 吗？如需后台锁屏精听，可直接按桌面键切至后台。") },
            dismissButton = { TextButton({ confirmExit = false }) { Text("取消") } },
            confirmButton = { TextButton({ activity?.finish() }) { Text("退出") } }
        )
    }

    LaunchedEffect(pendingSharedText) {
        if (!pendingSharedText.isNullOrBlank()) {
            confirmExit = false
            currentTab = MainTab.LIBRARY
            inspecting = null
            immersive = false
        }
    }
    fun navigateToVideo(id: Long, at: Long? = null) {
        inspecting = null
        immersive = false
        currentTab = MainTab.PLAYER
        if (at == null) playerController.openVideo(id) else playerController.jumpToVideoClip(id, at)
    }

    CompositionLocalProvider(LocalClip provides { id, at -> navigateToVideo(id, at) }) {
        val video = inspecting
        when {
            video != null -> {
                BackHandler { inspecting = null }
                VideoVocabScreen(video, repository, { inspecting = null }, { navigateToVideo(it) })
            }
            immersive && listening != null -> ListeningScreen(playerController, listening!!) { immersive = false }
            else -> Scaffold(bottomBar = {
                NavigationBar(containerColor = MaterialTheme.colorScheme.surface) {
                    MainTab.entries.forEach { tab ->
                        NavigationBarItem(selected = currentTab == tab,
                            onClick = { currentTab = tab },
                            icon = { Icon(tab.icon, null) }, label = { Text(tab.label) })
                    }
                }
            }) { padding ->
                Box(Modifier.fillMaxSize().padding(padding).consumeWindowInsets(padding)) {
                    tabStates.SaveableStateProvider(currentTab.name) {
                        when (currentTab) {
                            MainTab.LIBRARY -> LibraryScreen(repository, pendingSharedText, onSharedTextConsumed,
                                { inspecting = it }, { navigateToVideo(it) })
                            MainTab.VOCAB -> VocabGroupsScreen(repository, playerController) { immersive = true }
                            MainTab.PLAYER -> if (listening != null) {
                                ListeningScreen(playerController, listening!!, handleBack = false) { currentTab = MainTab.VOCAB }
                            } else PlayerScreen(playback.currentVideoId, repository, playerController) { inspecting = it }
                            MainTab.SETTINGS -> SettingsScreen(repository)
                        }
                    }
                }
            }
        }
    }
}

val LocalClip = staticCompositionLocalOf<(Long, Long) -> Unit> { error("Missing video navigation") }