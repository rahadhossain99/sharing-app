package com.jholok.share.ui.screens

import android.view.HapticFeedbackConstants
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearWavyProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import android.graphics.Bitmap
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import coil.compose.AsyncImage
import coil.request.ImageRequest
import com.jholok.share.media.rememberApkIcon
import com.jholok.share.media.rememberVideoThumbnail
import com.jholok.share.model.EngineSnapshot
import com.jholok.share.model.FileCategory
import com.jholok.share.model.TransferDirection
import com.jholok.share.model.TransferItem
import com.jholok.share.model.TransferStatus
import com.jholok.share.model.VaultFilter
import com.jholok.share.ui.components.AnimatedTransferBadge
import com.jholok.share.ui.components.LiveSpeedSparkline
import com.jholok.share.ui.components.expressivePress
import com.jholok.share.ui.icons.JholokIcons
import com.jholok.share.ui.theme.JholokRadii
import com.jholok.share.ui.theme.JholokThemeExtras
import com.jholok.share.ui.theme.connectedGroupShape
import com.jholok.share.ui.theme.formatBytes
import com.jholok.share.ui.theme.formatEta
import com.jholok.share.ui.theme.formatSpeed
import com.jholok.share.ui.theme.tabularNums

@OptIn(ExperimentalMaterial3ExpressiveApi::class, ExperimentalFoundationApi::class)
@Composable
fun TransfersScreen(
    snapshot: EngineSnapshot,
    hapticsEnabled: Boolean,
    onOpenItem: (TransferItem) -> Unit,
    onOpenGallery: () -> Unit,
    onGoToFiles: () -> Unit,
    onReshareItems: (List<TransferItem>) -> Unit,
    onRemoveItem: (itemId: String, deleteFromDevice: Boolean) -> Unit,
    onRemoveItems: (itemIds: Set<String>, deleteFromDevice: Boolean) -> Unit,
    onCancelTransfer: (String) -> Unit,
    onTapFeedback: () -> Unit
) {
    val colorScheme = MaterialTheme.colorScheme
    val extras = JholokThemeExtras.colors
    val view = LocalView.current
    val navBarBottomPadding = WindowInsets.navigationBars.asPaddingValues().calculateBottomPadding()

    var activeFilter by rememberSaveable { mutableStateOf(VaultFilter.ALL) }
    var searchQuery by rememberSaveable { mutableStateOf("") }
    var selectedVaultIds by remember { mutableStateOf(setOf<String>()) }
    var previewItem by remember { mutableStateOf<TransferItem?>(null) }
    var pendingDeleteSingle by remember { mutableStateOf<TransferItem?>(null) }
    var pendingDeleteBatch by remember { mutableStateOf(false) }

    val filteredHistory = remember(snapshot.historyTransfers, activeFilter, searchQuery) {
        val q = searchQuery.trim()
        snapshot.historyTransfers.filter { item ->
            val matchesFilter = when (activeFilter) {
                VaultFilter.ALL -> true
                VaultFilter.RECEIVED -> item.direction == TransferDirection.RECEIVING
                VaultFilter.SENT -> item.direction == TransferDirection.SENDING
                VaultFilter.PHOTOS -> item.category == FileCategory.PHOTOS
                VaultFilter.VIDEOS -> item.category == FileCategory.VIDEOS
                VaultFilter.AUDIO -> item.category == FileCategory.AUDIO
                VaultFilter.DOCS -> item.category == FileCategory.DOCS
                VaultFilter.APPS -> item.category == FileCategory.APPS
                VaultFilter.ARCHIVES -> item.category == FileCategory.ARCHIVES
            }
            val matchesSearch = q.isEmpty() ||
                item.fileName.contains(q, ignoreCase = true) ||
                item.peerName.contains(q, ignoreCase = true)
            matchesFilter && matchesSearch
        }.distinctBy { it.id }
    }

    fun hapticTap() {
        if (hapticsEnabled) view.performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK)
        onTapFeedback()
    }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(colorScheme.background)
            .imePadding()
    ) {
        LazyColumn(
            modifier = Modifier.fillMaxSize(),
            contentPadding = PaddingValues(start = 18.dp, end = 18.dp, top = 12.dp, bottom = 148.dp + navBarBottomPadding),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            // Header + Quick Actions (Send Files & Open Gallery)
            item {
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Column {
                        Text(
                            text = "ট্রান্সফার ও ভল্ট",
                            style = MaterialTheme.typography.headlineSmall,
                            color = colorScheme.onSurface
                        )
                        Text(
                            text = "রিসিভ করা ছবি, ভিডিও ও ফাইল প্রিভিউ করুন — এক ট্যাপে পাঠান বা গ্যালারিতে খুলুন",
                            style = MaterialTheme.typography.bodySmall,
                            color = colorScheme.onSurfaceVariant
                        )
                    }
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        FilledTonalButton(
                            onClick = {
                                hapticTap()
                                onGoToFiles()
                            },
                            shape = CircleShape,
                            contentPadding = PaddingValues(horizontal = 12.dp, vertical = 10.dp),
                            modifier = Modifier
                                .weight(1f)
                                .heightIn(min = 48.dp)
                                .expressivePress()
                        ) {
                            Icon(
                                imageVector = JholokIcons.Send,
                                contentDescription = null,
                                modifier = Modifier.size(16.dp)
                            )
                            Spacer(modifier = Modifier.width(6.dp))
                            Text(
                                text = "ফাইল পাঠান",
                                style = MaterialTheme.typography.labelLarge,
                                maxLines = 1,
                                softWrap = false,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                        OutlinedButton(
                            onClick = {
                                hapticTap()
                                onOpenGallery()
                            },
                            shape = CircleShape,
                            contentPadding = PaddingValues(horizontal = 12.dp, vertical = 10.dp),
                            modifier = Modifier
                                .weight(1f)
                                .heightIn(min = 48.dp)
                                .expressivePress()
                        ) {
                            Icon(
                                imageVector = JholokIcons.Gallery,
                                contentDescription = null,
                                modifier = Modifier.size(16.dp)
                            )
                            Spacer(modifier = Modifier.width(6.dp))
                            Text(
                                text = "গ্যালারি খুলুন",
                                style = MaterialTheme.typography.labelLarge,
                                maxLines = 1,
                                softWrap = false,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                    }
                }
            }

            // Live Throughput Sparkline + Active Transfers Card
            if (snapshot.activeTransfers.isNotEmpty() || snapshot.currentSpeedBytesPerSec > 0L) {
                item {
                    Surface(
                        shape = RoundedCornerShape(JholokRadii.ExtraLarge),
                        color = colorScheme.surfaceContainer,
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(16.dp),
                            verticalArrangement = Arrangement.spacedBy(12.dp)
                        ) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Column {
                                    Text(
                                        text = "লাইভ অফলাইন গতি",
                                        style = MaterialTheme.typography.labelMedium,
                                        color = colorScheme.onSurfaceVariant
                                    )
                                    Text(
                                        text = formatSpeed(snapshot.currentSpeedBytesPerSec),
                                        style = MaterialTheme.typography.headlineSmall.tabularNums(),
                                        fontWeight = FontWeight.Bold,
                                        color = colorScheme.primary
                                    )
                                }
                                Surface(
                                    shape = CircleShape,
                                    color = colorScheme.primaryContainer
                                ) {
                                    Text(
                                        text = "সর্বোচ্চ ${formatSpeed(snapshot.peakSpeedBytesPerSec)}",
                                        style = MaterialTheme.typography.labelSmall.tabularNums(),
                                        color = colorScheme.onPrimaryContainer,
                                        modifier = Modifier.padding(horizontal = 10.dp, vertical = 5.dp)
                                    )
                                }
                            }

                            LiveSpeedSparkline(
                                samples = snapshot.speedSamples,
                                lineColor = colorScheme.primary,
                                fillColor = extras.accentColor,
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .height(64.dp)
                            )

                            snapshot.activeTransfers.forEach { item ->
                                ActiveTransferRow(
                                    item = item,
                                    onCancel = {
                                        hapticTap()
                                        onCancelTransfer(item.id)
                                    }
                                )
                            }
                        }
                    }
                }
            }

            // Vault Search Bar
            item {
                OutlinedTextField(
                    value = searchQuery,
                    onValueChange = { searchQuery = it },
                    placeholder = { Text("রিসিভ বা পাঠানো ফাইল খুঁজুন…") },
                    leadingIcon = {
                        Icon(
                            imageVector = JholokIcons.Search,
                            contentDescription = "খুঁজুন",
                            modifier = Modifier.size(18.dp)
                        )
                    },
                    trailingIcon = {
                        if (searchQuery.isNotEmpty()) {
                            Icon(
                                imageVector = JholokIcons.Close,
                                contentDescription = "মুছুন",
                                modifier = Modifier
                                    .size(18.dp)
                                    .clickable { searchQuery = "" }
                            )
                        }
                    },
                    singleLine = true,
                    shape = RoundedCornerShape(JholokRadii.LargeIncreased),
                    modifier = Modifier.fillMaxWidth()
                )
            }

            // 9 Expressive Vault Filter Chips
            item {
                LazyRow(
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    items(VaultFilter.entries) { filter ->
                        val selected = filter == activeFilter
                        Surface(
                            shape = CircleShape,
                            color = if (selected) colorScheme.primary else colorScheme.surfaceContainer,
                            modifier = Modifier
                                .expressivePress()
                                .clip(CircleShape)
                                .clickable {
                                    hapticTap()
                                    activeFilter = filter
                                }
                        ) {
                            Text(
                                text = filter.labelBn,
                                style = MaterialTheme.typography.labelLarge,
                                color = if (selected) colorScheme.onPrimary else colorScheme.onSurface,
                                modifier = Modifier.padding(horizontal = 14.dp, vertical = 8.dp)
                            )
                        }
                    }
                }
            }

            // Multi-select status bar if active
            if (selectedVaultIds.isNotEmpty()) {
                item {
                    Surface(
                        shape = RoundedCornerShape(JholokRadii.Large),
                        color = colorScheme.primaryContainer,
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 14.dp, vertical = 10.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween
                        ) {
                            Text(
                                text = "${selectedVaultIds.size}টি আইটেম বাছাই হয়েছে",
                                style = MaterialTheme.typography.labelLarge.tabularNums(),
                                color = colorScheme.onPrimaryContainer
                            )
                            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                Button(
                                    onClick = {
                                        hapticTap()
                                        val items = snapshot.historyTransfers.filter { it.id in selectedVaultIds }
                                        onReshareItems(items)
                                        selectedVaultIds = emptySet()
                                    },
                                    shape = CircleShape,
                                    contentPadding = PaddingValues(horizontal = 12.dp, vertical = 6.dp)
                                ) {
                                    Icon(
                                        imageVector = JholokIcons.Share,
                                        contentDescription = "আবার পাঠান",
                                        modifier = Modifier.size(14.dp)
                                    )
                                    Spacer(modifier = Modifier.width(4.dp))
                                    Text("আবার পাঠান", style = MaterialTheme.typography.labelMedium)
                                }

                                FilledTonalButton(
                                    onClick = {
                                        hapticTap()
                                        pendingDeleteBatch = true
                                    },
                                    shape = CircleShape,
                                    contentPadding = PaddingValues(horizontal = 12.dp, vertical = 6.dp)
                                ) {
                                    Icon(
                                        imageVector = JholokIcons.Trash,
                                        contentDescription = "মুছুন",
                                        modifier = Modifier.size(14.dp)
                                    )
                                }

                                TextButton(onClick = { selectedVaultIds = emptySet() }) {
                                    Text("বাতিল")
                                }
                            }
                        }
                    }
                }
            }

            // Vault List
            if (filteredHistory.isEmpty()) {
                item {
                    Surface(
                        shape = RoundedCornerShape(JholokRadii.ExtraLarge),
                        color = colorScheme.surfaceContainer,
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(32.dp),
                            horizontalAlignment = Alignment.CenterHorizontally,
                            verticalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            Icon(
                                imageVector = JholokIcons.Transfer,
                                contentDescription = null,
                                tint = colorScheme.primary.copy(alpha = 0.55f),
                                modifier = Modifier.size(40.dp)
                            )
                            Text(
                                text = "এই ফিল্টারে এখনো কোনো ফাইল নেই",
                                style = MaterialTheme.typography.titleMedium,
                                color = colorScheme.onSurface
                            )
                            Text(
                                text = "ফাইল রিসিভ বা পাঠালে সেগুলো এখানে স্থায়ীভাবে জমা থাকবে — যেকোনো সময় আবার শেয়ার করতে পারবেন।",
                                style = MaterialTheme.typography.bodySmall,
                                color = colorScheme.onSurfaceVariant
                            )
                        }
                    }
                }
            } else {
                itemsIndexed(
                    items = filteredHistory,
                    key = { _, it -> it.id },
                    contentType = { _, it -> it.category }
                ) { index, item ->
                    val isSelected = item.id in selectedVaultIds
                    val shape = connectedGroupShape(index, filteredHistory.size)

                    Surface(
                        shape = shape,
                        color = if (isSelected) colorScheme.primaryContainer else colorScheme.surfaceContainer,
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(shape)
                            .combinedClickable(
                                onClick = {
                                    if (selectedVaultIds.isNotEmpty()) {
                                        hapticTap()
                                        selectedVaultIds = if (isSelected) {
                                            selectedVaultIds - item.id
                                        } else {
                                            selectedVaultIds + item.id
                                        }
                                    } else {
                                        hapticTap()
                                        previewItem = item
                                    }
                                },
                                onLongClick = {
                                    hapticTap()
                                    selectedVaultIds = if (isSelected) {
                                        selectedVaultIds - item.id
                                    } else {
                                        selectedVaultIds + item.id
                                    }
                                }
                            )
                    ) {
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 14.dp, vertical = 12.dp),
                            verticalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(12.dp)
                            ) {
                                VaultThumbnailPreview(
                                    item = item,
                                    size = 54.dp,
                                    accentContainer = if (item.direction == TransferDirection.RECEIVING) {
                                        extras.successContainer
                                    } else {
                                        colorScheme.primaryContainer
                                    },
                                    accentTint = if (item.direction == TransferDirection.RECEIVING) {
                                        extras.onSuccessContainer
                                    } else {
                                        colorScheme.primary
                                    }
                                )

                                Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                                    Text(
                                        text = item.fileName,
                                        style = MaterialTheme.typography.titleSmall,
                                        fontWeight = FontWeight.SemiBold,
                                        color = colorScheme.onSurface,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                    val dirLabel = if (item.direction == TransferDirection.RECEIVING) "রিসিভ" else "পাঠানো"
                                    val statusLabel = when (item.status) {
                                        TransferStatus.COMPLETED -> "সম্পন্ন"
                                        TransferStatus.CANCELLED -> "বাতিল"
                                        TransferStatus.FAILED -> "ব্যর্থ"
                                        else -> dirLabel
                                    }
                                    Row(
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                                    ) {
                                        Surface(
                                            shape = CircleShape,
                                            color = if (item.direction == TransferDirection.RECEIVING) {
                                                extras.successContainer
                                            } else {
                                                colorScheme.primaryContainer
                                            }
                                        ) {
                                            Text(
                                                text = dirLabel,
                                                style = MaterialTheme.typography.labelSmall,
                                                fontWeight = FontWeight.SemiBold,
                                                color = if (item.direction == TransferDirection.RECEIVING) {
                                                    extras.onSuccessContainer
                                                } else {
                                                    colorScheme.onPrimaryContainer
                                                },
                                                modifier = Modifier.padding(horizontal = 7.dp, vertical = 2.dp)
                                            )
                                        }
                                        Text(
                                            text = "${formatBytes(item.totalBytes)} • ${item.peerName} • $statusLabel",
                                            style = MaterialTheme.typography.labelSmall.tabularNums(),
                                            color = colorScheme.onSurfaceVariant,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis
                                        )
                                    }
                                }
                            }

                            // One-tap Action Row: Install/Open, Re-Share, Remove
                            val isApk = item.category == FileCategory.APPS ||
                                item.fileName.endsWith(".apk", ignoreCase = true) ||
                                item.savedPath?.endsWith(".apk", ignoreCase = true) == true
                            val canOpen = item.savedUri != null || !item.savedPath.isNullOrBlank()
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                // Primary action: Install for APKs, Re-Share for others
                                if (isApk && canOpen) {
                                    Surface(
                                        shape = CircleShape,
                                        color = colorScheme.primary,
                                        modifier = Modifier
                                            .expressivePress()
                                            .clip(CircleShape)
                                            .clickable {
                                                hapticTap()
                                                onOpenItem(item)
                                            }
                                    ) {
                                        Row(
                                            modifier = Modifier.padding(horizontal = 13.dp, vertical = 8.dp),
                                            verticalAlignment = Alignment.CenterVertically,
                                            horizontalArrangement = Arrangement.spacedBy(5.dp)
                                        ) {
                                            Icon(
                                                imageVector = JholokIcons.Download,
                                                contentDescription = "ইনস্টল",
                                                tint = colorScheme.onPrimary,
                                                modifier = Modifier.size(14.dp)
                                            )
                                            Text(
                                                text = "ইনস্টল",
                                                style = MaterialTheme.typography.labelMedium,
                                                color = colorScheme.onPrimary,
                                                maxLines = 1,
                                                softWrap = false
                                            )
                                        }
                                    }
                                    Surface(
                                        shape = CircleShape,
                                        color = colorScheme.surfaceContainerLowest,
                                        modifier = Modifier
                                            .expressivePress()
                                            .clip(CircleShape)
                                            .clickable {
                                                hapticTap()
                                                onReshareItems(listOf(item))
                                            }
                                    ) {
                                        Row(
                                            modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp),
                                            verticalAlignment = Alignment.CenterVertically,
                                            horizontalArrangement = Arrangement.spacedBy(5.dp)
                                        ) {
                                            Icon(
                                                imageVector = JholokIcons.Share,
                                                contentDescription = "পাঠান",
                                                tint = colorScheme.primary,
                                                modifier = Modifier.size(14.dp)
                                            )
                                            Text(
                                                text = "পাঠান",
                                                style = MaterialTheme.typography.labelMedium,
                                                color = colorScheme.onSurface,
                                                maxLines = 1,
                                                softWrap = false
                                            )
                                        }
                                    }
                                } else {
                                    Surface(
                                        shape = CircleShape,
                                        color = colorScheme.primary,
                                        modifier = Modifier
                                            .expressivePress()
                                            .clip(CircleShape)
                                            .clickable {
                                                hapticTap()
                                                onReshareItems(listOf(item))
                                            }
                                    ) {
                                        Row(
                                            modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp),
                                            verticalAlignment = Alignment.CenterVertically,
                                            horizontalArrangement = Arrangement.spacedBy(5.dp)
                                        ) {
                                            Icon(
                                                imageVector = JholokIcons.Share,
                                                contentDescription = "পাঠান",
                                                tint = colorScheme.onPrimary,
                                                modifier = Modifier.size(14.dp)
                                            )
                                            Text(
                                                text = "পাঠান",
                                                style = MaterialTheme.typography.labelMedium,
                                                color = colorScheme.onPrimary,
                                                maxLines = 1,
                                                softWrap = false
                                            )
                                        }
                                    }

                                    if (canOpen) {
                                        Surface(
                                            shape = CircleShape,
                                            color = colorScheme.surfaceContainerLowest,
                                            modifier = Modifier
                                                .expressivePress()
                                                .clip(CircleShape)
                                                .clickable {
                                                    hapticTap()
                                                    onOpenItem(item)
                                                }
                                        ) {
                                            Row(
                                                modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp),
                                                verticalAlignment = Alignment.CenterVertically,
                                                horizontalArrangement = Arrangement.spacedBy(5.dp)
                                            ) {
                                                Icon(
                                                    imageVector = JholokIcons.OpenExternal,
                                                    contentDescription = "খুলুন",
                                                    tint = colorScheme.primary,
                                                    modifier = Modifier.size(14.dp)
                                                )
                                                Text(
                                                    text = "খুলুন",
                                                    style = MaterialTheme.typography.labelMedium,
                                                    color = colorScheme.onSurface,
                                                    maxLines = 1,
                                                    softWrap = false
                                                )
                                            }
                                        }
                                    }
                                }

                                Spacer(modifier = Modifier.weight(1f))

                                Surface(
                                    shape = CircleShape,
                                    color = colorScheme.errorContainer.copy(alpha = 0.72f),
                                    modifier = Modifier
                                        .expressivePress()
                                        .clip(CircleShape)
                                        .clickable {
                                            hapticTap()
                                            pendingDeleteSingle = item
                                        }
                                ) {
                                    Row(
                                        modifier = Modifier.padding(horizontal = 11.dp, vertical = 8.dp),
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.spacedBy(4.dp)
                                    ) {
                                        Icon(
                                            imageVector = JholokIcons.Trash,
                                            contentDescription = "মুছুন",
                                            tint = colorScheme.onErrorContainer,
                                            modifier = Modifier.size(14.dp)
                                        )
                                        Text(
                                            text = "মুছুন",
                                            style = MaterialTheme.typography.labelMedium,
                                            color = colorScheme.onErrorContainer,
                                            maxLines = 1,
                                            softWrap = false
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

    // Single Item Remove Dialog (List Only vs Delete From Device)
    pendingDeleteSingle?.let { item ->
        AlertDialog(
            onDismissRequest = { pendingDeleteSingle = null },
            title = { Text("ফাইলটি কীভাবে মুছবেন?") },
            text = {
                Text("\"${item.fileName}\" শুধু ঝলকের তালিকা থেকে সরাবেন, নাকি ফোনের স্টোরেজ থেকেও মুছে ফেলবেন?")
            },
            confirmButton = {
                Button(
                    onClick = {
                        onRemoveItem(item.id, true)
                        pendingDeleteSingle = null
                    },
                    colors = ButtonDefaults.buttonColors(
                        containerColor = colorScheme.error,
                        contentColor = colorScheme.onError
                    )
                ) {
                    Text("ফোন থেকেও মুছুন")
                }
            },
            dismissButton = {
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    OutlinedButton(
                        onClick = {
                            onRemoveItem(item.id, false)
                            pendingDeleteSingle = null
                        }
                    ) {
                        Text("শুধু তালিকা")
                    }
                    TextButton(onClick = { pendingDeleteSingle = null }) {
                        Text("বাতিল")
                    }
                }
            }
        )
    }

    // Batch Remove Dialog
    if (pendingDeleteBatch) {
        AlertDialog(
            onDismissRequest = { pendingDeleteBatch = false },
            title = { Text("${selectedVaultIds.size}টি আইটেম মুছবেন?") },
            text = { Text("বাছাই করা আইটেমগুলো শুধু তালিকা থেকে সরাবেন নাকি ফোন থেকেও ডিলিট করবেন?") },
            confirmButton = {
                Button(
                    onClick = {
                        onRemoveItems(selectedVaultIds, true)
                        selectedVaultIds = emptySet()
                        pendingDeleteBatch = false
                    },
                    colors = ButtonDefaults.buttonColors(
                        containerColor = colorScheme.error,
                        contentColor = colorScheme.onError
                    )
                ) {
                    Text("ফোন থেকেও মুছুন")
                }
            },
            dismissButton = {
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    OutlinedButton(
                        onClick = {
                            onRemoveItems(selectedVaultIds, false)
                            selectedVaultIds = emptySet()
                            pendingDeleteBatch = false
                        }
                    ) {
                        Text("শুধু তালিকা")
                    }
                    TextButton(onClick = { pendingDeleteBatch = false }) {
                        Text("বাতিল")
                    }
                }
            }
        )
    }

    // Lightweight In-App Media & File Preview Modal
    previewItem?.let { item ->
        VaultPreviewDialog(
            item = item,
            onDismiss = { previewItem = null },
            onOpenItem = {
                previewItem = null
                onOpenItem(item)
            },
            onOpenGallery = {
                previewItem = null
                onOpenGallery()
            },
            onReshare = {
                previewItem = null
                onReshareItems(listOf(item))
            },
            onRequestDelete = {
                previewItem = null
                pendingDeleteSingle = item
            },
            onTapFeedback = { hapticTap() }
        )
    }
}

@Composable
private fun VaultThumbnailPreview(
    item: TransferItem,
    size: Dp,
    accentContainer: Color,
    accentTint: Color,
    cornerRadius: Dp = 14.dp
) {
    val context = LocalContext.current
    val shape = RoundedCornerShape(cornerRadius)
    Box(
        modifier = Modifier
            .size(size)
            .clip(shape)
            .background(accentContainer),
        contentAlignment = Alignment.Center
    ) {
        when {
            item.category == FileCategory.PHOTOS && item.savedUri != null -> {
                val thumbRequest = remember(item.savedUri) {
                    ImageRequest.Builder(context)
                        .data(item.savedUri)
                        .size(160, 160)
                        .bitmapConfig(Bitmap.Config.RGB_565)
                        .crossfade(false)
                        .build()
                }
                AsyncImage(
                    model = thumbRequest,
                    contentDescription = item.fileName,
                    contentScale = ContentScale.Crop,
                    modifier = Modifier.fillMaxSize()
                )
            }

            item.category == FileCategory.VIDEOS && item.savedUri != null -> {
                val thumb = rememberVideoThumbnail(item.savedUri)
                if (thumb != null) {
                    Image(
                        bitmap = thumb,
                        contentDescription = item.fileName,
                        contentScale = ContentScale.Crop,
                        modifier = Modifier.fillMaxSize()
                    )
                    Box(
                        modifier = Modifier
                            .size(22.dp)
                            .clip(CircleShape)
                            .background(Color.Black.copy(alpha = 0.56f)),
                        contentAlignment = Alignment.Center
                    ) {
                        Icon(
                            imageVector = JholokIcons.Play,
                            contentDescription = "ভিডিও",
                            tint = Color.White,
                            modifier = Modifier.size(12.dp)
                        )
                    }
                } else {
                    Icon(
                        imageVector = JholokIcons.Video,
                        contentDescription = null,
                        tint = accentTint,
                        modifier = Modifier.size(size * 0.42f)
                    )
                }
            }

            item.category == FileCategory.APPS && !item.savedPath.isNullOrBlank() -> {
                val apkIcon = rememberApkIcon(item.savedPath)
                if (apkIcon != null) {
                    Image(
                        bitmap = apkIcon,
                        contentDescription = item.fileName,
                        contentScale = ContentScale.Fit,
                        modifier = Modifier
                            .fillMaxSize()
                            .padding(6.dp)
                    )
                } else {
                    Icon(
                        imageVector = JholokIcons.Apps,
                        contentDescription = null,
                        tint = accentTint,
                        modifier = Modifier.size(size * 0.42f)
                    )
                }
            }

            else -> {
                Icon(
                    imageVector = vaultCategoryIcon(item.category),
                    contentDescription = null,
                    tint = accentTint,
                    modifier = Modifier.size(size * 0.42f)
                )
            }
        }
    }
}

@Composable
private fun VaultPreviewDialog(
    item: TransferItem,
    onDismiss: () -> Unit,
    onOpenItem: () -> Unit,
    onOpenGallery: () -> Unit,
    onReshare: () -> Unit,
    onRequestDelete: () -> Unit,
    onTapFeedback: () -> Unit
) {
    val context = LocalContext.current
    val colorScheme = MaterialTheme.colorScheme
    val extras = JholokThemeExtras.colors
    val isMedia = item.category == FileCategory.PHOTOS || item.category == FileCategory.VIDEOS
    val isApk = item.category == FileCategory.APPS ||
        item.fileName.endsWith(".apk", ignoreCase = true) ||
        item.savedPath?.endsWith(".apk", ignoreCase = true) == true
    val canOpen = item.savedUri != null || !item.savedPath.isNullOrBlank()
    val dirLabel = if (item.direction == TransferDirection.RECEIVING) "রিসিভ" else "পাঠানো"
    val statusLabel = when (item.status) {
        TransferStatus.COMPLETED -> "সম্পন্ন"
        TransferStatus.CANCELLED -> "বাতিল"
        TransferStatus.FAILED -> "ব্যর্থ"
        else -> dirLabel
    }

    Dialog(onDismissRequest = onDismiss) {
        Surface(
            shape = RoundedCornerShape(JholokRadii.ExtraLarge),
            color = colorScheme.surfaceContainerLowest,
            tonalElevation = 6.dp,
            modifier = Modifier.fillMaxWidth()
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(20.dp),
                verticalArrangement = Arrangement.spacedBy(14.dp)
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        text = when {
                            isApk -> "অ্যাপ (APK) প্রিভিউ"
                            isMedia -> "মিডিয়া প্রিভিউ"
                            else -> "ফাইল তথ্য"
                        },
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.Bold,
                        color = colorScheme.onSurface
                    )
                    Surface(
                        shape = CircleShape,
                        color = colorScheme.surfaceContainerHigh,
                        modifier = Modifier
                            .clip(CircleShape)
                            .clickable {
                                onTapFeedback()
                                onDismiss()
                            }
                    ) {
                        Icon(
                            imageVector = JholokIcons.Close,
                            contentDescription = "বন্ধ করুন",
                            tint = colorScheme.onSurfaceVariant,
                            modifier = Modifier
                                .padding(8.dp)
                                .size(16.dp)
                        )
                    }
                }

                // Preview Canvas (concentric inner radius)
                val previewShape = RoundedCornerShape(JholokRadii.LargeIncreased)
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(min = 148.dp, max = 280.dp)
                        .clip(previewShape)
                        .background(colorScheme.surfaceContainer)
                        .clickable(enabled = canOpen) {
                            onTapFeedback()
                            onOpenItem()
                        },
                    contentAlignment = Alignment.Center
                ) {
                    when {
                        item.category == FileCategory.PHOTOS && item.savedUri != null -> {
                            val previewRequest = remember(item.savedUri) {
                                ImageRequest.Builder(context)
                                    .data(item.savedUri)
                                    .size(1080, 1080)
                                    .crossfade(120)
                                    .build()
                            }
                            AsyncImage(
                                model = previewRequest,
                                contentDescription = item.fileName,
                                contentScale = ContentScale.Fit,
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .heightIn(max = 280.dp)
                            )
                        }

                        item.category == FileCategory.VIDEOS && item.savedUri != null -> {
                            val thumb = rememberVideoThumbnail(item.savedUri)
                            if (thumb != null) {
                                Image(
                                    bitmap = thumb,
                                    contentDescription = item.fileName,
                                    contentScale = ContentScale.Crop,
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .aspectRatio(16f / 10f)
                                )
                            }
                            Surface(
                                shape = CircleShape,
                                color = Color.Black.copy(alpha = 0.62f)
                            ) {
                                Icon(
                                    imageVector = JholokIcons.Play,
                                    contentDescription = "ভিডিও চালান",
                                    tint = Color.White,
                                    modifier = Modifier
                                        .padding(14.dp)
                                        .size(26.dp)
                                )
                            }
                        }

                        else -> {
                            Column(
                                horizontalAlignment = Alignment.CenterHorizontally,
                                verticalArrangement = Arrangement.spacedBy(8.dp),
                                modifier = Modifier.padding(24.dp)
                            ) {
                                VaultThumbnailPreview(
                                    item = item,
                                    size = 72.dp,
                                    accentContainer = if (item.direction == TransferDirection.RECEIVING) {
                                        extras.successContainer
                                    } else {
                                        colorScheme.primaryContainer
                                    },
                                    accentTint = if (item.direction == TransferDirection.RECEIVING) {
                                        extras.onSuccessContainer
                                    } else {
                                        colorScheme.primary
                                    },
                                    cornerRadius = 20.dp
                                )
                                Text(
                                    text = statusLabel,
                                    style = MaterialTheme.typography.labelMedium,
                                    color = colorScheme.onSurfaceVariant
                                )
                            }
                        }
                    }
                }

                // File Name & Meta
                Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Text(
                        text = item.fileName,
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.SemiBold,
                        color = colorScheme.onSurface,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis
                    )
                    Text(
                        text = "$dirLabel • ${formatBytes(item.totalBytes)} • ${item.peerName} • $statusLabel",
                        style = MaterialTheme.typography.labelSmall.tabularNums(),
                        color = colorScheme.onSurfaceVariant
                    )
                }

                // Primary Actions Row (zero clipping/wrapping!)
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    if (isApk && canOpen) {
                        Button(
                            onClick = {
                                onTapFeedback()
                                onOpenItem()
                            },
                            shape = CircleShape,
                            contentPadding = PaddingValues(horizontal = 12.dp, vertical = 10.dp),
                            modifier = Modifier
                                .weight(1f)
                                .heightIn(min = 48.dp)
                                .expressivePress()
                        ) {
                            Icon(
                                imageVector = JholokIcons.Download,
                                contentDescription = null,
                                modifier = Modifier.size(16.dp)
                            )
                            Spacer(modifier = Modifier.width(6.dp))
                            Text(
                                text = "ইনস্টল",
                                maxLines = 1,
                                softWrap = false,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                        FilledTonalButton(
                            onClick = {
                                onTapFeedback()
                                onReshare()
                            },
                            shape = CircleShape,
                            contentPadding = PaddingValues(horizontal = 12.dp, vertical = 10.dp),
                            modifier = Modifier
                                .weight(1f)
                                .heightIn(min = 48.dp)
                                .expressivePress()
                        ) {
                            Icon(
                                imageVector = JholokIcons.Share,
                                contentDescription = null,
                                modifier = Modifier.size(16.dp)
                            )
                            Spacer(modifier = Modifier.width(6.dp))
                            Text(
                                text = "পাঠান",
                                maxLines = 1,
                                softWrap = false,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                    } else {
                        Button(
                            onClick = {
                                onTapFeedback()
                                onReshare()
                            },
                            shape = CircleShape,
                            contentPadding = PaddingValues(horizontal = 12.dp, vertical = 10.dp),
                            modifier = Modifier
                                .weight(1f)
                                .heightIn(min = 48.dp)
                                .expressivePress()
                        ) {
                            Icon(
                                imageVector = JholokIcons.Share,
                                contentDescription = null,
                                modifier = Modifier.size(16.dp)
                            )
                            Spacer(modifier = Modifier.width(6.dp))
                            Text(
                                text = "পাঠান",
                                maxLines = 1,
                                softWrap = false,
                                overflow = TextOverflow.Ellipsis
                            )
                        }

                        if (canOpen) {
                            FilledTonalButton(
                                onClick = {
                                    onTapFeedback()
                                    onOpenItem()
                                },
                                shape = CircleShape,
                                contentPadding = PaddingValues(horizontal = 12.dp, vertical = 10.dp),
                                modifier = Modifier
                                    .weight(1f)
                                    .heightIn(min = 48.dp)
                                    .expressivePress()
                            ) {
                                Icon(
                                    imageVector = if (isMedia) JholokIcons.Gallery else JholokIcons.OpenExternal,
                                    contentDescription = null,
                                    modifier = Modifier.size(16.dp)
                                )
                                Spacer(modifier = Modifier.width(6.dp))
                                Text(
                                    text = if (isMedia) "গ্যালারি" else "খুলুন",
                                    maxLines = 1,
                                    softWrap = false,
                                    overflow = TextOverflow.Ellipsis
                                )
                            }
                        }
                    }
                }

                // Secondary Actions Row
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    if (isMedia) {
                        OutlinedButton(
                            onClick = {
                                onTapFeedback()
                                onOpenGallery()
                            },
                            shape = CircleShape,
                            contentPadding = PaddingValues(horizontal = 12.dp, vertical = 8.dp),
                            modifier = Modifier
                                .weight(1f)
                                .heightIn(min = 44.dp)
                        ) {
                            Text(
                                text = "সব গ্যালারি দেখুন",
                                style = MaterialTheme.typography.labelMedium,
                                maxLines = 1,
                                softWrap = false,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                    }
                    TextButton(
                        onClick = {
                            onTapFeedback()
                            onRequestDelete()
                        },
                        modifier = if (isMedia) Modifier else Modifier.fillMaxWidth()
                    ) {
                        Icon(
                            imageVector = JholokIcons.Trash,
                            contentDescription = null,
                            tint = colorScheme.error,
                            modifier = Modifier.size(15.dp)
                        )
                        Spacer(modifier = Modifier.width(4.dp))
                        Text(
                            text = "মুছুন",
                            color = colorScheme.error,
                            maxLines = 1,
                            softWrap = false,
                            textAlign = TextAlign.Center
                        )
                    }
                }
            }
        }
    }
}

@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
private fun ActiveTransferRow(
    item: TransferItem,
    onCancel: () -> Unit
) {
    val colorScheme = MaterialTheme.colorScheme
    val progress = if (item.totalBytes > 0L) {
        (item.transferredBytes.toFloat() / item.totalBytes.toFloat()).coerceIn(0f, 1f)
    } else 0f
    val percent = (progress * 100f).toInt().coerceIn(0, 100)
    val remainingBytes = (item.totalBytes - item.transferredBytes).coerceAtLeast(0L)
    val etaSec = if (item.speedBytesPerSec > 0L) remainingBytes / item.speedBytesPerSec else 0L

    Surface(
        shape = RoundedCornerShape(JholokRadii.Large),
        color = colorScheme.surfaceContainerLowest,
        modifier = Modifier.fillMaxWidth()
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(12.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                if (item.savedUri != null &&
                    (item.category == FileCategory.PHOTOS || item.category == FileCategory.VIDEOS)
                ) {
                    VaultThumbnailPreview(
                        item = item,
                        size = 42.dp,
                        accentContainer = colorScheme.primaryContainer,
                        accentTint = colorScheme.primary,
                        cornerRadius = 12.dp
                    )
                } else {
                    AnimatedTransferBadge(
                        isSending = item.direction == TransferDirection.SENDING,
                        color = colorScheme.primary
                    )
                }
                Column(modifier = Modifier.weight(1f)) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            text = item.fileName,
                            style = MaterialTheme.typography.titleSmall,
                            fontWeight = FontWeight.SemiBold,
                            color = colorScheme.onSurface,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.weight(1f)
                        )
                        Spacer(modifier = Modifier.width(6.dp))
                        Text(
                            text = "$percent%",
                            style = MaterialTheme.typography.labelMedium.tabularNums(),
                            fontWeight = FontWeight.Bold,
                            color = colorScheme.primary
                        )
                    }
                    Text(
                        text = "${formatBytes(item.transferredBytes)} / ${formatBytes(item.totalBytes)} • ${formatSpeed(item.speedBytesPerSec)} • ${formatEta(etaSec)}",
                        style = MaterialTheme.typography.labelSmall.tabularNums(),
                        color = colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
                Surface(
                    shape = CircleShape,
                    color = colorScheme.errorContainer,
                    modifier = Modifier
                        .clip(CircleShape)
                        .clickable { onCancel() }
                ) {
                    Icon(
                        imageVector = JholokIcons.Close,
                        contentDescription = "বাতিল",
                        tint = colorScheme.onErrorContainer,
                        modifier = Modifier
                            .padding(8.dp)
                            .size(16.dp)
                    )
                }
            }

            LinearWavyProgressIndicator(
                progress = { progress },
                color = colorScheme.primary,
                trackColor = colorScheme.surfaceContainerHigh,
                modifier = Modifier.fillMaxWidth()
            )
        }
    }
}

private fun vaultCategoryIcon(cat: FileCategory) = when (cat) {
    FileCategory.PHOTOS -> JholokIcons.Photo
    FileCategory.VIDEOS -> JholokIcons.Video
    FileCategory.AUDIO -> JholokIcons.Audio
    FileCategory.DOCS -> JholokIcons.Document
    FileCategory.APPS -> JholokIcons.Apps
    FileCategory.ARCHIVES -> JholokIcons.Archive
}
