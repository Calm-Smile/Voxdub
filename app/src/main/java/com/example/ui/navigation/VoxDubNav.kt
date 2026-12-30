package com.example.ui.navigation

import android.content.Intent
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.PlayCircle
import androidx.compose.material.icons.outlined.RecordVoiceOver
import androidx.compose.material.icons.outlined.Settings
import androidx.compose.material.icons.outlined.VideoLibrary
import androidx.compose.material.icons.rounded.PlayCircle
import androidx.compose.material.icons.rounded.RecordVoiceOver
import androidx.compose.material.icons.rounded.Settings
import androidx.compose.material.icons.rounded.VideoLibrary
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.NavigationBarItemDefaults
import androidx.compose.material3.NavigationRail
import androidx.compose.material3.NavigationRailItem
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import androidx.navigation.NavGraph.Companion.findStartDestination
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.currentBackStackEntryAsState
import androidx.navigation.compose.rememberNavController
import com.example.ui.VoxDubUiState
import com.example.ui.VoxDubViewModel
import com.example.ui.screens.LibraryScreen
import com.example.ui.screens.PlayerScreen
import com.example.ui.screens.SettingsScreen
import com.example.ui.screens.VoicesScreen

enum class VoxDubRoute(
    val route: String,
    val label: String,
    val activeIcon: ImageVector,
    val inactiveIcon: ImageVector,
) {
    Library("library", "Library", Icons.Rounded.VideoLibrary, Icons.Outlined.VideoLibrary),
    Player("player", "Player", Icons.Rounded.PlayCircle, Icons.Outlined.PlayCircle),
    Voices("voices", "Voices", Icons.Rounded.RecordVoiceOver, Icons.Outlined.RecordVoiceOver),
    Settings("settings", "Settings", Icons.Rounded.Settings, Icons.Outlined.Settings);

    companion object {
        val items: List<VoxDubRoute>
            get() = entries
    }
}

@Composable
fun VoxDubApp(
    state: VoxDubUiState,
    viewModel: VoxDubViewModel,
) {
    val context = LocalContext.current
    val strings = com.example.ui.i18n.LocalAppStrings.current
    val navController = rememberNavController()
    val backStackEntry by navController.currentBackStackEntryAsState()
    val currentRoute = backStackEntry?.destination?.route ?: VoxDubRoute.Library.route
    var pendingSubtitleProjectId by remember { mutableStateOf<Long?>(null) }
    var pendingExportProjectId by remember { mutableStateOf<Long?>(null) }
    var isFullscreen by remember { mutableStateOf(false) }

    LaunchedEffect(currentRoute) {
        if (currentRoute != VoxDubRoute.Player.route && isFullscreen) {
            isFullscreen = false
        }
    }

    val labelFor: (VoxDubRoute) -> String = { dest ->
        when (dest) {
            VoxDubRoute.Library -> strings.navLibrary
            VoxDubRoute.Player -> strings.navPlayer
            VoxDubRoute.Voices -> strings.navVoices
            VoxDubRoute.Settings -> strings.navSettings
        }
    }

    // Zero-permission SAF OpenDocument pickers for videos and subtitles
    val videoPicker = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocument()
    ) { uri ->
        if (uri != null) {
            runCatching {
                context.contentResolver.takePersistableUriPermission(
                    uri,
                    Intent.FLAG_GRANT_READ_URI_PERMISSION,
                )
            }
            viewModel.importVideo(uri) {
                navController.navigate(VoxDubRoute.Player.route) {
                    launchSingleTop = true
                }
            }
        }
    }

    val subtitlePicker = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocument()
    ) { uri ->
        val projectId = pendingSubtitleProjectId ?: state.activeProject?.id
        if (uri != null && projectId != null) {
            runCatching {
                context.contentResolver.takePersistableUriPermission(
                    uri,
                    Intent.FLAG_GRANT_READ_URI_PERMISSION,
                )
            }
            viewModel.attachSubtitle(projectId, uri)
        }
        pendingSubtitleProjectId = null
    }

    val exportSubtitleLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.CreateDocument("application/x-subrip")
    ) { uri ->
        val projectId = pendingExportProjectId ?: state.activeProject?.id
        if (uri != null && projectId != null) {
            viewModel.exportSubtitles(projectId, uri)
        }
        pendingExportProjectId = null
    }

    val navigateTab: (VoxDubRoute) -> Unit = { dest ->
        navController.navigate(dest.route) {
            popUpTo(navController.graph.findStartDestination().id) { saveState = true }
            launchSingleTop = true
            restoreState = true
        }
    }

    if (currentRoute != VoxDubRoute.Library.route && !isFullscreen) {
        BackHandler { navigateTab(VoxDubRoute.Library) }
    }

    val activeFullscreen = isFullscreen && currentRoute == VoxDubRoute.Player.route

    BoxWithConstraints(modifier = Modifier.fillMaxSize()) {
        val useRail = maxWidth >= 600.dp && !activeFullscreen

        Scaffold(
            contentWindowInsets = if (activeFullscreen) WindowInsets(0) else WindowInsets.safeDrawing,
            containerColor = MaterialTheme.colorScheme.background,
            bottomBar = {
                if (!useRail && !activeFullscreen) {
                    NavigationBar(
                        containerColor = MaterialTheme.colorScheme.surface,
                        tonalElevation = 3.dp,
                    ) {
                        VoxDubRoute.items.forEach { dest ->
                            val selected = currentRoute == dest.route
                            val tabLabel = labelFor(dest)
                            NavigationBarItem(
                                selected = selected,
                                onClick = { navigateTab(dest) },
                                modifier = Modifier.testTag("nav_${dest.route}"),
                                icon = {
                                    Icon(
                                        imageVector = if (selected) dest.activeIcon else dest.inactiveIcon,
                                        contentDescription = tabLabel,
                                    )
                                },
                                label = { Text(tabLabel, style = MaterialTheme.typography.labelMedium) },
                                colors = NavigationBarItemDefaults.colors(
                                    selectedIconColor = MaterialTheme.colorScheme.primary,
                                    selectedTextColor = MaterialTheme.colorScheme.primary,
                                    indicatorColor = MaterialTheme.colorScheme.primaryContainer,
                                ),
                            )
                        }
                    }
                }
            },
        ) { innerPadding ->
            Row(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(innerPadding)
            ) {
                if (useRail) {
                    NavigationRail(containerColor = MaterialTheme.colorScheme.surface) {
                        VoxDubRoute.items.forEach { dest ->
                            val selected = currentRoute == dest.route
                            val tabLabel = labelFor(dest)
                            NavigationRailItem(
                                selected = selected,
                                onClick = { navigateTab(dest) },
                                modifier = Modifier.testTag("rail_${dest.route}"),
                                icon = {
                                    Icon(
                                        imageVector = if (selected) dest.activeIcon else dest.inactiveIcon,
                                        contentDescription = tabLabel,
                                    )
                                },
                                label = { Text(tabLabel) },
                            )
                        }
                    }
                }

                Box(modifier = Modifier.weight(1f).fillMaxSize()) {
                    NavHost(
                        navController = navController,
                        startDestination = VoxDubRoute.Library.route,
                    ) {
                        composable(VoxDubRoute.Library.route) {
                            LibraryScreen(
                                state = state,
                                onImportVideo = { videoPicker.launch(arrayOf("video/*")) },
                                onAttachSubtitle = { id ->
                                    pendingSubtitleProjectId = id
                                    subtitlePicker.launch(arrayOf("*/*"))
                                },
                                onOpenProject = { id ->
                                    viewModel.selectProject(id)
                                    navigateTab(VoxDubRoute.Player)
                                },
                                onDeleteProject = viewModel::deleteProject,
                                onLoadArabicDemo = {
                                    viewModel.loadArabicDemoScript {
                                        navigateTab(VoxDubRoute.Player)
                                    }
                                },
                                onSearchChange = viewModel::setSearchQuery,
                                onDismissBanner = viewModel::clearBanner,
                                onToggleUiLanguage = {
                                    viewModel.updateSettings { s ->
                                        s.copy(appLanguage = if (s.appLanguage == "ar") "en" else "ar")
                                    }
                                },
                            )
                        }
                        composable(VoxDubRoute.Player.route) {
                            PlayerScreen(
                                state = state,
                                onImportVideo = { videoPicker.launch(arrayOf("video/*")) },
                                onAttachSubtitle = { id ->
                                    pendingSubtitleProjectId = id
                                    subtitlePicker.launch(arrayOf("*/*"))
                                },
                                onExportSubtitle = { project ->
                                    pendingExportProjectId = project.id
                                    val suggested = com.example.engine.subtitle.SubtitleExporter.suggestedFileName(project.title)
                                    exportSubtitleLauncher.launch(suggested)
                                },
                                onLoadArabicDemo = {
                                    viewModel.loadArabicDemoScript()
                                },
                                onModeChange = viewModel::setPlaybackMode,
                                onPositionTick = viewModel::onVideoPositionTick,
                                onPersistPosition = viewModel::persistPosition,
                                onSeekPerformed = viewModel::onSeekPerformed,
                                onPaused = viewModel::onPaused,
                                onToggleOverlay = {
                                    viewModel.updateSettings { s -> s.copy(showSubtitlesOverlay = !s.showSubtitlesOverlay) }
                                },
                                onToggleOcr = viewModel::toggleOcrActive,
                                onOcrBitmap = viewModel::processOcrBitmap,
                                onScanFullVideo = viewModel::scanWholeVideoSubtitles,
                                onCancelFullVideoScan = viewModel::cancelFullVideoScan,
                                onCropBandChange = { top, bottom ->
                                    viewModel.updateSettings { s ->
                                        s.copy(ocrCropTopFraction = top, ocrCropBottomFraction = bottom)
                                    }
                                },
                                onOcrScriptChange = { script ->
                                    viewModel.updateSettings { s -> s.copy(ocrScript = script) }
                                },
                                onSelectPair = { src, tgt ->
                                    viewModel.updateSettings { s ->
                                        s.copy(translateSourceLang = src, translateTargetLang = tgt)
                                    }
                                },
                                onStripAndConvertAudio = viewModel::stripAndConvertVideoAudio,
                                onCancelStripAudio = viewModel::cancelStripAudio,
                                onSetSubtitleOffset = viewModel::setSubtitleOffset,
                                onStartVoiceTranslate = viewModel::startVoiceTranslation,
                                onStopVoiceTranslate = viewModel::stopVoiceTranslation,
                                onAnalyzePitch = viewModel::analyzeActiveProjectPitch,
                                isFullscreen = activeFullscreen,
                                onFullscreenChange = { isFullscreen = it },
                                onUpdateSettings = viewModel::updateSettings,
                            )
                        }
                        composable(VoxDubRoute.Voices.route) {
                            VoicesScreen(
                                state = state,
                                onUpdateSpeaker = viewModel::updateSpeaker,
                                onApplyPreset = viewModel::applyTonePreset,
                                onPreviewSpeaker = viewModel::previewSpeaker,
                                onPreviewText = viewModel::previewText,
                                onRefreshVoices = viewModel::refreshVoices,
                                onAutoAssignDistinctVoices = viewModel::autoAssignDistinctVoices,
                                onSwitchEngine = viewModel::switchTtsEngine,
                                onToggleOfflineOnly = {
                                    viewModel.updateSettings { s -> s.copy(offlineVoicesOnly = !s.offlineVoicesOnly) }
                                },
                            )
                        }
                        composable(VoxDubRoute.Settings.route) {
                            SettingsScreen(
                                state = state,
                                onUpdateSettings = viewModel::updateSettings,
                                onDownloadLanguagePack = viewModel::downloadLanguagePack,
                            )
                        }
                    }
                }
            }
        }
    }
}
