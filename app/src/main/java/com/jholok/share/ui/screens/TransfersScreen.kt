package com.jholok.share.ui.screens

import android.net.Uri
import android.view.HapticFeedbackConstants
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.ExperimentalFoundationApi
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
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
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
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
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
    onOpenFile: (Uri, String) -> Unit,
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
            // Header
            item {
                Column {
                    Text(
                        text = "ট্রান্সফার ও ভল্ট",
                        style = MaterialTheme.typography.headlineSmall,
                        color = colorScheme.onSurface
                    )
                    Text(
                        text = "রিসিভ করা সব ফাইল এখানে গুছিয়ে থাকবে — এক ট্যাপে আবার শেয়ার বা মুছুন",
                        style = MaterialTheme.typography.bodySmall,
                        color = colorScheme.onSurfaceVariant
                    )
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
                itemsIndexed(filteredHistory, key = { _, it -> it.id }) { index, item ->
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
                                        item.savedUri?.let { uri ->
                                            hapticTap()
                                            onOpenFile(uri, item.mimeType)
                                        }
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
                                Box(
                                    modifier = Modifier
                                        .size(42.dp)
                                        .clip(RoundedCornerShape(14.dp))
                                        .background(
                                            if (item.direction == TransferDirection.RECEIVING) {
                                                extras.successContainer
                                            } else {
                                                colorScheme.primaryContainer
                                            }
                                        ),
                                    contentAlignment = Alignment.Center
                                ) {
                                    Icon(
                                        imageVector = vaultCategoryIcon(item.category),
                                        contentDescription = null,
                                        tint = if (item.direction == TransferDirection.RECEIVING) {
                                            extras.onSuccessContainer
                                        } else {
                                            colorScheme.primary
                                        },
                                        modifier = Modifier.size(20.dp)
                                    )
                                }

                                Column(modifier = Modifier.weight(1f)) {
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
                                    Text(
                                        text = "$dirLabel • ${formatBytes(item.totalBytes)} • ${item.peerName} • $statusLabel",
                                        style = MaterialTheme.typography.labelSmall.tabularNums(),
                                        color = colorScheme.onSurfaceVariant,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                }
                            }

                            // One-tap Action Row: Re-Share, Open, Remove
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                // One-tap Re-Share (works both connected & offline via Android share sheet)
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
                                        modifier = Modifier.padding(horizontal = 12.dp, vertical = 7.dp),
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.spacedBy(5.dp)
                                    ) {
                                        Icon(
                                            imageVector = JholokIcons.Share,
                                            contentDescription = "আবার পাঠান",
                                            tint = colorScheme.onPrimary,
                                            modifier = Modifier.size(14.dp)
                                        )
                                        Text(
                                            text = "আবার পাঠান",
                                            style = MaterialTheme.typography.labelMedium,
                                            color = colorScheme.onPrimary
                                        )
                                    }
                                }

                                if (item.savedUri != null) {
                                    Surface(
                                        shape = CircleShape,
                                        color = colorScheme.surfaceContainerLowest,
                                        modifier = Modifier
                                            .expressivePress()
                                            .clip(CircleShape)
                                            .clickable {
                                                hapticTap()
                                                onOpenFile(item.savedUri, item.mimeType)
                                            }
                                    ) {
                                        Row(
                                            modifier = Modifier.padding(horizontal = 12.dp, vertical = 7.dp),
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
                                                color = colorScheme.onSurface
                                            )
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
                                        modifier = Modifier.padding(horizontal = 10.dp, vertical = 7.dp),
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
                                            color = colorScheme.onErrorContainer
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
                AnimatedTransferBadge(
                    isSending = item.direction == TransferDirection.SENDING,
                    color = colorScheme.primary
                )
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = item.fileName,
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.SemiBold,
                        color = colorScheme.onSurface,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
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
