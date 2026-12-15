package com.boolzzz.osmecho.ui

import androidx.compose.foundation.layout.Box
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
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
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
    var currentTab by remember { mutableStateOf(MainTab.LIBRARY) }
    var activePlayerVideoId by remember { mutableStateOf<Long?>(null) }
    var inspectingVocabVideoId by remember { mutableStateOf<Long?>(null) }

    // If user shares a link into Osmecho, jump to Library tab so the import dialog opens immediately
    if (!pendingSharedText.isNullOrBlank() && currentTab != MainTab.LIBRARY) {
        currentTab = MainTab.LIBRARY
        inspectingVocabVideoId = null
    }

    if (inspectingVocabVideoId != null) {
        VideoVocabScreen(
            videoId = inspectingVocabVideoId!!,
            repository = repository,
            onBack = { inspectingVocabVideoId = null },
            onStartListening = { vid ->
                inspectingVocabVideoId = null
                activePlayerVideoId = vid
                currentTab = MainTab.PLAYER
            }
        )
        return
    }

    Scaffold(
        bottomBar = {
            NavigationBar {
                MainTab.entries.forEach { tab ->
                    NavigationBarItem(
                        selected = currentTab == tab,
                        onClick = { currentTab = tab },
                        icon = { Icon(tab.icon, contentDescription = tab.label) },
                        label = { Text(tab.label) }
                    )
                }
            }
        }
    ) { padding ->
        Box(
            modifier = Modifier
                .fillMaxSize()
                .padding(padding)
        ) {
            when (currentTab) {
                MainTab.LIBRARY -> LibraryScreen(
                    repository = repository,
                    pendingSharedText = pendingSharedText,
                    onSharedTextConsumed = onSharedTextConsumed,
                    onOpenVocab = { vid -> inspectingVocabVideoId = vid },
                    onOpenPlayer = { vid ->
                        activePlayerVideoId = vid
                        currentTab = MainTab.PLAYER
                    }
                )
                MainTab.VOCAB -> VocabGroupsScreen(repository = repository)
                MainTab.PLAYER -> PlayerScreen(
                    videoId = activePlayerVideoId,
                    repository = repository,
                    playerController = playerController,
                    onOpenVideoVocab = { vid -> inspectingVocabVideoId = vid }
                )
                MainTab.SETTINGS -> SettingsScreen(repository = repository)
            }
        }
    }
}
