package com.jholok.share.ui.screens

import android.view.HapticFeedbackConstants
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
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Slider
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.jholok.share.model.ChunkSizeOption
import com.jholok.share.model.DeviceStorageSummary
import com.jholok.share.model.UserPrefs
import com.jholok.share.ui.components.expressivePress
import com.jholok.share.ui.icons.JholokIcons
import com.jholok.share.ui.theme.JholokPalettes
import com.jholok.share.ui.theme.JholokRadii
import com.jholok.share.ui.theme.connectedGroupShape
import com.jholok.share.ui.theme.formatBytes
import com.jholok.share.ui.theme.tabularNums

@Composable
fun SettingsScreen(
    prefs: UserPrefs,
    storageSummary: DeviceStorageSummary,
    onUpdatePrefs: ((UserPrefs) -> UserPrefs) -> Unit,
    onClearHistory: (Boolean) -> Unit,
    onTapFeedback: () -> Unit
) {
    val colorScheme = MaterialTheme.colorScheme
    val view = LocalView.current
    var deviceNameDraft by rememberSaveable(prefs.deviceName) { mutableStateOf(prefs.deviceName) }
    var showDeleteAllConfirm by rememberSaveable { mutableStateOf(false) }
    val navBarBottomPadding = WindowInsets.navigationBars.asPaddingValues().calculateBottomPadding()

    fun hapticTap() {
        if (prefs.hapticsEnabled) view.performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK)
        onTapFeedback()
    }

    LazyColumn(
        modifier = Modifier
            .fillMaxSize()
            .background(colorScheme.background)
            .imePadding(),
        contentPadding = PaddingValues(start = 18.dp, end = 18.dp, top = 12.dp, bottom = 116.dp + navBarBottomPadding),
        verticalArrangement = Arrangement.spacedBy(14.dp)
    ) {
        item {
            Column {
                Text(
                    text = "সেটিংস ও ইঞ্জিন টিউনিং",
                    style = MaterialTheme.typography.headlineSmall,
                    color = colorScheme.onSurface
                )
                Text(
                    text = "থিম, হাইপার-অফলাইন গতি, সাউন্ড এবং স্টোরেজ নিয়ন্ত্রণ করুন",
                    style = MaterialTheme.typography.bodySmall,
                    color = colorScheme.onSurfaceVariant
                )
            }
        }

        // Device Name Card
        item {
            Surface(
                shape = RoundedCornerShape(JholokRadii.ExtraLarge),
                color = colorScheme.surfaceContainer,
                modifier = Modifier.fillMaxWidth()
            ) {
                Column(
                    modifier = Modifier.padding(16.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    Text(
                        text = "আপনার ফোনের নাম",
                        style = MaterialTheme.typography.titleMedium,
                        color = colorScheme.onSurface
                    )
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        OutlinedTextField(
                            value = deviceNameDraft,
                            onValueChange = { deviceNameDraft = it },
                            singleLine = true,
                            shape = RoundedCornerShape(JholokRadii.Large),
                            modifier = Modifier.weight(1f)
                        )
                        Button(
                            onClick = {
                                hapticTap()
                                val clean = deviceNameDraft.trim()
                                if (clean.isNotEmpty()) {
                                    onUpdatePrefs { it.copy(deviceName = clean) }
                                }
                            },
                            shape = RoundedCornerShape(JholokRadii.Large),
                            modifier = Modifier
                                .height(54.dp)
                                .expressivePress()
                        ) {
                            Text("সেভ")
                        }
                    }
                }
            }
        }

        // 11 Sunlit Pastel-Tonal Palettes
        item {
            Surface(
                shape = RoundedCornerShape(JholokRadii.ExtraLarge),
                color = colorScheme.surfaceContainer,
                modifier = Modifier.fillMaxWidth()
            ) {
                Column(
                    modifier = Modifier.padding(16.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Column {
                            Text(
                                text = "সানলিট প্যাস্টেল প্যালেট (১১টি)",
                                style = MaterialTheme.typography.titleMedium,
                                color = colorScheme.onSurface
                            )
                            Text(
                                text = "M3 Expressive ডাইনামিক রঙের থিম",
                                style = MaterialTheme.typography.bodySmall,
                                color = colorScheme.onSurfaceVariant
                            )
                        }
                        Surface(
                            shape = CircleShape,
                            color = colorScheme.surfaceContainerHigh,
                            modifier = Modifier
                                .clip(CircleShape)
                                .clickable {
                                    hapticTap()
                                    onUpdatePrefs { it.copy(darkMode = !it.darkMode) }
                                }
                        ) {
                            Icon(
                                imageVector = if (prefs.darkMode) JholokIcons.Sun else JholokIcons.Moon,
                                contentDescription = "থিম মোড",
                                tint = colorScheme.primary,
                                modifier = Modifier
                                    .padding(10.dp)
                                    .size(18.dp)
                            )
                        }
                    }

                    LazyRow(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        items(JholokPalettes, key = { it.id }) { palette ->
                            val selected = palette.id == prefs.paletteId
                            Column(
                                horizontalAlignment = Alignment.CenterHorizontally,
                                verticalArrangement = Arrangement.spacedBy(4.dp),
                                modifier = Modifier
                                    .expressivePress()
                                    .clickable {
                                        hapticTap()
                                        onUpdatePrefs { it.copy(paletteId = palette.id) }
                                    }
                            ) {
                                Box(
                                    modifier = Modifier
                                        .size(46.dp)
                                        .clip(CircleShape)
                                        .background(palette.primary)
                                        .then(
                                            if (selected) {
                                                Modifier.border(3.dp, colorScheme.onSurface, CircleShape)
                                            } else {
                                                Modifier
                                            }
                                        ),
                                    contentAlignment = Alignment.Center
                                ) {
                                    if (selected) {
                                        Icon(
                                            imageVector = JholokIcons.Check,
                                            contentDescription = palette.labelBn,
                                            tint = colorScheme.onPrimary,
                                            modifier = Modifier.size(18.dp)
                                        )
                                    }
                                }
                                Text(
                                    text = palette.labelBn,
                                    style = MaterialTheme.typography.labelSmall,
                                    color = if (selected) colorScheme.primary else colorScheme.onSurfaceVariant,
                                    fontWeight = if (selected) FontWeight.Bold else FontWeight.Normal
                                )
                            }
                        }
                    }
                }
            }
        }

        // Hyper-Offline Engine Chunk Size Selector (512KB / 1MB / 2MB)
        item {
            Surface(
                shape = RoundedCornerShape(JholokRadii.ExtraLarge),
                color = colorScheme.surfaceContainer,
                modifier = Modifier.fillMaxWidth()
            ) {
                Column(
                    modifier = Modifier.padding(16.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    Text(
                        text = "অফলাইন টার্বো বাফার সাইজ",
                        style = MaterialTheme.typography.titleMedium,
                        color = colorScheme.onSurface
                    )
                    Text(
                        text = "বড় বাফার বড় ভিডিও ও APK আরও দ্রুত ট্রান্সফার করে (ডিফল্ট 1 MB)",
                        style = MaterialTheme.typography.bodySmall,
                        color = colorScheme.onSurfaceVariant
                    )
                    val currentChunk = ChunkSizeOption.fromBytes(prefs.chunkSizeBytes)
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        ChunkSizeOption.entries.forEach { option ->
                            val active = option == currentChunk
                            Surface(
                                shape = RoundedCornerShape(JholokRadii.Large),
                                color = if (active) colorScheme.primary else colorScheme.surfaceContainerLowest,
                                modifier = Modifier
                                    .weight(1f)
                                    .expressivePress()
                                    .clip(RoundedCornerShape(JholokRadii.Large))
                                    .clickable {
                                        hapticTap()
                                        onUpdatePrefs { it.copy(chunkSizeBytes = option.bytes) }
                                    }
                            ) {
                                Box(
                                    modifier = Modifier.padding(vertical = 12.dp),
                                    contentAlignment = Alignment.Center
                                ) {
                                    Text(
                                        text = option.label,
                                        style = MaterialTheme.typography.labelLarge.tabularNums(),
                                        color = if (active) colorScheme.onPrimary else colorScheme.onSurface
                                    )
                                }
                            }
                        }
                    }
                }
            }
        }

        // Connected Toggle Group (Sound, Haptics, Hotspot Default, Auto Gallery, Keep Screen On, System Apps)
        item {
            Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                SettingsToggleRow(
                    title = "অফলাইন মাইক্রো-সাউন্ড এফেক্ট",
                    subtitle = "স্ক্যান, কানেক্ট ও ট্রান্সফার শেষে প্লেফুল সাউন্ড",
                    checked = prefs.soundEffectsEnabled,
                    shape = connectedGroupShape(0, 6),
                    onCheckedChange = { enabled ->
                        onUpdatePrefs { it.copy(soundEffectsEnabled = enabled) }
                    }
                )
                SettingsToggleRow(
                    title = "স্প্রিং হ্যাপটিক ভাইব্রেশন",
                    subtitle = "বাটন ও সিলেকশনে স্পর্শ অনুভূতি",
                    checked = prefs.hapticsEnabled,
                    shape = connectedGroupShape(1, 6),
                    onCheckedChange = { enabled ->
                        onUpdatePrefs { it.copy(hapticsEnabled = enabled) }
                    }
                )
                SettingsToggleRow(
                    title = "ডিফল্ট অফলাইন হটস্পট",
                    subtitle = "ইন্টারনেট বা Wi-Fi ছাড়াই সরাসরি হটস্পট চালু",
                    checked = prefs.preferHotspotOffline,
                    shape = connectedGroupShape(2, 6),
                    onCheckedChange = { enabled ->
                        onUpdatePrefs { it.copy(preferHotspotOffline = enabled) }
                    }
                )
                SettingsToggleRow(
                    title = "গ্যালারিতে অটো সেভ",
                    subtitle = "রিসিভ করা ছবি ও ভিডিও সরাসরি গ্যালারিতে দেখাবে",
                    checked = prefs.autoSaveToGallery,
                    shape = connectedGroupShape(3, 6),
                    onCheckedChange = { enabled ->
                        onUpdatePrefs { it.copy(autoSaveToGallery = enabled) }
                    }
                )
                SettingsToggleRow(
                    title = "ট্রান্সফারের সময় স্ক্রিন চালু রাখুন",
                    subtitle = "বড় ফাইল পাঠানোর সময় ফোন স্লিপ হবে না",
                    checked = prefs.keepScreenOn,
                    shape = connectedGroupShape(4, 6),
                    onCheckedChange = { enabled ->
                        onUpdatePrefs { it.copy(keepScreenOn = enabled) }
                    }
                )
                SettingsToggleRow(
                    title = "সিস্টেম অ্যাপ দেখান",
                    subtitle = "অ্যাপ/APK ট্যাবে ফোনের বিল্ট-ইন অ্যাপও দেখাবে",
                    checked = prefs.includeSystemApps,
                    shape = connectedGroupShape(5, 6),
                    onCheckedChange = { enabled ->
                        onUpdatePrefs { it.copy(includeSystemApps = enabled) }
                    }
                )
            }
        }

        // Sound Volume Slider
        if (prefs.soundEffectsEnabled) {
            item {
                Surface(
                    shape = RoundedCornerShape(JholokRadii.LargeIncreased),
                    color = colorScheme.surfaceContainer,
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Column(modifier = Modifier.padding(horizontal = 16.dp, vertical = 12.dp)) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween
                        ) {
                            Text(
                                text = "সাউন্ড ভলিউম",
                                style = MaterialTheme.typography.titleSmall,
                                color = colorScheme.onSurface
                            )
                            Text(
                                text = "${(prefs.soundVolume * 100).toInt()}%",
                                style = MaterialTheme.typography.labelMedium.tabularNums(),
                                color = colorScheme.primary
                            )
                        }
                        Slider(
                            value = prefs.soundVolume,
                            onValueChange = { v -> onUpdatePrefs { it.copy(soundVolume = v) } },
                            valueRange = 0.1f..1.0f
                        )
                    }
                }
            }
        }

        // Device & Jholok Storage Usage Card
        item {
            Surface(
                shape = RoundedCornerShape(JholokRadii.ExtraLarge),
                color = colorScheme.surfaceContainer,
                modifier = Modifier.fillMaxWidth()
            ) {
                Column(
                    modifier = Modifier.padding(16.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    Text(
                        text = "ডিভাইস ও ঝলক স্টোরেজ",
                        style = MaterialTheme.typography.titleMedium,
                        color = colorScheme.onSurface
                    )
                    val ratio = if (storageSummary.totalBytes > 0L) {
                        (storageSummary.usedBytes.toFloat() / storageSummary.totalBytes.toFloat()).coerceIn(0f, 1f)
                    } else 0f
                    LinearProgressIndicator(
                        progress = { ratio },
                        color = colorScheme.primary,
                        trackColor = colorScheme.surfaceContainerHigh,
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(8.dp)
                            .clip(CircleShape)
                    )
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Text(
                            text = "খালি আছে: ${formatBytes(storageSummary.freeBytes)}",
                            style = MaterialTheme.typography.labelMedium.tabularNums(),
                            color = colorScheme.onSurfaceVariant
                        )
                        Text(
                            text = "ঝলক রিসিভ: ${formatBytes(storageSummary.jholokReceivedBytes)}",
                            style = MaterialTheme.typography.labelMedium.tabularNums(),
                            fontWeight = FontWeight.SemiBold,
                            color = colorScheme.primary
                        )
                    }
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        OutlinedButton(
                            onClick = {
                                hapticTap()
                                onClearHistory(false)
                            },
                            shape = RoundedCornerShape(JholokRadii.Large),
                            modifier = Modifier.weight(1f)
                        ) {
                            Text("ইতিহাস মুছুন")
                        }
                        Button(
                            onClick = {
                                hapticTap()
                                showDeleteAllConfirm = true
                            },
                            shape = RoundedCornerShape(JholokRadii.Large),
                            colors = ButtonDefaults.buttonColors(
                                containerColor = colorScheme.errorContainer,
                                contentColor = colorScheme.onErrorContainer
                            ),
                            modifier = Modifier.weight(1f)
                        ) {
                            Text("সব ফাইলসহ মুছুন")
                        }
                    }
                }
            }
        }
    }

    if (showDeleteAllConfirm) {
        AlertDialog(
            onDismissRequest = { showDeleteAllConfirm = false },
            title = { Text("সব ফাইল মুছে ফেলবেন?") },
            text = {
                Text("এটি আপনার ট্রান্সফার ইতিহাস এবং ডিভাইসে সেভ করা ঝলকের সব ফাইল স্থায়ীভাবে মুছে ফেলবে।")
            },
            confirmButton = {
                Button(
                    onClick = {
                        showDeleteAllConfirm = false
                        hapticTap()
                        onClearHistory(true)
                    },
                    colors = ButtonDefaults.buttonColors(
                        containerColor = colorScheme.error,
                        contentColor = colorScheme.onError
                    )
                ) {
                    Text("হ্যাঁ, মুছুন")
                }
            },
            dismissButton = {
                TextButton(onClick = { showDeleteAllConfirm = false }) {
                    Text("বাতিল")
                }
            }
        )
    }
}

@Composable
private fun SettingsToggleRow(
    title: String,
    subtitle: String,
    checked: Boolean,
    shape: RoundedCornerShape,
    onCheckedChange: (Boolean) -> Unit
) {
    val colorScheme = MaterialTheme.colorScheme
    Surface(
        shape = shape,
        color = colorScheme.surfaceContainer,
        modifier = Modifier
            .fillMaxWidth()
            .clip(shape)
            .clickable { onCheckedChange(!checked) }
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp, vertical = 12.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Column(modifier = Modifier.weight(1f).padding(end = 12.dp)) {
                Text(
                    text = title,
                    style = MaterialTheme.typography.titleSmall,
                    color = colorScheme.onSurface
                )
                Text(
                    text = subtitle,
                    style = MaterialTheme.typography.bodySmall,
                    color = colorScheme.onSurfaceVariant
                )
            }
            Switch(
                checked = checked,
                onCheckedChange = onCheckedChange
            )
        }
    }
}
