package com.jholok.share.ui.screens

import android.view.HapticFeedbackConstants
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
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
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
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
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import coil.compose.AsyncImage
import coil.request.ImageRequest
import com.jholok.share.media.rememberAppIcon
import com.jholok.share.media.rememberVideoThumbnail
import com.jholok.share.model.FileCategory
import com.jholok.share.model.FileSortOrder
import com.jholok.share.model.PickableFile
import com.jholok.share.ui.components.expressivePress
import com.jholok.share.ui.icons.JholokIcons
import com.jholok.share.ui.theme.JholokRadii
import com.jholok.share.ui.theme.connectedGroupShape
import com.jholok.share.ui.theme.formatBytes
import com.jholok.share.ui.theme.tabularNums
import java.util.Locale

@Composable
fun FilesScreen(
    selectedCategory: FileCategory,
    sortOrder: FileSortOrder,
    files: List<PickableFile>,
    isLoading: Boolean,
    selectedFiles: Map<String, PickableFile>,
    isPeerConnected: Boolean,
    hapticsEnabled: Boolean,
    onSelectCategory: (FileCategory) -> Unit,
    onChangeSortOrder: (FileSortOrder) -> Unit,
    onToggleFile: (PickableFile) -> Unit,
    onSelectAllVisible: (List<PickableFile>) -> Unit,
    onClearSelection: () -> Unit,
    onOpenSystemPicker: () -> Unit,
    onSendSelected: () -> Unit,
    onTapFeedback: () -> Unit
) {
    val colorScheme = MaterialTheme.colorScheme
    val view = LocalView.current
    var searchQuery by rememberSaveable { mutableStateOf("") }
    val navBarBottomPadding = WindowInsets.navigationBars.asPaddingValues().calculateBottomPadding()

    val filteredFiles = remember(files, searchQuery) {
        val q = searchQuery.trim()
        val matched = if (q.isEmpty()) files else files.filter {
            it.name.contains(q, ignoreCase = true) ||
                (it.appPackageName?.contains(q, ignoreCase = true) == true)
        }
        matched.distinctBy { it.id }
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
        Column(modifier = Modifier.fillMaxSize()) {
            // Top Header + SAF System Picker Button
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 18.dp, vertical = 10.dp),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column {
                    Text(
                        text = "ফাইল ও অ্যাপ বাছাই",
                        style = MaterialTheme.typography.headlineSmall,
                        color = colorScheme.onSurface
                    )
                    Text(
                        text = if (isPeerConnected) "কানেক্টেড • বাছাই করে এক ট্যাপে পাঠান" else "ফাইল, ছবি, ভিডিও ও APK বাছাই করুন",
                        style = MaterialTheme.typography.bodySmall,
                        color = colorScheme.onSurfaceVariant
                    )
                }

                Surface(
                    shape = CircleShape,
                    color = colorScheme.primaryContainer,
                    modifier = Modifier
                        .expressivePress()
                        .clip(CircleShape)
                        .clickable {
                            hapticTap()
                            onOpenSystemPicker()
                        }
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 14.dp, vertical = 9.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        Icon(
                            imageVector = JholokIcons.Folder,
                            contentDescription = "সব ফোল্ডার",
                            tint = colorScheme.primary,
                            modifier = Modifier.size(16.dp)
                        )
                        Text(
                            text = "ফোল্ডার",
                            style = MaterialTheme.typography.labelLarge,
                            color = colorScheme.onPrimaryContainer
                        )
                    }
                }
            }

            // Live Search + Sort + Select All Bar
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 18.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                OutlinedTextField(
                    value = searchQuery,
                    onValueChange = { searchQuery = it },
                    placeholder = { Text("ফাইল, ভিডিও বা অ্যাপ খুঁজুন…") },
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
                    modifier = Modifier.weight(1f)
                )

                Surface(
                    shape = RoundedCornerShape(JholokRadii.Large),
                    color = colorScheme.surfaceContainerHigh,
                    modifier = Modifier
                        .height(52.dp)
                        .expressivePress()
                        .clip(RoundedCornerShape(JholokRadii.Large))
                        .clickable {
                            hapticTap()
                            val orders = FileSortOrder.entries
                            val next = orders[(orders.indexOf(sortOrder) + 1) % orders.size]
                            onChangeSortOrder(next)
                        }
                ) {
                    Box(
                        modifier = Modifier.padding(horizontal = 12.dp),
                        contentAlignment = Alignment.Center
                    ) {
                        Icon(
                            imageVector = JholokIcons.Sort,
                            contentDescription = sortOrder.labelBn,
                            tint = colorScheme.primary,
                            modifier = Modifier.size(20.dp)
                        )
                    }
                }

                Surface(
                    shape = RoundedCornerShape(JholokRadii.Large),
                    color = colorScheme.surfaceContainerHigh,
                    modifier = Modifier
                        .height(52.dp)
                        .expressivePress()
                        .clip(RoundedCornerShape(JholokRadii.Large))
                        .clickable {
                            hapticTap()
                            onSelectAllVisible(filteredFiles)
                        }
                ) {
                    Box(
                        modifier = Modifier.padding(horizontal = 12.dp),
                        contentAlignment = Alignment.Center
                    ) {
                        Icon(
                            imageVector = JholokIcons.SelectAll,
                            contentDescription = "সব বাছাই",
                            tint = colorScheme.primary,
                            modifier = Modifier.size(20.dp)
                        )
                    }
                }
            }

            Spacer(modifier = Modifier.height(10.dp))

            // 6 Expressive Category Pills
            LazyRow(
                contentPadding = PaddingValues(horizontal = 18.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                items(FileCategory.entries) { cat ->
                    val active = cat == selectedCategory
                    Surface(
                        shape = CircleShape,
                        color = if (active) colorScheme.primary else colorScheme.surfaceContainer,
                        modifier = Modifier
                            .expressivePress()
                            .clip(CircleShape)
                            .clickable {
                                hapticTap()
                                onSelectCategory(cat)
                            }
                    ) {
                        Row(
                            modifier = Modifier.padding(horizontal = 14.dp, vertical = 9.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            Icon(
                                imageVector = categoryIcon(cat),
                                contentDescription = categoryLabel(cat),
                                tint = if (active) colorScheme.onPrimary else colorScheme.primary,
                                modifier = Modifier.size(16.dp)
                            )
                            Text(
                                text = categoryLabel(cat),
                                style = MaterialTheme.typography.labelLarge,
                                color = if (active) colorScheme.onPrimary else colorScheme.onSurface
                            )
                        }
                    }
                }
            }

            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 20.dp, vertical = 8.dp),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = "${filteredFiles.size}টি আইটেম • সাজানো: ${sortOrder.labelBn}",
                    style = MaterialTheme.typography.labelMedium.tabularNums(),
                    color = colorScheme.onSurfaceVariant
                )
                if (selectedFiles.isNotEmpty()) {
                    Text(
                        text = "বাছাই বাতিল",
                        style = MaterialTheme.typography.labelMedium,
                        fontWeight = FontWeight.SemiBold,
                        color = colorScheme.primary,
                        modifier = Modifier.clickable {
                            hapticTap()
                            onClearSelection()
                        }
                    )
                }
            }

            if (isLoading) {
                Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                    CircularProgressIndicator(color = colorScheme.primary)
                }
            } else if (filteredFiles.isEmpty()) {
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .padding(32.dp),
                    contentAlignment = Alignment.Center
                ) {
                    Column(
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        Icon(
                            imageVector = categoryIcon(selectedCategory),
                            contentDescription = null,
                            tint = colorScheme.primary.copy(alpha = 0.5f),
                            modifier = Modifier.size(44.dp)
                        )
                        Text(
                            text = "এই ক্যাটাগরিতে কোনো ফাইল পাওয়া যায়নি",
                            style = MaterialTheme.typography.titleMedium,
                            color = colorScheme.onSurface
                        )
                        Text(
                            text = "উপরের 'ফোল্ডার' বাটনে ট্যাপ করে ফোনের যেকোনো ফাইল বাছাই করতে পারবেন।",
                            style = MaterialTheme.typography.bodySmall,
                            color = colorScheme.onSurfaceVariant
                        )
                    }
                }
            } else if (selectedCategory == FileCategory.PHOTOS || selectedCategory == FileCategory.VIDEOS) {
                LazyVerticalGrid(
                    columns = GridCells.Fixed(3),
                    contentPadding = PaddingValues(start = 16.dp, end = 16.dp, bottom = 180.dp + navBarBottomPadding),
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    items(
                        items = filteredFiles,
                        key = { it.id },
                        contentType = { it.category }
                    ) { file ->
                        val isSelected = selectedFiles.containsKey(file.id)
                        MediaGridTile(
                            file = file,
                            isSelected = isSelected,
                            onClick = {
                                hapticTap()
                                onToggleFile(file)
                            }
                        )
                    }
                }
            } else {
                LazyColumn(
                    contentPadding = PaddingValues(start = 16.dp, end = 16.dp, bottom = 180.dp + navBarBottomPadding),
                    verticalArrangement = Arrangement.spacedBy(2.dp)
                ) {
                    itemsIndexed(
                        items = filteredFiles,
                        key = { _, f -> f.id },
                        contentType = { _, f -> f.category }
                    ) { index, file ->
                        val isSelected = selectedFiles.containsKey(file.id)
                        FileListRow(
                            file = file,
                            isSelected = isSelected,
                            shape = connectedGroupShape(index, filteredFiles.size),
                            onClick = {
                                hapticTap()
                                onToggleFile(file)
                            }
                        )
                    }
                }
            }
        }

        // Floating Expressive Send Bar
        AnimatedVisibility(
            visible = selectedFiles.isNotEmpty(),
            enter = slideInVertically { it },
            exit = slideOutVertically { it },
            modifier = Modifier
                .align(Alignment.BottomCenter)
                .navigationBarsPadding()
                .padding(start = 18.dp, end = 18.dp, bottom = 104.dp)
        ) {
            val totalBytes = remember(selectedFiles) { selectedFiles.values.sumOf { it.sizeBytes } }
            Surface(
                shape = RoundedCornerShape(JholokRadii.ExtraLarge),
                color = colorScheme.primaryContainer,
                shadowElevation = 6.dp,
                modifier = Modifier.fillMaxWidth()
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 16.dp, vertical = 12.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = "${selectedFiles.size}টি বাছাই করা হয়েছে",
                            style = MaterialTheme.typography.titleSmall.tabularNums(),
                            fontWeight = FontWeight.Bold,
                            color = colorScheme.onPrimaryContainer
                        )
                        Text(
                            text = "মোট সাইজ: ${formatBytes(totalBytes)}",
                            style = MaterialTheme.typography.labelSmall.tabularNums(),
                            color = colorScheme.primary
                        )
                    }
                    Button(
                        onClick = {
                            hapticTap()
                            onSendSelected()
                        },
                        shape = CircleShape,
                        modifier = Modifier.expressivePress()
                    ) {
                        Icon(
                            imageVector = JholokIcons.Send,
                            contentDescription = "পাঠান",
                            modifier = Modifier.size(16.dp)
                        )
                        Spacer(modifier = Modifier.width(6.dp))
                        Text(if (isPeerConnected) "এখনই পাঠান" else "রাডারে কানেক্ট করুন")
                    }
                }
            }
        }
    }
}

@Composable
private fun MediaGridTile(
    file: PickableFile,
    isSelected: Boolean,
    onClick: () -> Unit
) {
    val colorScheme = MaterialTheme.colorScheme
    val context = LocalContext.current
    Box(
        modifier = Modifier
            .aspectRatio(1f)
            .clip(RoundedCornerShape(14.dp))
            .background(colorScheme.surfaceContainerHigh)
            .then(
                if (isSelected) {
                    Modifier.border(2.5.dp, colorScheme.primary, RoundedCornerShape(14.dp))
                } else {
                    Modifier
                }
            )
            .clickable { onClick() }
    ) {
        if (file.category == FileCategory.VIDEOS) {
            // Native hardware-accelerated Android video thumbnail (throttled for zero scroll lag!)
            val videoThumb = rememberVideoThumbnail(file.uri)
            if (videoThumb != null) {
                Image(
                    bitmap = videoThumb,
                    contentDescription = file.name,
                    contentScale = ContentScale.Crop,
                    modifier = Modifier.fillMaxSize()
                )
            } else {
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .background(colorScheme.surfaceContainerHighest),
                    contentAlignment = Alignment.Center
                ) {
                    Icon(
                        imageVector = JholokIcons.Video,
                        contentDescription = file.name,
                        tint = colorScheme.primary.copy(alpha = 0.7f),
                        modifier = Modifier.size(30.dp)
                    )
                }
            }

            // Duration + Size Pill at bottom of every video tile
            Surface(
                shape = RoundedCornerShape(8.dp),
                color = Color.Black.copy(alpha = 0.68f),
                modifier = Modifier
                    .align(Alignment.BottomStart)
                    .padding(6.dp)
            ) {
                val label = if (file.durationMs > 0L) {
                    "${formatDuration(file.durationMs)} • ${formatBytes(file.sizeBytes)}"
                } else {
                    formatBytes(file.sizeBytes)
                }
                Text(
                    text = label,
                    style = MaterialTheme.typography.labelSmall.tabularNums(),
                    color = Color.White,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp)
                )
            }
        } else {
            val imageRequest = remember(file.uri) {
                ImageRequest.Builder(context)
                    .data(file.uri)
                    .size(256, 256)
                    .bitmapConfig(Bitmap.Config.RGB_565)
                    .crossfade(false)
                    .build()
            }
            AsyncImage(
                model = imageRequest,
                contentDescription = file.name,
                contentScale = ContentScale.Crop,
                modifier = Modifier.fillMaxSize()
            )
        }

        Box(
            modifier = Modifier
                .align(Alignment.TopEnd)
                .padding(6.dp)
                .size(24.dp)
                .clip(CircleShape)
                .background(if (isSelected) colorScheme.primary else Color.Black.copy(alpha = 0.35f)),
            contentAlignment = Alignment.Center
        ) {
            if (isSelected) {
                Icon(
                    imageVector = JholokIcons.Check,
                    contentDescription = "নির্বাচিত",
                    tint = colorScheme.onPrimary,
                    modifier = Modifier.size(14.dp)
                )
            }
        }
    }
}

@Composable
private fun FileListRow(
    file: PickableFile,
    isSelected: Boolean,
    shape: RoundedCornerShape,
    onClick: () -> Unit
) {
    val colorScheme = MaterialTheme.colorScheme
    val appIcon = rememberAppIcon(file.appPackageName)

    Surface(
        shape = shape,
        color = if (isSelected) colorScheme.primaryContainer else colorScheme.surfaceContainer,
        modifier = Modifier
            .fillMaxWidth()
            .clip(shape)
            .clickable { onClick() }
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 14.dp, vertical = 12.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            if (appIcon != null) {
                Image(
                    bitmap = appIcon,
                    contentDescription = file.name,
                    modifier = Modifier
                        .size(44.dp)
                        .clip(RoundedCornerShape(12.dp))
                )
            } else {
                Box(
                    modifier = Modifier
                        .size(44.dp)
                        .clip(RoundedCornerShape(12.dp))
                        .background(colorScheme.surfaceContainerLowest),
                    contentAlignment = Alignment.Center
                ) {
                    Icon(
                        imageVector = categoryIcon(file.category),
                        contentDescription = null,
                        tint = colorScheme.primary,
                        modifier = Modifier.size(22.dp)
                    )
                }
            }

            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = file.name,
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.SemiBold,
                    color = colorScheme.onSurface,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                val subtitle = buildString {
                    append(formatBytes(file.sizeBytes))
                    if (!file.appVersionName.isNullOrBlank()) {
                        append(" • v")
                        append(file.appVersionName)
                    }
                }
                Text(
                    text = subtitle,
                    style = MaterialTheme.typography.labelSmall.tabularNums(),
                    color = colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }

            Box(
                modifier = Modifier
                    .size(26.dp)
                    .clip(CircleShape)
                    .background(
                        if (isSelected) colorScheme.primary else colorScheme.surfaceContainerHigh
                    ),
                contentAlignment = Alignment.Center
            ) {
                if (isSelected) {
                    Icon(
                        imageVector = JholokIcons.Check,
                        contentDescription = "নির্বাচিত",
                        tint = colorScheme.onPrimary,
                        modifier = Modifier.size(15.dp)
                    )
                }
            }
        }
    }
}

private fun formatDuration(durationMs: Long): String {
    val totalSec = (durationMs / 1000L).coerceAtLeast(0L)
    val hrs = totalSec / 3600L
    val mins = (totalSec % 3600L) / 60L
    val secs = totalSec % 60L
    return if (hrs > 0L) {
        String.format(Locale.US, "%d:%02d:%02d", hrs, mins, secs)
    } else {
        String.format(Locale.US, "%d:%02d", mins, secs)
    }
}

private fun categoryIcon(cat: FileCategory) = when (cat) {
    FileCategory.PHOTOS -> JholokIcons.Photo
    FileCategory.VIDEOS -> JholokIcons.Video
    FileCategory.AUDIO -> JholokIcons.Audio
    FileCategory.DOCS -> JholokIcons.Document
    FileCategory.APPS -> JholokIcons.Apps
    FileCategory.ARCHIVES -> JholokIcons.Archive
}

private fun categoryLabel(cat: FileCategory) = when (cat) {
    FileCategory.PHOTOS -> "ছবি"
    FileCategory.VIDEOS -> "ভিডিও"
    FileCategory.AUDIO -> "অডিও"
    FileCategory.DOCS -> "ডকুমেন্ট"
    FileCategory.APPS -> "অ্যাপ/APK"
    FileCategory.ARCHIVES -> "আর্কাইভ"
}
