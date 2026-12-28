package com.jholok.share.ui.screens

import android.view.HapticFeedbackConstants
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearWavyProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import com.jholok.share.model.ConnectionMode
import com.jholok.share.model.ConnectionState
import com.jholok.share.model.EngineSnapshot
import com.jholok.share.model.NearbyPeer
import com.jholok.share.model.UserPrefs
import com.jholok.share.ui.components.RadarPulseRings
import com.jholok.share.ui.components.expressivePress
import com.jholok.share.ui.icons.JholokIcons
import com.jholok.share.ui.theme.JholokRadii
import com.jholok.share.ui.theme.JholokThemeExtras
import com.jholok.share.ui.theme.connectedGroupShape
import com.jholok.share.ui.theme.formatBytes
import com.jholok.share.ui.theme.formatSpeed
import com.jholok.share.ui.theme.tabularNums

@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
fun ConnectScreen(
    snapshot: EngineSnapshot,
    prefs: UserPrefs,
    onOpenWifiPanel: () -> Unit,
    onOpenLocationSettings: () -> Unit,
    onRequestRadarPermission: () -> Unit,
    onRefreshRadar: () -> Unit,
    onConnectNearbyPeer: (NearbyPeer) -> Unit,
    onCancelConnect: () -> Unit,
    onAcceptIncoming: () -> Unit,
    onRejectIncoming: () -> Unit,
    onOpenTextDrop: () -> Unit,
    onGoToFiles: () -> Unit,
    onDisconnect: () -> Unit,
    onTapFeedback: () -> Unit
) {
    val colorScheme = MaterialTheme.colorScheme
    val extras = JholokThemeExtras.colors
    val view = LocalView.current
    val navBarBottomPadding = WindowInsets.navigationBars.asPaddingValues().calculateBottomPadding()

    fun hapticTap() {
        if (prefs.hapticsEnabled) {
            view.performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK)
        }
        onTapFeedback()
    }

    LazyColumn(
        modifier = Modifier
            .fillMaxSize()
            .background(colorScheme.background),
        contentPadding = PaddingValues(start = 18.dp, end = 18.dp, top = 12.dp, bottom = 116.dp + navBarBottomPadding),
        verticalArrangement = Arrangement.spacedBy(14.dp)
    ) {
        // Brand Header Row
        item(key = "header", contentType = "header") {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    Box(
                        modifier = Modifier
                            .size(44.dp)
                            .clip(RoundedCornerShape(16.dp))
                            .background(colorScheme.primaryContainer),
                        contentAlignment = Alignment.Center
                    ) {
                        Icon(
                            imageVector = JholokIcons.Bolt,
                            contentDescription = "ঝলক",
                            tint = colorScheme.primary,
                            modifier = Modifier.size(24.dp)
                        )
                    }
                    Column {
                        Text(
                            text = "ঝলক",
                            style = MaterialTheme.typography.headlineMedium,
                            color = colorScheme.onSurface
                        )
                        Text(
                            text = "১০০% অফলাইন • অটো ডাইরেক্ট রাডার",
                            style = MaterialTheme.typography.labelMedium,
                            color = colorScheme.onSurfaceVariant
                        )
                    }
                }

                // Quick Offline Text Drop Pill
                Surface(
                    shape = CircleShape,
                    color = colorScheme.surfaceContainerHigh,
                    modifier = Modifier
                        .expressivePress()
                        .clip(CircleShape)
                        .clickable {
                            hapticTap()
                            onOpenTextDrop()
                        }
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 12.dp, vertical = 9.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        Icon(
                            imageVector = JholokIcons.NoteText,
                            contentDescription = "টেক্সট ড্রপ",
                            tint = colorScheme.primary,
                            modifier = Modifier.size(16.dp)
                        )
                        Text(
                            text = if (snapshot.recentTextDrops.isNotEmpty()) {
                                "টেক্সট (${snapshot.recentTextDrops.size})"
                            } else {
                                "টেক্সট"
                            },
                            style = MaterialTheme.typography.labelMedium,
                            fontWeight = FontWeight.SemiBold,
                            color = colorScheme.onSurface
                        )
                    }
                }
            }
        }

        // Main Area: Connected Hero OR Pure Dual-Radar Discovery (Works with JUST Wi-Fi ON!)
        item(key = "hero", contentType = "hero") {
            AnimatedContent(
                targetState = snapshot.connectionState == ConnectionState.CONNECTED && snapshot.connectedPeer != null,
                transitionSpec = {
                    fadeIn(tween(180)) togetherWith fadeOut(tween(140))
                },
                label = "connectHeroTransition"
            ) { isConnected ->
                if (isConnected && snapshot.connectedPeer != null) {
                    val peer = snapshot.connectedPeer
                    Surface(
                        shape = RoundedCornerShape(JholokRadii.ExtraLarge),
                        color = extras.successContainer,
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(20.dp),
                            verticalArrangement = Arrangement.spacedBy(14.dp)
                        ) {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(12.dp)
                            ) {
                                Box(
                                    modifier = Modifier
                                        .size(48.dp)
                                        .clip(CircleShape)
                                        .background(extras.onSuccessContainer.copy(alpha = 0.14f)),
                                    contentAlignment = Alignment.Center
                                ) {
                                    Icon(
                                        imageVector = JholokIcons.Check,
                                        contentDescription = "কানেক্টেড",
                                        tint = extras.onSuccessContainer,
                                        modifier = Modifier.size(24.dp)
                                    )
                                }
                                Column(modifier = Modifier.weight(1f)) {
                                    Text(
                                        text = "সংযুক্ত হয়েছে • ${peer.deviceName}",
                                        style = MaterialTheme.typography.titleLarge,
                                        color = extras.onSuccessContainer,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                    Text(
                                        text = when (peer.mode) {
                                            ConnectionMode.WIFI_DIRECT -> "Wi-Fi Direct অফলাইন টানেল • দুজনেই পাঠাতে পারবেন"
                                            ConnectionMode.LAN -> "একই Wi-Fi সুপার টানেল • দুজনেই পাঠাতে পারবেন"
                                        },
                                        style = MaterialTheme.typography.bodySmall,
                                        color = extras.onSuccessContainer.copy(alpha = 0.85f)
                                    )
                                }
                            }

                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                SessionMetricPill(
                                    label = "সর্বোচ্চ গতি",
                                    value = formatSpeed(snapshot.peakSpeedBytesPerSec),
                                    modifier = Modifier.weight(1f)
                                )
                                SessionMetricPill(
                                    label = "পাঠানো",
                                    value = formatBytes(snapshot.totalBytesSent),
                                    modifier = Modifier.weight(1f)
                                )
                                SessionMetricPill(
                                    label = "রিসিভ",
                                    value = formatBytes(snapshot.totalBytesReceived),
                                    modifier = Modifier.weight(1f)
                                )
                            }

                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.spacedBy(10.dp)
                            ) {
                                Button(
                                    onClick = {
                                        hapticTap()
                                        onGoToFiles()
                                    },
                                    shape = RoundedCornerShape(JholokRadii.Large),
                                    colors = ButtonDefaults.buttonColors(
                                        containerColor = colorScheme.primary,
                                        contentColor = colorScheme.onPrimary
                                    ),
                                    modifier = Modifier
                                        .weight(1f)
                                        .height(52.dp)
                                        .expressivePress()
                                ) {
                                    Icon(
                                        imageVector = JholokIcons.Send,
                                        contentDescription = null,
                                        modifier = Modifier.size(18.dp)
                                    )
                                    Spacer(modifier = Modifier.width(8.dp))
                                    Text(
                                        text = "ফাইল, ভিডিও ও অ্যাপ পাঠান",
                                        maxLines = 1,
                                        softWrap = false,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                }

                                FilledTonalButton(
                                    onClick = {
                                        hapticTap()
                                        onOpenTextDrop()
                                    },
                                    shape = RoundedCornerShape(JholokRadii.Large),
                                    modifier = Modifier
                                        .height(52.dp)
                                        .expressivePress()
                                ) {
                                    Icon(
                                        imageVector = JholokIcons.NoteText,
                                        contentDescription = "টেক্সট ড্রপ",
                                        modifier = Modifier.size(18.dp)
                                    )
                                }
                            }

                            OutlinedButton(
                                onClick = {
                                    hapticTap()
                                    onDisconnect()
                                },
                                shape = RoundedCornerShape(JholokRadii.Large),
                                modifier = Modifier.fillMaxWidth()
                            ) {
                                Icon(
                                    imageVector = JholokIcons.Close,
                                    contentDescription = null,
                                    modifier = Modifier.size(16.dp)
                                )
                                Spacer(modifier = Modifier.width(6.dp))
                                Text("সংযোগ বিচ্ছিন্ন করুন")
                            }
                        }
                    }
                } else {
                    val radarReady = snapshot.isWifiEnabled &&
                        snapshot.hasRadarPermission &&
                        !snapshot.needsLocationForRadar

                    Surface(
                        shape = RoundedCornerShape(JholokRadii.ExtraLarge),
                        color = colorScheme.surfaceContainer,
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(20.dp),
                            horizontalAlignment = Alignment.CenterHorizontally,
                            verticalArrangement = Arrangement.spacedBy(12.dp)
                        ) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Column(modifier = Modifier.weight(1f)) {
                                    Text(
                                        text = "অটো অফলাইন রাডার",
                                        style = MaterialTheme.typography.titleLarge,
                                        color = colorScheme.onSurface
                                    )
                                    Text(
                                        text = "আপনার ফোন: ${snapshot.localDeviceName}",
                                        style = MaterialTheme.typography.labelMedium,
                                        color = colorScheme.primary,
                                        fontWeight = FontWeight.SemiBold,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                }
                                Surface(
                                    shape = CircleShape,
                                    color = colorScheme.surfaceContainerHigh,
                                    modifier = Modifier
                                        .expressivePress()
                                        .clip(CircleShape)
                                        .clickable {
                                            hapticTap()
                                            onRefreshRadar()
                                        }
                                ) {
                                    Icon(
                                        imageVector = JholokIcons.Refresh,
                                        contentDescription = "রাডার রিফ্রেশ",
                                        tint = colorScheme.primary,
                                        modifier = Modifier
                                            .padding(10.dp)
                                            .size(18.dp)
                                    )
                                }
                            }

                            // Live Offline Mode Readiness Pill
                            if (radarReady) {
                                Surface(
                                    shape = CircleShape,
                                    color = colorScheme.surfaceContainerHigh
                                ) {
                                    Row(
                                        modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp),
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                                    ) {
                                        Box(
                                            modifier = Modifier
                                                .size(8.dp)
                                                .clip(CircleShape)
                                                .background(extras.onSuccessContainer)
                                        )
                                        Text(
                                            text = if (snapshot.isLanReady) {
                                                "একই Wi-Fi + অফলাইন ডাইরেক্ট চালু"
                                            } else {
                                                "অফলাইন ডাইরেক্ট চালু • রাউটার ছাড়াই কাজ করবে"
                                            },
                                            style = MaterialTheme.typography.labelSmall,
                                            fontWeight = FontWeight.SemiBold,
                                            color = colorScheme.onSurfaceVariant,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis
                                        )
                                    }
                                }
                            }

                            // 120fps Draw-Cached Radar Pulse Rings
                            RadarPulseRings(
                                color = if (radarReady) colorScheme.primary else colorScheme.outline,
                                isScanning = radarReady && snapshot.connectionState != ConnectionState.CONNECTING,
                                isConnecting = snapshot.connectionState == ConnectionState.CONNECTING,
                                peerCount = snapshot.nearbyPeers.size,
                                modifier = Modifier.size(160.dp)
                            )

                            when {
                                !snapshot.hasRadarPermission -> {
                                    Text(
                                        text = "কাছাকাছি ফোন খুঁজে পেতে রাডারের Nearby Wi-Fi পারমিশন দিন",
                                        style = MaterialTheme.typography.bodyMedium,
                                        color = colorScheme.onSurfaceVariant,
                                        textAlign = TextAlign.Center
                                    )
                                    Button(
                                        onClick = {
                                            hapticTap()
                                            onRequestRadarPermission()
                                        },
                                        shape = CircleShape,
                                        modifier = Modifier
                                            .heightIn(min = 48.dp)
                                            .expressivePress()
                                    ) {
                                        Text("রাডার পারমিশন দিন")
                                    }
                                }

                                !snapshot.isWifiEnabled -> {
                                    Text(
                                        text = "শুধু ফোনের Wi-Fi সুইচ অন করুন — রাউটার বা ইন্টারনেট না থাকলেও রাডার কাজ করবে",
                                        style = MaterialTheme.typography.bodyMedium,
                                        color = colorScheme.onSurfaceVariant,
                                        textAlign = TextAlign.Center
                                    )
                                    Button(
                                        onClick = {
                                            hapticTap()
                                            onOpenWifiPanel()
                                        },
                                        shape = CircleShape,
                                        modifier = Modifier
                                            .heightIn(min = 48.dp)
                                            .expressivePress()
                                    ) {
                                        Icon(
                                            imageVector = JholokIcons.Wifi,
                                            contentDescription = null,
                                            modifier = Modifier.size(18.dp)
                                        )
                                        Spacer(modifier = Modifier.width(8.dp))
                                        Text("Wi-Fi অন করুন")
                                    }
                                }

                                snapshot.needsLocationForRadar -> {
                                    Text(
                                        text = "রাউটার ছাড়া অফলাইন রাডার চালু করতে এই Android ভার্সনে ফোনের লোকেশন (GPS) সুইচ অন থাকা প্রয়োজন",
                                        style = MaterialTheme.typography.bodyMedium,
                                        color = colorScheme.onSurfaceVariant,
                                        textAlign = TextAlign.Center
                                    )
                                    Button(
                                        onClick = {
                                            hapticTap()
                                            onOpenLocationSettings()
                                        },
                                        shape = CircleShape,
                                        modifier = Modifier
                                            .heightIn(min = 48.dp)
                                            .expressivePress()
                                    ) {
                                        Text("লোকেশন অন করুন")
                                    }
                                }

                                snapshot.connectionState == ConnectionState.CONNECTING -> {
                                    Column(
                                        horizontalAlignment = Alignment.CenterHorizontally,
                                        verticalArrangement = Arrangement.spacedBy(10.dp),
                                        modifier = Modifier.fillMaxWidth()
                                    ) {
                                        Text(
                                            text = snapshot.statusMessage ?: "অন্য ফোনের এক্সেপ্ট করার জন্য অপেক্ষা করছে…",
                                            style = MaterialTheme.typography.bodyMedium,
                                            fontWeight = FontWeight.Medium,
                                            color = colorScheme.primary,
                                            textAlign = TextAlign.Center
                                        )
                                        LinearWavyProgressIndicator(
                                            color = colorScheme.primary,
                                            trackColor = colorScheme.surfaceContainerHigh,
                                            modifier = Modifier
                                                .fillMaxWidth()
                                                .padding(horizontal = 24.dp)
                                        )
                                        OutlinedButton(
                                            onClick = {
                                                hapticTap()
                                                onCancelConnect()
                                            },
                                            shape = CircleShape,
                                            contentPadding = PaddingValues(horizontal = 20.dp, vertical = 10.dp),
                                            modifier = Modifier
                                                .heightIn(min = 48.dp)
                                                .expressivePress()
                                        ) {
                                            Icon(
                                                imageVector = JholokIcons.Close,
                                                contentDescription = null,
                                                modifier = Modifier.size(16.dp)
                                            )
                                            Spacer(modifier = Modifier.width(6.dp))
                                            Text(
                                                text = "বাতিল করুন",
                                                maxLines = 1,
                                                softWrap = false
                                            )
                                        }
                                    }
                                }

                                else -> {
                                    Text(
                                        text = if (snapshot.nearbyPeers.isNotEmpty()) {
                                            "${snapshot.nearbyPeers.size}টি কাছাকাছি ফোন পাওয়া গেছে — ট্যাপ করে কানেক্ট করুন"
                                        } else if (snapshot.isLanReady) {
                                            "অন্য ফোনে ঝলক খুললেই এখানে ভেসে উঠবে (একই Wi-Fi বা ডাইরেক্ট)"
                                        } else {
                                            "রাউটার ছাড়াই অফলাইন ডাইরেক্ট রাডার খুঁজছে — অন্য ফোনে Wi-Fi অন রেখে ঝলক খুলুন…"
                                        },
                                        style = MaterialTheme.typography.bodyMedium,
                                        color = colorScheme.onSurfaceVariant,
                                        textAlign = TextAlign.Center
                                    )
                                }
                            }

                            AnimatedVisibility(visible = !snapshot.errorMessage.isNullOrBlank()) {
                                Surface(
                                    shape = RoundedCornerShape(JholokRadii.Medium),
                                    color = colorScheme.errorContainer,
                                    modifier = Modifier.fillMaxWidth()
                                ) {
                                    Text(
                                        text = snapshot.errorMessage.orEmpty(),
                                        style = MaterialTheme.typography.bodySmall,
                                        color = colorScheme.onErrorContainer,
                                        modifier = Modifier.padding(12.dp)
                                    )
                                }
                            }

                            // Discovered Nearby Phones (Strictly 1 card per physical phone!)
                            val isBusyConnecting = snapshot.connectionState == ConnectionState.CONNECTING
                            if (snapshot.nearbyPeers.isNotEmpty()) {
                                Column(
                                    modifier = Modifier.fillMaxWidth(),
                                    verticalArrangement = Arrangement.spacedBy(3.dp)
                                ) {
                                    snapshot.nearbyPeers.forEachIndexed { idx, peer ->
                                        val shape = connectedGroupShape(idx, snapshot.nearbyPeers.size)
                                        val subtitle = when {
                                            peer.mode == ConnectionMode.LAN && peer.ip.isNotBlank() ->
                                                "একই Wi-Fi • ${peer.ip}"
                                            peer.mode == ConnectionMode.WIFI_DIRECT && peer.isJholokVerified ->
                                                "ঝলক ডাইরেক্ট • রাউটার ছাড়াই অফলাইন"
                                            else ->
                                                "Wi-Fi Direct • ট্যাপ করে কানেক্ট করুন"
                                        }
                                        Surface(
                                            shape = shape,
                                            color = colorScheme.surfaceContainerLowest,
                                            modifier = Modifier
                                                .fillMaxWidth()
                                                .expressivePress(enabled = !isBusyConnecting)
                                                .clip(shape)
                                                .clickable(enabled = !isBusyConnecting) {
                                                    hapticTap()
                                                    onConnectNearbyPeer(peer)
                                                }
                                        ) {
                                            Row(
                                                modifier = Modifier
                                                    .fillMaxWidth()
                                                    .padding(horizontal = 14.dp, vertical = 14.dp),
                                                verticalAlignment = Alignment.CenterVertically,
                                                horizontalArrangement = Arrangement.SpaceBetween
                                            ) {
                                                Row(
                                                    verticalAlignment = Alignment.CenterVertically,
                                                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                                                    modifier = Modifier.weight(1f)
                                                ) {
                                                    Box(
                                                        modifier = Modifier.size(46.dp),
                                                        contentAlignment = Alignment.Center
                                                    ) {
                                                        Box(
                                                            modifier = Modifier
                                                                .size(44.dp)
                                                                .clip(CircleShape)
                                                                .background(
                                                                    if (peer.isJholokVerified) {
                                                                        colorScheme.primaryContainer
                                                                    } else {
                                                                        colorScheme.surfaceContainerHigh
                                                                    }
                                                                ),
                                                            contentAlignment = Alignment.Center
                                                        ) {
                                                            Icon(
                                                                imageVector = if (peer.mode == ConnectionMode.WIFI_DIRECT) {
                                                                    JholokIcons.Bolt
                                                                } else {
                                                                    JholokIcons.Wifi
                                                                },
                                                                contentDescription = null,
                                                                tint = colorScheme.primary,
                                                                modifier = Modifier.size(20.dp)
                                                            )
                                                        }
                                                        // Online signal dot
                                                        Box(
                                                            modifier = Modifier
                                                                .align(Alignment.BottomEnd)
                                                                .size(12.dp)
                                                                .clip(CircleShape)
                                                                .background(colorScheme.surfaceContainerLowest)
                                                                .padding(2.dp)
                                                                .clip(CircleShape)
                                                                .background(extras.onSuccessContainer)
                                                        )
                                                    }
                                                    Column(modifier = Modifier.weight(1f)) {
                                                        Text(
                                                            text = peer.deviceName,
                                                            style = MaterialTheme.typography.titleMedium,
                                                            fontWeight = FontWeight.SemiBold,
                                                            color = colorScheme.onSurface,
                                                            maxLines = 1,
                                                            overflow = TextOverflow.Ellipsis
                                                        )
                                                        Text(
                                                            text = subtitle,
                                                            style = MaterialTheme.typography.labelSmall.tabularNums(),
                                                            color = colorScheme.primary,
                                                            maxLines = 1,
                                                            overflow = TextOverflow.Ellipsis
                                                        )
                                                    }
                                                }
                                                Spacer(modifier = Modifier.width(8.dp))
                                                Surface(
                                                    shape = CircleShape,
                                                    color = if (isBusyConnecting) colorScheme.surfaceContainerHigh else colorScheme.primary
                                                ) {
                                                    Text(
                                                        text = if (isBusyConnecting) "অপেক্ষা…" else "কানেক্ট",
                                                        style = MaterialTheme.typography.labelLarge,
                                                        color = if (isBusyConnecting) colorScheme.onSurfaceVariant else colorScheme.onPrimary,
                                                        maxLines = 1,
                                                        softWrap = false,
                                                        modifier = Modifier.padding(horizontal = 16.dp, vertical = 9.dp)
                                                    )
                                                }
                                            }
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }
    }

    // Expressive Incoming Connection Request Modal (Accept / Decline) for LAN connections
    snapshot.incomingRequest?.let { req ->
        val modeLabel = when (req.mode) {
            ConnectionMode.WIFI_DIRECT -> "Wi-Fi Direct"
            ConnectionMode.LAN -> "একই Wi-Fi"
        }
        Dialog(onDismissRequest = { onRejectIncoming() }) {
            Surface(
                shape = RoundedCornerShape(JholokRadii.ExtraLarge),
                color = colorScheme.surfaceContainerLowest,
                tonalElevation = 6.dp,
                modifier = Modifier.fillMaxWidth()
            ) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(24.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(14.dp)
                ) {
                    Box(
                        modifier = Modifier
                            .size(64.dp)
                            .clip(CircleShape)
                            .background(colorScheme.primaryContainer),
                        contentAlignment = Alignment.Center
                    ) {
                        Icon(
                            imageVector = if (req.mode == ConnectionMode.WIFI_DIRECT) JholokIcons.Bolt else JholokIcons.Wifi,
                            contentDescription = null,
                            tint = colorScheme.primary,
                            modifier = Modifier.size(30.dp)
                        )
                    }

                    Text(
                        text = "কানেকশন অনুরোধ",
                        style = MaterialTheme.typography.titleLarge,
                        fontWeight = FontWeight.Bold,
                        color = colorScheme.onSurface
                    )

                    Surface(
                        shape = CircleShape,
                        color = colorScheme.surfaceContainerHigh
                    ) {
                        Text(
                            text = "${req.deviceName} • $modeLabel",
                            style = MaterialTheme.typography.labelLarge,
                            color = colorScheme.primary,
                            modifier = Modifier.padding(horizontal = 14.dp, vertical = 6.dp)
                        )
                    }

                    Text(
                        text = "\"${req.deviceName}\" আপনার ফোনের সাথে অফলাইনে যুক্ত হতে চায়। গ্রহণ করলেই দুজনে দ্রুত ফাইল ও ছবি পাঠাতে পারবেন।",
                        style = MaterialTheme.typography.bodyMedium,
                        color = colorScheme.onSurfaceVariant,
                        textAlign = TextAlign.Center
                    )

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        OutlinedButton(
                            onClick = {
                                hapticTap()
                                onRejectIncoming()
                            },
                            shape = CircleShape,
                            contentPadding = PaddingValues(horizontal = 12.dp, vertical = 10.dp),
                            modifier = Modifier
                                .weight(1f)
                                .heightIn(min = 48.dp)
                        ) {
                            Text(
                                text = "বাতিল",
                                maxLines = 1,
                                softWrap = false,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                        Button(
                            onClick = {
                                hapticTap()
                                onAcceptIncoming()
                            },
                            shape = CircleShape,
                            contentPadding = PaddingValues(horizontal = 12.dp, vertical = 10.dp),
                            modifier = Modifier
                                .weight(1f)
                                .heightIn(min = 48.dp)
                                .expressivePress()
                        ) {
                            Icon(
                                imageVector = JholokIcons.Check,
                                contentDescription = null,
                                modifier = Modifier.size(16.dp)
                            )
                            Spacer(modifier = Modifier.width(6.dp))
                            Text(
                                text = "গ্রহণ করুন",
                                maxLines = 1,
                                softWrap = false,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun SessionMetricPill(
    label: String,
    value: String,
    modifier: Modifier = Modifier
) {
    val colorScheme = MaterialTheme.colorScheme
    Surface(
        shape = RoundedCornerShape(JholokRadii.Large),
        color = colorScheme.surfaceContainerLowest.copy(alpha = 0.85f),
        modifier = modifier
    ) {
        Column(
            modifier = Modifier.padding(horizontal = 10.dp, vertical = 9.dp),
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            Text(
                text = label,
                style = MaterialTheme.typography.labelSmall,
                color = colorScheme.onSurfaceVariant
            )
            Text(
                text = value,
                style = MaterialTheme.typography.titleSmall.tabularNums(),
                fontWeight = FontWeight.Bold,
                color = colorScheme.onSurface,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        }
    }
}
