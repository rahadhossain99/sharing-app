package com.jholok.share.ui.screens

import android.view.HapticFeedbackConstants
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
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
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
import com.jholok.share.model.ConnectionMode
import com.jholok.share.model.ConnectionState
import com.jholok.share.model.EngineSnapshot
import com.jholok.share.model.NearbyPeer
import com.jholok.share.model.UserPrefs
import com.jholok.share.qr.StylizedQrCode
import com.jholok.share.ui.components.RadarPulseRings
import com.jholok.share.ui.components.expressivePress
import com.jholok.share.ui.icons.JholokIcons
import com.jholok.share.ui.theme.JholokRadii
import com.jholok.share.ui.theme.JholokThemeExtras
import com.jholok.share.ui.theme.connectedGroupShape
import com.jholok.share.ui.theme.formatBytes
import com.jholok.share.ui.theme.formatSpeed
import com.jholok.share.ui.theme.tabularNums

@Composable
fun ConnectScreen(
    snapshot: EngineSnapshot,
    prefs: UserPrefs,
    onOpenScanner: () -> Unit,
    onSwitchMode: (Boolean) -> Unit,
    onConnectNearbyPeer: (NearbyPeer) -> Unit,
    onOpenTextDrop: () -> Unit,
    onGoToFiles: () -> Unit,
    onDisconnect: () -> Unit,
    onTapFeedback: () -> Unit
) {
    val colorScheme = MaterialTheme.colorScheme
    val extras = JholokThemeExtras.colors
    val view = LocalView.current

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
        contentPadding = PaddingValues(start = 18.dp, end = 18.dp, top = 12.dp, bottom = 116.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp)
    ) {
        // Brand Header Row + Live Status Pill
        item {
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
                            text = "১০০% অফলাইন • বিদ্যুতের গতিতে শেয়ার",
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

        // TOP PROMINENT QR SCAN ACTION CARD (Visible on BOTH phones at top!)
        item {
            Surface(
                shape = RoundedCornerShape(JholokRadii.ExtraLarge),
                color = colorScheme.primary,
                modifier = Modifier
                    .fillMaxWidth()
                    .expressivePress()
                    .clip(RoundedCornerShape(JholokRadii.ExtraLarge))
                    .clickable {
                        hapticTap()
                        onOpenScanner()
                    }
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 20.dp, vertical = 18.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(14.dp),
                        modifier = Modifier.weight(1f)
                    ) {
                        Box(
                            modifier = Modifier
                                .size(50.dp)
                                .clip(RoundedCornerShape(18.dp))
                                .background(colorScheme.onPrimary.copy(alpha = 0.16f)),
                            contentAlignment = Alignment.Center
                        ) {
                            Icon(
                                imageVector = JholokIcons.QrScan,
                                contentDescription = "QR স্ক্যান",
                                tint = colorScheme.onPrimary,
                                modifier = Modifier.size(26.dp)
                            )
                        }
                        Column {
                            Text(
                                text = "অন্য ফোনের QR স্ক্যান করুন",
                                style = MaterialTheme.typography.titleMedium,
                                fontWeight = FontWeight.Bold,
                                color = colorScheme.onPrimary
                            )
                            Text(
                                text = "যেকোনো একটি ফোন স্ক্যান করলেই দুই ফোন অটোমেটিক কানেক্ট হবে",
                                style = MaterialTheme.typography.bodySmall,
                                color = colorScheme.onPrimary.copy(alpha = 0.86f)
                            )
                        }
                    }
                }
            }
        }

        // Main Connection Body: Connected Peer Hero OR QR + Mode Switcher
        item {
            AnimatedContent(
                targetState = snapshot.connectionState == ConnectionState.CONNECTED && snapshot.connectedPeer != null,
                transitionSpec = {
                    fadeIn(spring(stiffness = Spring.StiffnessMediumLow)) togetherWith
                        fadeOut(spring(stiffness = Spring.StiffnessMedium))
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
                                        text = if (peer.mode == ConnectionMode.HOTSPOT) {
                                            "অফলাইন হটস্পট টানেল • ${peer.ipAddress}"
                                        } else {
                                            "অফলাইন লোকাল Wi-Fi • ${peer.ipAddress}"
                                        },
                                        style = MaterialTheme.typography.bodySmall.tabularNums(),
                                        color = extras.onSuccessContainer.copy(alpha = 0.82f)
                                    )
                                }
                            }

                            // Session Throughput Metrics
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
                                        .height(50.dp)
                                        .expressivePress()
                                ) {
                                    Icon(
                                        imageVector = JholokIcons.Send,
                                        contentDescription = null,
                                        modifier = Modifier.size(18.dp)
                                    )
                                    Spacer(modifier = Modifier.width(8.dp))
                                    Text("ফাইল বেছে পাঠান")
                                }

                                FilledTonalButton(
                                    onClick = {
                                        hapticTap()
                                        onOpenTextDrop()
                                    },
                                    shape = RoundedCornerShape(JholokRadii.Large),
                                    modifier = Modifier
                                        .height(50.dp)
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
                    Column(verticalArrangement = Arrangement.spacedBy(14.dp)) {
                        // Offline Mode Switcher Pill (Offline Hotspot vs Same Wi-Fi)
                        Surface(
                            shape = RoundedCornerShape(JholokRadii.LargeIncreased),
                            color = colorScheme.surfaceContainer,
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(6.dp),
                                horizontalArrangement = Arrangement.spacedBy(6.dp)
                            ) {
                                ModeToggleSegment(
                                    selected = prefs.preferHotspotOffline,
                                    icon = JholokIcons.Hotspot,
                                    title = "অফলাইন হটস্পট",
                                    subtitle = "কোনো Wi-Fi ছাড়াই",
                                    onClick = {
                                        hapticTap()
                                        onSwitchMode(true)
                                    },
                                    modifier = Modifier.weight(1f)
                                )
                                ModeToggleSegment(
                                    selected = !prefs.preferHotspotOffline,
                                    icon = JholokIcons.Wifi,
                                    title = "একই Wi-Fi",
                                    subtitle = "সুপার LAN গতি",
                                    onClick = {
                                        hapticTap()
                                        onSwitchMode(false)
                                    },
                                    modifier = Modifier.weight(1f)
                                )
                            }
                        }

                        // Stylized QR Code Display Card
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
                                    Column {
                                        Text(
                                            text = "আপনার ফোনের QR কোড",
                                            style = MaterialTheme.typography.titleMedium,
                                            color = colorScheme.onSurface
                                        )
                                        Text(
                                            text = snapshot.localDeviceName,
                                            style = MaterialTheme.typography.bodySmall,
                                            color = colorScheme.primary,
                                            fontWeight = FontWeight.SemiBold
                                        )
                                    }
                                    Surface(
                                        shape = CircleShape,
                                        color = colorScheme.surfaceContainerHigh,
                                        modifier = Modifier
                                            .clip(CircleShape)
                                            .clickable {
                                                hapticTap()
                                                onSwitchMode(prefs.preferHotspotOffline)
                                            }
                                    ) {
                                        Icon(
                                            imageVector = JholokIcons.Refresh,
                                            contentDescription = "রিফ্রেশ QR",
                                            tint = colorScheme.primary,
                                            modifier = Modifier
                                                .padding(10.dp)
                                                .size(18.dp)
                                        )
                                    }
                                }

                                val qrPayload = snapshot.localQrPayload
                                Box(
                                    modifier = Modifier
                                        .size(236.dp)
                                        .clip(RoundedCornerShape(24.dp))
                                        .background(extras.qrBackground)
                                        .padding(10.dp),
                                    contentAlignment = Alignment.Center
                                ) {
                                    if (qrPayload != null && snapshot.connectionState != ConnectionState.STARTING_HOTSPOT) {
                                        StylizedQrCode(
                                            data = qrPayload.toJsonString(),
                                            foregroundColor = extras.qrForeground,
                                            accentColor = extras.accentColor,
                                            backgroundColor = extras.qrBackground,
                                            modifier = Modifier.fillMaxSize()
                                        )
                                    } else {
                                        Column(
                                            horizontalAlignment = Alignment.CenterHorizontally,
                                            verticalArrangement = Arrangement.spacedBy(10.dp)
                                        ) {
                                            CircularProgressIndicator(
                                                color = colorScheme.primary,
                                                strokeWidth = 3.dp,
                                                modifier = Modifier.size(34.dp)
                                            )
                                            Text(
                                                text = snapshot.statusMessage ?: "QR প্রস্তুত হচ্ছে…",
                                                style = MaterialTheme.typography.bodySmall,
                                                color = colorScheme.onSurfaceVariant,
                                                textAlign = TextAlign.Center
                                            )
                                        }
                                    }
                                }

                                if (qrPayload != null) {
                                    Text(
                                        text = if (qrPayload.mode == ConnectionMode.HOTSPOT) {
                                            "হটস্পট: ${qrPayload.ssid} • ${qrPayload.ip}:${qrPayload.port}"
                                        } else {
                                            "অফলাইন LAN: ${qrPayload.ip}:${qrPayload.port}"
                                        },
                                        style = MaterialTheme.typography.labelMedium.tabularNums(),
                                        color = colorScheme.onSurfaceVariant,
                                        textAlign = TextAlign.Center
                                    )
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
                            }
                        }
                    }
                }
            }
        }

        // OFFLINE NEARBY RADAR DISCOVERY SECTION
        if (snapshot.connectionState != ConnectionState.CONNECTED) {
            item {
                Surface(
                    shape = RoundedCornerShape(JholokRadii.ExtraLarge),
                    color = colorScheme.surfaceContainer,
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(18.dp),
                        verticalArrangement = Arrangement.spacedBy(12.dp)
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(12.dp)
                        ) {
                            RadarPulseRings(
                                color = colorScheme.primary,
                                modifier = Modifier.size(44.dp)
                            )
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    text = "অফলাইন রাডার (কাছাকাছি ফোন)",
                                    style = MaterialTheme.typography.titleMedium,
                                    color = colorScheme.onSurface
                                )
                                Text(
                                    text = if (snapshot.nearbyPeers.isEmpty()) {
                                        "একই Wi-Fi বা হটস্পটে থাকা ঝলক ফোন স্বয়ংক্রিয়ভাবে খুঁজছে…"
                                    } else {
                                        "${snapshot.nearbyPeers.size}টি ফোন পাওয়া গেছে • ট্যাপ করে কানেক্ট করুন"
                                    },
                                    style = MaterialTheme.typography.bodySmall,
                                    color = colorScheme.onSurfaceVariant
                                )
                            }
                        }

                        if (snapshot.nearbyPeers.isNotEmpty()) {
                            Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                                snapshot.nearbyPeers.forEachIndexed { idx, peer ->
                                    Surface(
                                        shape = connectedGroupShape(idx, snapshot.nearbyPeers.size),
                                        color = colorScheme.surfaceContainerLowest,
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .expressivePress()
                                            .clip(connectedGroupShape(idx, snapshot.nearbyPeers.size))
                                            .clickable {
                                                hapticTap()
                                                onConnectNearbyPeer(peer)
                                            }
                                    ) {
                                        Row(
                                            modifier = Modifier
                                                .fillMaxWidth()
                                                .padding(horizontal = 14.dp, vertical = 12.dp),
                                            verticalAlignment = Alignment.CenterVertically,
                                            horizontalArrangement = Arrangement.SpaceBetween
                                        ) {
                                            Row(
                                                verticalAlignment = Alignment.CenterVertically,
                                                horizontalArrangement = Arrangement.spacedBy(10.dp),
                                                modifier = Modifier.weight(1f)
                                            ) {
                                                Box(
                                                    modifier = Modifier
                                                        .size(38.dp)
                                                        .clip(CircleShape)
                                                        .background(colorScheme.primaryContainer),
                                                    contentAlignment = Alignment.Center
                                                ) {
                                                    Icon(
                                                        imageVector = JholokIcons.Bolt,
                                                        contentDescription = null,
                                                        tint = colorScheme.primary,
                                                        modifier = Modifier.size(18.dp)
                                                    )
                                                }
                                                Column {
                                                    Text(
                                                        text = peer.deviceName,
                                                        style = MaterialTheme.typography.titleSmall,
                                                        fontWeight = FontWeight.SemiBold,
                                                        color = colorScheme.onSurface
                                                    )
                                                    Text(
                                                        text = "${peer.ip}:${peer.port}",
                                                        style = MaterialTheme.typography.labelSmall.tabularNums(),
                                                        color = colorScheme.onSurfaceVariant
                                                    )
                                                }
                                            }
                                            Surface(
                                                shape = CircleShape,
                                                color = colorScheme.primary
                                            ) {
                                                Text(
                                                    text = "কানেক্ট",
                                                    style = MaterialTheme.typography.labelMedium,
                                                    color = colorScheme.onPrimary,
                                                    modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp)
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

@Composable
private fun ModeToggleSegment(
    selected: Boolean,
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    title: String,
    subtitle: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    val colorScheme = MaterialTheme.colorScheme
    Surface(
        shape = RoundedCornerShape(JholokRadii.Large),
        color = if (selected) colorScheme.primaryContainer else colorScheme.surfaceContainer,
        modifier = modifier
            .expressivePress()
            .clip(RoundedCornerShape(JholokRadii.Large))
            .clickable { onClick() }
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 12.dp, vertical = 11.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Icon(
                imageVector = icon,
                contentDescription = title,
                tint = if (selected) colorScheme.primary else colorScheme.onSurfaceVariant,
                modifier = Modifier.size(18.dp)
            )
            Column {
                Text(
                    text = title,
                    style = MaterialTheme.typography.labelLarge,
                    color = if (selected) colorScheme.onPrimaryContainer else colorScheme.onSurface,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                Text(
                    text = subtitle,
                    style = MaterialTheme.typography.labelSmall,
                    color = if (selected) colorScheme.primary else colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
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
