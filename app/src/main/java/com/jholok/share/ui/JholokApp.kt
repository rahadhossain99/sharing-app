package com.jholok.share.ui

import android.Manifest
import android.app.Activity
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.provider.Settings
import android.view.HapticFeedbackConstants
import android.view.WindowManager
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import com.jholok.share.model.AppTab
import com.jholok.share.model.ConnectionState
import com.jholok.share.ui.components.TextDropSheet
import com.jholok.share.ui.components.expressivePress
import com.jholok.share.ui.icons.JholokIcons
import com.jholok.share.ui.screens.ConnectScreen
import com.jholok.share.ui.screens.FilesScreen
import com.jholok.share.ui.screens.SettingsScreen
import com.jholok.share.ui.screens.TransfersScreen
import com.jholok.share.ui.theme.JholokThemeExtras
import com.jholok.share.viewmodel.JholokViewModel
import kotlinx.coroutines.launch

@Composable
fun JholokApp(
    viewModel: JholokViewModel = viewModel()
) {
    val context = LocalContext.current
    val view = LocalView.current
    val scope = rememberCoroutineScope()

    val prefs by viewModel.prefs.collectAsStateWithLifecycle()
    val engineState by viewModel.engineState.collectAsStateWithLifecycle()
    val selectedTab by viewModel.selectedTab.collectAsStateWithLifecycle()
    val selectedCategory by viewModel.selectedCategory.collectAsStateWithLifecycle()
    val fileSortOrder by viewModel.fileSortOrder.collectAsStateWithLifecycle()
    val categoryFiles by viewModel.categoryFiles.collectAsStateWithLifecycle()
    val isLoadingFiles by viewModel.isLoadingFiles.collectAsStateWithLifecycle()
    val selectedFiles by viewModel.selectedFiles.collectAsStateWithLifecycle()
    val storageSummary by viewModel.storageSummary.collectAsStateWithLifecycle()
    val toastMessage by viewModel.toastMessage.collectAsStateWithLifecycle()

    var showTextDrop by rememberSaveable { mutableStateOf(false) }
    val snackbarHostState = remember { SnackbarHostState() }

    val shouldKeepScreenOn = prefs.keepScreenOn && engineState.activeTransfers.isNotEmpty()
    DisposableEffect(shouldKeepScreenOn) {
        val window = (context as? Activity)?.window
        if (shouldKeepScreenOn) {
            window?.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        } else {
            window?.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        }
        onDispose {
            window?.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        }
    }

    // Ensure Dual-Radar is alive when returning from Wi-Fi / Location settings (without churning live sockets!)
    LifecycleEventEffect(Lifecycle.Event.ON_RESUME) {
        if (engineState.connectionState != ConnectionState.CONNECTED &&
            engineState.connectionState != ConnectionState.CONNECTING
        ) {
            viewModel.ensureRadarActive()
        }
    }

    val permissionsLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestMultiplePermissions()
    ) {
        viewModel.refreshFiles()
        viewModel.refreshRadar()
    }

    val systemPickerLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenMultipleDocuments()
    ) { uris ->
        if (uris.isNotEmpty()) {
            viewModel.addSystemPickedUris(uris)
        }
    }

    val requestRadarPermission = remember(permissionsLauncher) {
        {
            val perms = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                arrayOf(Manifest.permission.NEARBY_WIFI_DEVICES)
            } else {
                arrayOf(Manifest.permission.ACCESS_FINE_LOCATION)
            }
            permissionsLauncher.launch(perms)
        }
    }

    LaunchedEffect(Unit) {
        val hasPartialVisualAccess = Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE &&
            ContextCompat.checkSelfPermission(
                context,
                Manifest.permission.READ_MEDIA_VISUAL_USER_SELECTED
            ) == PackageManager.PERMISSION_GRANTED

        val needed = buildList {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                if (!hasPartialVisualAccess) {
                    add(Manifest.permission.READ_MEDIA_IMAGES)
                    add(Manifest.permission.READ_MEDIA_VIDEO)
                }
                add(Manifest.permission.READ_MEDIA_AUDIO)
                add(Manifest.permission.NEARBY_WIFI_DEVICES)
                add(Manifest.permission.POST_NOTIFICATIONS)
            } else {
                add(Manifest.permission.READ_EXTERNAL_STORAGE)
                if (Build.VERSION.SDK_INT <= Build.VERSION_CODES.P) {
                    add(Manifest.permission.WRITE_EXTERNAL_STORAGE)
                }
                add(Manifest.permission.ACCESS_FINE_LOCATION)
            }
        }.filter {
            ContextCompat.checkSelfPermission(context, it) != PackageManager.PERMISSION_GRANTED
        }
        if (needed.isNotEmpty()) {
            permissionsLauncher.launch(needed.toTypedArray())
        }
    }

    LaunchedEffect(toastMessage) {
        val msg = toastMessage ?: return@LaunchedEffect
        snackbarHostState.showSnackbar(msg)
        viewModel.consumeToast()
    }

    val openWifiPanel = remember(context) {
        {
            try {
                val intent = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                    Intent(Settings.Panel.ACTION_WIFI)
                } else {
                    Intent(Settings.ACTION_WIFI_SETTINGS)
                }
                context.startActivity(intent)
            } catch (_: Exception) {
                runCatching { context.startActivity(Intent(Settings.ACTION_WIFI_SETTINGS)) }
            }
            Unit
        }
    }

    val openLocationSettings = remember(context) {
        {
            runCatching { context.startActivity(Intent(Settings.ACTION_LOCATION_SOURCE_SETTINGS)) }
            Unit
        }
    }

    val playTapFeedback = remember(viewModel) {
        { viewModel.soundFeedback.playTapTick() }
    }
    val goToFiles = remember(viewModel) {
        { viewModel.selectTab(AppTab.FILES) }
    }
    val openTextDrop = remember {
        { showTextDrop = true }
    }
    val openSystemPicker = remember(systemPickerLauncher) {
        { systemPickerLauncher.launch(arrayOf("*/*")) }
    }

    val colorScheme = MaterialTheme.colorScheme
    val extras = JholokThemeExtras.colors

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(colorScheme.background)
    ) {
        Box(
            modifier = Modifier
                .fillMaxSize()
                .statusBarsPadding()
        ) {
            AnimatedContent(
                targetState = selectedTab,
                transitionSpec = {
                    fadeIn(tween(150)) togetherWith fadeOut(tween(110))
                },
                label = "mainTabContent"
            ) { tab ->
                when (tab) {
                    AppTab.CONNECT -> ConnectScreen(
                        snapshot = engineState,
                        prefs = prefs,
                        onOpenWifiPanel = openWifiPanel,
                        onOpenLocationSettings = openLocationSettings,
                        onRequestRadarPermission = requestRadarPermission,
                        onRefreshRadar = viewModel::refreshRadar,
                        onConnectNearbyPeer = viewModel::connectToNearbyPeer,
                        onCancelConnect = viewModel::cancelConnect,
                        onAcceptIncoming = viewModel::acceptIncomingConnection,
                        onRejectIncoming = viewModel::rejectIncomingConnection,
                        onOpenTextDrop = openTextDrop,
                        onGoToFiles = goToFiles,
                        onDisconnect = viewModel::disconnect,
                        onTapFeedback = playTapFeedback
                    )

                    AppTab.FILES -> FilesScreen(
                        selectedCategory = selectedCategory,
                        sortOrder = fileSortOrder,
                        files = categoryFiles,
                        isLoading = isLoadingFiles,
                        selectedFiles = selectedFiles,
                        isPeerConnected = engineState.connectionState == ConnectionState.CONNECTED,
                        hapticsEnabled = prefs.hapticsEnabled,
                        onSelectCategory = viewModel::selectCategory,
                        onChangeSortOrder = viewModel::setFileSortOrder,
                        onToggleFile = viewModel::toggleFileSelection,
                        onSelectAllVisible = viewModel::selectAllVisible,
                        onClearSelection = viewModel::clearSelection,
                        onOpenSystemPicker = openSystemPicker,
                        onSendSelected = viewModel::sendSelectedFiles,
                        onTapFeedback = playTapFeedback
                    )

                    AppTab.TRANSFERS -> TransfersScreen(
                        snapshot = engineState,
                        hapticsEnabled = prefs.hapticsEnabled,
                        onOpenItem = viewModel::openVaultItem,
                        onOpenGallery = viewModel::openDeviceGallery,
                        onGoToFiles = goToFiles,
                        onReshareItems = viewModel::reshareVaultItems,
                        onRemoveItem = viewModel::removeVaultItem,
                        onRemoveItems = viewModel::removeVaultItems,
                        onCancelTransfer = viewModel::cancelTransfer,
                        onTapFeedback = playTapFeedback
                    )

                    AppTab.SETTINGS -> SettingsScreen(
                        prefs = prefs,
                        storageSummary = storageSummary,
                        onUpdatePrefs = viewModel::updatePrefs,
                        onClearHistory = viewModel::clearHistory,
                        onTapFeedback = playTapFeedback
                    )
                }
            }
        }

        // Floating Expressive Pill Bottom Navigation
        FloatingPillNavBar(
            selectedTab = selectedTab,
            activeTransferCount = engineState.activeTransfers.size,
            navSurface = extras.navSurface,
            onSelectTab = { tab ->
                if (prefs.hapticsEnabled) {
                    view.performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK)
                }
                viewModel.soundFeedback.playTapTick()
                viewModel.selectTab(tab)
            },
            modifier = Modifier
                .align(Alignment.BottomCenter)
                .navigationBarsPadding()
                .padding(horizontal = 20.dp, vertical = 14.dp)
        )

        SnackbarHost(
            hostState = snackbarHostState,
            modifier = Modifier
                .align(Alignment.BottomCenter)
                .navigationBarsPadding()
                .padding(bottom = 86.dp, start = 16.dp, end = 16.dp)
        )

        if (showTextDrop) {
            TextDropSheet(
                messages = engineState.recentTextDrops,
                isPeerConnected = engineState.connectionState == ConnectionState.CONNECTED,
                connectedPeerName = engineState.connectedPeer?.deviceName,
                onSendTextDrop = viewModel::sendTextDrop,
                onCopiedToast = { msg ->
                    scope.launch { snackbarHostState.showSnackbar(msg) }
                },
                onDismiss = { showTextDrop = false }
            )
        }
    }
}

@Composable
private fun FloatingPillNavBar(
    selectedTab: AppTab,
    activeTransferCount: Int,
    navSurface: Color,
    onSelectTab: (AppTab) -> Unit,
    modifier: Modifier = Modifier
) {
    Surface(
        shape = CircleShape,
        color = navSurface,
        shadowElevation = 6.dp,
        modifier = modifier
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 8.dp, vertical = 6.dp),
            horizontalArrangement = Arrangement.spacedBy(4.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            NavPillItem(
                selected = selectedTab == AppTab.CONNECT,
                icon = JholokIcons.Wifi,
                label = "রাডার",
                onClick = { onSelectTab(AppTab.CONNECT) }
            )
            NavPillItem(
                selected = selectedTab == AppTab.FILES,
                icon = JholokIcons.Folder,
                label = "ফাইল",
                onClick = { onSelectTab(AppTab.FILES) }
            )
            NavPillItem(
                selected = selectedTab == AppTab.TRANSFERS,
                icon = JholokIcons.Transfer,
                label = if (activeTransferCount > 0) "ভল্ট ($activeTransferCount)" else "ভল্ট",
                onClick = { onSelectTab(AppTab.TRANSFERS) }
            )
            NavPillItem(
                selected = selectedTab == AppTab.SETTINGS,
                icon = JholokIcons.Settings,
                label = "সেটিংস",
                onClick = { onSelectTab(AppTab.SETTINGS) }
            )
        }
    }
}

@Composable
private fun NavPillItem(
    selected: Boolean,
    icon: ImageVector,
    label: String,
    onClick: () -> Unit
) {
    val colorScheme = MaterialTheme.colorScheme
    Surface(
        shape = CircleShape,
        color = if (selected) colorScheme.primary else colorScheme.surface.copy(alpha = 0f),
        modifier = Modifier
            .expressivePress()
            .clip(CircleShape)
            .clickable { onClick() }
    ) {
        Row(
            modifier = Modifier.padding(
                horizontal = if (selected) 14.dp else 12.dp,
                vertical = 10.dp
            ),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.Center
        ) {
            Icon(
                imageVector = icon,
                contentDescription = label,
                tint = if (selected) colorScheme.onPrimary else colorScheme.onSurfaceVariant,
                modifier = Modifier.size(20.dp)
            )
            if (selected) {
                Spacer(modifier = Modifier.width(6.dp))
                Text(
                    text = label,
                    style = MaterialTheme.typography.labelMedium,
                    fontWeight = FontWeight.Bold,
                    color = colorScheme.onPrimary
                )
            }
        }
    }
}
