package com.jholok.share.ui

import android.Manifest
import android.app.Activity
import android.content.pm.PackageManager
import android.os.Build
import android.view.HapticFeedbackConstants
import android.view.WindowManager
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.spring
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
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import androidx.lifecycle.viewmodel.compose.viewModel
import com.jholok.share.model.AppTab
import com.jholok.share.model.ConnectionState
import com.jholok.share.qr.QrScannerOverlay
import com.jholok.share.ui.components.TextDropSheet
import com.jholok.share.ui.components.expressivePress
import com.jholok.share.ui.icons.JholokIcons
import com.jholok.share.ui.screens.ConnectScreen
import com.jholok.share.ui.screens.FilesScreen
import com.jholok.share.ui.screens.SettingsScreen
import com.jholok.share.ui.screens.TransfersScreen
import com.jholok.share.ui.theme.JholokTheme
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

    val prefs by viewModel.prefs.collectAsState()
    val engineState by viewModel.engineState.collectAsState()
    val selectedTab by viewModel.selectedTab.collectAsState()
    val selectedCategory by viewModel.selectedCategory.collectAsState()
    val fileSortOrder by viewModel.fileSortOrder.collectAsState()
    val categoryFiles by viewModel.categoryFiles.collectAsState()
    val isLoadingFiles by viewModel.isLoadingFiles.collectAsState()
    val selectedFiles by viewModel.selectedFiles.collectAsState()
    val storageSummary by viewModel.storageSummary.collectAsState()
    val toastMessage by viewModel.toastMessage.collectAsState()

    var showScanner by remember { mutableStateOf(false) }
    var showTextDrop by remember { mutableStateOf(false) }
    val snackbarHostState = remember { SnackbarHostState() }

    // Keep Screen On while actively transferring if enabled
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

    // Request runtime media & nearby Wi-Fi permissions gracefully
    val permissionsLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestMultiplePermissions()
    ) {
        viewModel.refreshFiles()
    }

    val cameraPermissionLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestPermission()
    ) { granted ->
        if (granted) {
            showScanner = true
        } else {
            scope.launch {
                snackbarHostState.showSnackbar("QR স্ক্যান করতে ক্যামেরা পারমিশন প্রয়োজন")
            }
        }
    }

    val systemPickerLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenMultipleDocuments()
    ) { uris ->
        if (uris.isNotEmpty()) {
            viewModel.addSystemPickedUris(uris)
        }
    }

    LaunchedEffect(Unit) {
        val needed = buildList {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                add(Manifest.permission.READ_MEDIA_IMAGES)
                add(Manifest.permission.READ_MEDIA_VIDEO)
                add(Manifest.permission.READ_MEDIA_AUDIO)
                add(Manifest.permission.NEARBY_WIFI_DEVICES)
                add(Manifest.permission.POST_NOTIFICATIONS)
            } else {
                add(Manifest.permission.READ_EXTERNAL_STORAGE)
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

    fun openScannerWithPermission() {
        val granted = ContextCompat.checkSelfPermission(
            context,
            Manifest.permission.CAMERA
        ) == PackageManager.PERMISSION_GRANTED
        if (granted) {
            showScanner = true
        } else {
            cameraPermissionLauncher.launch(Manifest.permission.CAMERA)
        }
    }

    JholokTheme(
        paletteId = prefs.paletteId,
        darkTheme = prefs.darkMode
    ) {
        val colorScheme = MaterialTheme.colorScheme
        val extras = JholokThemeExtras.colors

        Box(
            modifier = Modifier
                .fillMaxSize()
                .background(colorScheme.background)
        ) {
            // Main Screen Content
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .statusBarsPadding()
            ) {
                AnimatedContent(
                    targetState = selectedTab,
                    transitionSpec = {
                        fadeIn(spring(stiffness = Spring.StiffnessMediumLow)) togetherWith
                            fadeOut(spring(stiffness = Spring.StiffnessMedium))
                    },
                    label = "mainTabContent"
                ) { tab ->
                    when (tab) {
                        AppTab.CONNECT -> ConnectScreen(
                            snapshot = engineState,
                            prefs = prefs,
                            onOpenScanner = { openScannerWithPermission() },
                            onSwitchMode = { useHotspot ->
                                viewModel.updatePrefs { it.copy(preferHotspotOffline = useHotspot) }
                                viewModel.startHosting(useHotspot)
                            },
                            onConnectNearbyPeer = { peer -> viewModel.connectToNearbyPeer(peer) },
                            onOpenTextDrop = { showTextDrop = true },
                            onGoToFiles = { viewModel.selectTab(AppTab.FILES) },
                            onDisconnect = { viewModel.disconnect() },
                            onTapFeedback = { viewModel.soundFeedback.playTapTick() }
                        )

                        AppTab.FILES -> FilesScreen(
                            selectedCategory = selectedCategory,
                            sortOrder = fileSortOrder,
                            files = categoryFiles,
                            isLoading = isLoadingFiles,
                            selectedFiles = selectedFiles,
                            isPeerConnected = engineState.connectionState == ConnectionState.CONNECTED,
                            hapticsEnabled = prefs.hapticsEnabled,
                            onSelectCategory = { viewModel.selectCategory(it) },
                            onChangeSortOrder = { viewModel.setFileSortOrder(it) },
                            onToggleFile = { viewModel.toggleFileSelection(it) },
                            onSelectAllVisible = { viewModel.selectAllVisible(it) },
                            onClearSelection = { viewModel.clearSelection() },
                            onOpenSystemPicker = { systemPickerLauncher.launch(arrayOf("*/*")) },
                            onSendSelected = { viewModel.sendSelectedFiles() },
                            onTapFeedback = { viewModel.soundFeedback.playTapTick() }
                        )

                        AppTab.TRANSFERS -> TransfersScreen(
                            snapshot = engineState,
                            hapticsEnabled = prefs.hapticsEnabled,
                            onOpenFile = { uri, mime -> viewModel.openReceivedFile(uri, mime) },
                            onReshareItems = { items -> viewModel.reshareVaultItems(items) },
                            onRemoveItem = { id, del -> viewModel.removeVaultItem(id, del) },
                            onRemoveItems = { ids, del -> viewModel.removeVaultItems(ids, del) },
                            onCancelTransfer = { id -> viewModel.cancelTransfer(id) },
                            onTapFeedback = { viewModel.soundFeedback.playTapTick() }
                        )

                        AppTab.SETTINGS -> SettingsScreen(
                            prefs = prefs,
                            storageSummary = storageSummary,
                            onUpdatePrefs = { viewModel.updatePrefs(it) },
                            onClearHistory = { deleteFiles -> viewModel.clearHistory(deleteFiles) },
                            onTapFeedback = { viewModel.soundFeedback.playTapTick() }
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

            // Snackbar Host
            SnackbarHost(
                hostState = snackbarHostState,
                modifier = Modifier
                    .align(Alignment.BottomCenter)
                    .navigationBarsPadding()
                    .padding(bottom = 86.dp, start = 16.dp, end = 16.dp)
            )

            // Offline Text Drop Bottom Sheet
            if (showTextDrop) {
                TextDropSheet(
                    messages = engineState.recentTextDrops,
                    isPeerConnected = engineState.connectionState == ConnectionState.CONNECTED,
                    connectedPeerName = engineState.connectedPeer?.deviceName,
                    onSendTextDrop = { text -> viewModel.sendTextDrop(text) },
                    onCopiedToast = { msg ->
                        scope.launch { snackbarHostState.showSnackbar(msg) }
                    },
                    onDismiss = { showTextDrop = false }
                )
            }

            // Fullscreen CameraX + ML Kit QR Scanner Overlay
            AnimatedVisibility(
                visible = showScanner,
                enter = fadeIn(),
                exit = fadeOut()
            ) {
                QrScannerOverlay(
                    onQrScanned = { payload ->
                        showScanner = false
                        viewModel.onQrScanned(payload)
                    },
                    onClose = { showScanner = false }
                )
            }
        }
    }
}

@Composable
private fun FloatingPillNavBar(
    selectedTab: AppTab,
    activeTransferCount: Int,
    navSurface: androidx.compose.ui.graphics.Color,
    onSelectTab: (AppTab) -> Unit,
    modifier: Modifier = Modifier
) {
    val colorScheme = MaterialTheme.colorScheme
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
                icon = JholokIcons.QrCode,
                label = "কানেক্ট",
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
