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
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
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
    onOpenWifiPanel: () -> Unit,
    onRefreshRadar: () -> Unit,
    onConnectNearbyPeer: (NearbyPeer) -> Unit,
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
        // Brand Header Row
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
                            text = "১০০% অফলাইন • পিওর রাডার শেয়ার",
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

        // Main Area: Connected Hero OR Pure Dual-Radar Discovery (Zero QR / Zero Mode Switch!)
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
                                        text = when (peer.mode) {
                                            ConnectionMode.WIFI_DIRECT -> "Wi-Fi Direct অফলাইন টানেল • দুজনেই পাঠাতে পারবেন"
                                            ConnectionMode.HOTSPOT -> "অফলাইন হটস্পট টানেল • দুজনেই পাঠাতে পারবেন"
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
                                    Text("ফাইল, ভিডিও ও অ্যাপ পাঠান")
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
                    // =========================================================================
                    // ONE-SCREEN PURE DUAL-RADAR (Works with JUST Wi-Fi ON — Home or Outside!)
                    // =========================================================================
                    Surface(
                        shape = RoundedCornerShape(JholokRadii.ExtraLarge),
                        color = colorScheme.surfaceContainer,
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(22.dp),
                            horizontalAlignment = Alignment.CenterHorizontally,
                            verticalArrangement = Arrangement.spacedBy(14.dp)
                        ) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Column {
                                    Text(
                                        text = "অটো অফলাইন রাডার",
                                        style = MaterialTheme.typography.titleLarge,
                                        color = colorScheme.onSurface
                                    )
                                    Text(
                                        text = "আপনার ফোন: ${snapshot.localDeviceName}",
                                        style = MaterialTheme.typography.labelMedium,
                                        color = colorScheme.primary,
                                        fontWeight = FontWeight.SemiBold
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

                            // Big Animated Radar Pulse Rings
                            RadarPulseRings(
                                color = if (snapshot.isWifiEnabled) colorScheme.primary else colorScheme.outline,
                                modifier = Modifier.size(144.dp)
                            )

                            if (!snapshot.isWifiEnabled) {
                                Text(
                                    text = "রাডার চালু করতে শুধু ফোনের Wi-Fi সুইচ অন করুন (ইন্টারনেট বা রাউটার লাগবে না)",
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
                                    modifier = Modifier.expressivePress()
                                ) {
                                    Icon(
                                        imageVector = JholokIcons.Wifi,
                                        contentDescription = null,
                                        modifier = Modifier.size(18.dp)
                                    )
                                    Spacer(modifier = Modifier.width(8.dp))
                                    Text("Wi-Fi অন করুন")
                                }
                            } else {
                                Text(
                                    text = when {
                                        snapshot.connectionState == ConnectionState.CONNECTING ->
                                            snapshot.statusMessage ?: "অন্য ফোনের এক্সেপ্ট করার জন্য অপেক্ষা করছে…"
                                        snapshot.nearbyPeers.isNotEmpty() ->
                                            "${snapshot.nearbyPeers.size}টি কাছাকাছি ফোন পাওয়া গেছে — ট্যাপ করে কানেক্ট করুন"
                                        else ->
                                            "দুই ফোনে শুধু Wi-Fi অন রেখে ঝলক খুলুন — বাসায় বা বাইরে সব জায়গায় এখানে ফোন ভেসে উঠবে…"
                                    },
                                    style = MaterialTheme.typography.bodyMedium,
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

                            // Discovered Nearby Phones (Both Same Wi-Fi LAN + Wi-Fi Direct!)
                            if (snapshot.nearbyPeers.isNotEmpty()) {
                                Column(
                                    modifier = Modifier.fillMaxWidth(),
                                    verticalArrangement = Arrangement.spacedBy(2.dp)
                                ) {
                                    snapshot.nearbyPeers.forEachIndexed { idx, peer ->
                                        val shape = connectedGroupShape(idx, snapshot.nearbyPeers.size)
                                        val badgeLabel = if (peer.mode == ConnectionMode.WIFI_DIRECT) {
                                            "Wi-Fi Direct"
                                        } else {
                                            "একই Wi-Fi"
                                        }
                                        Surface(
                                            shape = shape,
                                            color = colorScheme.surfaceContainerLowest,
                                            modifier = Modifier
                                                .fillMaxWidth()
                                                .expressivePress()
                                                .clip(shape)
                                                .clickable {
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
                                                        modifier = Modifier
                                                            .size(44.dp)
                                                            .clip(CircleShape)
                                                            .background(colorScheme.primaryContainer),
                                                        contentAlignment = Alignment.Center
                                                    ) {
                                                        Icon(
                                                            imageVector = if (peer.mode == ConnectionMode.WIFI_DIRECT) {
                                                                JholokIcons.Hotspot
                                                            } else {
                                                                JholokIcons.Wifi
                                                            },
                                                            contentDescription = null,
                                                            tint = colorScheme.primary,
                                                            modifier = Modifier.size(20.dp)
                                                        )
                                                    }
                                                    Column {
                                                        Text(
                                                            text = peer.deviceName,
                                                            style = MaterialTheme.typography.titleMedium,
                                                            fontWeight = FontWeight.SemiBold,
                                                            color = colorScheme.onSurface,
                                                            maxLines = 1,
                                                            overflow = TextOverflow.Ellipsis
                                                        )
                                                        Text(
                                                            text = "$badgeLabel • ট্যাপ করে কানেক্ট করুন",
                                                            style = MaterialTheme.typography.labelSmall,
                                                            color = colorScheme.primary
                                                        )
                                                    }
                                                }
                                                Surface(
                                                    shape = CircleShape,
                                                    color = colorScheme.primary
                                                ) {
                                                    Text(
                                                        text = "কানেক্ট",
                                                        style = MaterialTheme.typography.labelLarge,
                                                        color = colorScheme.onPrimary,
                                                        modifier = Modifier.padding(horizontal = 14.dp, vertical = 8.dp)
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

    // Incoming Connection Request Dialog (Accept / Decline)
    snapshot.incomingRequest?.let { req ->
        AlertDialog(
            onDismissRequest = { onRejectIncoming() },
            title = {
                Text(
                    text = "কানেকশন অনুরোধ",
                    style = MaterialTheme.typography.titleLarge
                )
            },
            text = {
                Text(
                    text = "\"${req.deviceName}\" আপনার ফোনের সাথে অফলাইনে যুক্ত হতে চায়। গ্রহণ করলেই দুজনে ফাইল পাঠাতে পারবেন।",
                    style = MaterialTheme.typography.bodyMedium
                )
            },
            confirmButton = {
                Button(
                    onClick = {
                        hapticTap()
                        onAcceptIncoming()
                    },
                    shape = CircleShape
                ) {
                    Text("গ্রহণ করুন")
                }
            },
            dismissButton = {
                TextButton(
                    onClick = {
                        hapticTap()
                        onRejectIncoming()
                    }
                ) {
                    Text("বাতিল")
                }
            }
        )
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
