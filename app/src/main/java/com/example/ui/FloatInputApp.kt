package com.example.ui

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.provider.Settings
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.ime
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.EditNote
import androidx.compose.material.icons.filled.History
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.outlined.EditNote
import androidx.compose.material.icons.outlined.History
import androidx.compose.material.icons.outlined.Settings
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.NavigationRail
import androidx.compose.material3.NavigationRailItem
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Snackbar
import androidx.compose.material3.SnackbarDuration
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.example.R
import com.example.domain.AppTab
import com.example.ui.components.FloatingInputPad
import com.example.ui.screens.HistoryScreen
import com.example.ui.screens.SettingsScreen
import com.example.ui.screens.WorkspaceScreen

@Composable
fun FloatInputApp(
    viewModel: FloatInputViewModel
) {
    val uiState by viewModel.uiState.collectAsStateWithLifecycle()
    val systemOverlayStatus by viewModel.systemOverlayStatus.collectAsStateWithLifecycle()
    val preferences by viewModel.preferences.collectAsStateWithLifecycle()
    val allHistory by viewModel.allHistory.collectAsStateWithLifecycle()
    val filteredHistory by viewModel.filteredHistory.collectAsStateWithLifecycle()

    val snackbarHostState = remember { SnackbarHostState() }
    val context = LocalContext.current
    val density = LocalDensity.current
    val isImeVisible = WindowInsets.ime.getBottom(density) > 0

    // Sync keyboard appearance with floating input space
    LaunchedEffect(isImeVisible) {
        viewModel.onKeyboardVisibilityChanged(isImeVisible)
    }

    // Collect one-off feedback and share events
    LaunchedEffect(viewModel) {
        viewModel.events.collect { event ->
            when (event) {
                is UiEvent.ShowFeedback -> {
                    snackbarHostState.currentSnackbarData?.dismiss()
                    snackbarHostState.showSnackbar(
                        message = event.message,
                        duration = SnackbarDuration.Short
                    )
                }
                is UiEvent.ShareText -> {
                    val shareIntent = Intent(Intent.ACTION_SEND).apply {
                        type = "text/plain"
                        putExtra(Intent.EXTRA_TEXT, event.text)
                    }
                    context.startActivity(
                        Intent.createChooser(shareIntent, context.getString(R.string.floating_share_action))
                    )
                }
            }
        }
    }

    // Back handling for floating pad and non-home tabs
    BackHandler(enabled = uiState.isFloatingPadOpen || uiState.activeTab != AppTab.WORKSPACE) {
        when {
            uiState.isFloatingPadOpen -> viewModel.closeFloatingPad()
            uiState.activeTab != AppTab.WORKSPACE -> viewModel.selectTab(AppTab.WORKSPACE)
        }
    }

    BoxWithConstraints(modifier = Modifier.fillMaxSize()) {
        val useNavigationRail = maxWidth >= 600.dp

        Row(modifier = Modifier.fillMaxSize()) {
            if (useNavigationRail) {
                NavigationRail(
                    modifier = Modifier
                        .fillMaxHeight()
                        .statusBarsPadding()
                ) {
                    AppTab.entries.forEach { tab ->
                        val selected = uiState.activeTab == tab
                        NavigationRailItem(
                            selected = selected,
                            onClick = { viewModel.selectTab(tab) },
                            icon = {
                                Icon(
                                    imageVector = tabIcon(tab, selected),
                                    contentDescription = tabLabel(tab)
                                )
                            },
                            label = { Text(text = tabLabel(tab)) },
                            modifier = Modifier.testTag("nav_rail_${tab.name.lowercase()}")
                        )
                    }
                }
            }

            Scaffold(
                modifier = Modifier.weight(1f),
                containerColor = MaterialTheme.colorScheme.background,
                contentWindowInsets = WindowInsets(0, 0, 0, 0),
                snackbarHost = {
                    SnackbarHost(
                        hostState = snackbarHostState,
                        modifier = Modifier
                            .imePadding()
                            .padding(bottom = if (uiState.isFloatingPadOpen && uiState.activeTab == AppTab.WORKSPACE) 8.dp else 0.dp)
                    ) { data ->
                        Snackbar(
                            snackbarData = data,
                            containerColor = MaterialTheme.colorScheme.inverseSurface,
                            contentColor = MaterialTheme.colorScheme.inverseOnSurface,
                            shape = MaterialTheme.shapes.medium
                        )
                    }
                },
                bottomBar = {
                    if (!useNavigationRail && !isImeVisible) {
                        NavigationBar(
                            windowInsets = WindowInsets.navigationBars
                        ) {
                            AppTab.entries.forEach { tab ->
                                val selected = uiState.activeTab == tab
                                NavigationBarItem(
                                    selected = selected,
                                    onClick = { viewModel.selectTab(tab) },
                                    icon = {
                                        Icon(
                                            imageVector = tabIcon(tab, selected),
                                            contentDescription = tabLabel(tab)
                                        )
                                    },
                                    label = { Text(text = tabLabel(tab)) },
                                    modifier = Modifier.testTag("nav_bar_${tab.name.lowercase()}")
                                )
                            }
                        }
                    }
                }
            ) { innerPadding ->
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .padding(innerPadding)
                        .statusBarsPadding()
                ) {
                    when (uiState.activeTab) {
                        AppTab.WORKSPACE -> {
                            WorkspaceScreen(
                                uiState = uiState,
                                systemOverlayStatus = systemOverlayStatus,
                                systemOverlayEnabled = preferences.systemOverlayEnabled,
                                recentHistory = allHistory,
                                isKeyboardVisible = isImeVisible,
                                onOpenFloatingPad = { viewModel.openFloatingPad(requestFocus = true) },
                                onRequestOverlayPermission = { openOverlayPermissionSettings(context) },
                                onOpenAccessibilitySettings = { openAccessibilitySettings(context) },
                                onToggleSystemOverlayEnabled = viewModel::setSystemOverlayEnabled,
                                onPreviewSystemOverlay = viewModel::requestSystemOverlayPreview,
                                onHideSystemOverlay = viewModel::hideSystemOverlay,
                                onLoadHistoryItem = viewModel::loadFromHistoryIntoDraft,
                                onCopyHistoryItem = { item ->
                                    viewModel.copyTextToClipboard(item.content)
                                },
                                onOpenAllHistory = { viewModel.selectTab(AppTab.HISTORY) },
                                modifier = Modifier.fillMaxSize()
                            )

                            FloatingInputPad(
                                visible = uiState.isFloatingPadOpen,
                                draft = uiState.floatingDraft,
                                detectedTargetLabel = null,
                                padSize = preferences.padSize,
                                recentHistory = allHistory,
                                focusTrigger = uiState.focusFloatingPadTrigger,
                                onDraftChange = viewModel::updateFloatingDraft,
                                onSendClick = viewModel::sendCurrentDraft,
                                onClearClick = viewModel::clearFloatingDraft,
                                onPasteClick = viewModel::pasteFromClipboardIntoDraft,
                                onShareClick = viewModel::shareCurrentDraft,
                                onCycleSizeClick = viewModel::cyclePadSize,
                                onDismissClick = viewModel::closeFloatingPad,
                                onPickHistoryItem = viewModel::loadFromHistoryIntoDraft,
                                modifier = Modifier
                                    .align(Alignment.BottomCenter)
                                    .imePadding()
                            )
                        }

                        AppTab.HISTORY -> {
                            HistoryScreen(
                                items = filteredHistory,
                                totalCount = allHistory.size,
                                searchQuery = uiState.historySearchQuery,
                                selectedFilter = uiState.historyFilter,
                                onSearchQueryChange = viewModel::updateHistorySearchQuery,
                                onFilterChange = viewModel::updateHistoryFilter,
                                onLoadIntoDraft = viewModel::loadFromHistoryIntoDraft,
                                onResendItem = viewModel::resendFromHistory,
                                onCopyItem = { item ->
                                    viewModel.copyTextToClipboard(item.content)
                                },
                                onTogglePin = viewModel::togglePin,
                                onDeleteItem = viewModel::deleteHistoryItem,
                                onClearUnpinned = viewModel::clearUnpinnedHistory,
                                modifier = Modifier.fillMaxSize()
                            )
                        }

                        AppTab.SETTINGS -> {
                            SettingsScreen(
                                preferences = preferences,
                                historyCount = allHistory.size,
                                onSystemOverlayEnabledChange = viewModel::setSystemOverlayEnabled,
                                onAutoShowChange = viewModel::setAutoShowOnKeyboard,
                                onAutoClearChange = viewModel::setAutoClearAfterSend,
                                onInsertModeChange = viewModel::setInsertMode,
                                onPadSizeChange = viewModel::setPadSize,
                                modifier = Modifier.fillMaxSize()
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun tabLabel(tab: AppTab): String = when (tab) {
    AppTab.WORKSPACE -> stringResource(R.string.nav_workspace)
    AppTab.HISTORY -> stringResource(R.string.nav_history)
    AppTab.SETTINGS -> stringResource(R.string.nav_settings)
}

private fun tabIcon(tab: AppTab, selected: Boolean): ImageVector = when (tab) {
    AppTab.WORKSPACE -> if (selected) Icons.Filled.EditNote else Icons.Outlined.EditNote
    AppTab.HISTORY -> if (selected) Icons.Filled.History else Icons.Outlined.History
    AppTab.SETTINGS -> if (selected) Icons.Filled.Settings else Icons.Outlined.Settings
}

private fun openOverlayPermissionSettings(context: Context) {
    val intent = Intent(
        Settings.ACTION_MANAGE_OVERLAY_PERMISSION,
        Uri.parse("package:${context.packageName}")
    ).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
    runCatching { context.startActivity(intent) }
        .onFailure {
            runCatching {
                context.startActivity(
                    Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION)
                        .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                )
            }
        }
}

private fun openAccessibilitySettings(context: Context) {
    val intent = Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS)
        .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
    runCatching { context.startActivity(intent) }
}
