package com.jholok.share.data

import android.content.Context
import android.os.Build
import com.jholok.share.model.ChunkSizeOption
import com.jholok.share.model.UserPrefs
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

class PrefsStore(context: Context) {

    private val prefs = context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
    private val _state = MutableStateFlow(load())
    val state: StateFlow<UserPrefs> = _state.asStateFlow()

    private fun load(): UserPrefs {
        val defaultName = Build.MODEL?.takeIf { it.isNotBlank() } ?: "Android"
        return UserPrefs(
            paletteId = prefs.getString(KEY_PALETTE, "turquoise") ?: "turquoise",
            darkMode = prefs.getBoolean(KEY_DARK_MODE, false),
            deviceName = prefs.getString(KEY_DEVICE_NAME, defaultName) ?: defaultName,
            preferHotspotOffline = prefs.getBoolean(KEY_PREFER_HOTSPOT, false),
            chunkSizeBytes = prefs.getInt(KEY_CHUNK_BYTES, ChunkSizeOption.MB_1.bytes),
            hapticsEnabled = prefs.getBoolean(KEY_HAPTICS, true),
            soundEffectsEnabled = prefs.getBoolean(KEY_SOUND, true),
            soundVolume = prefs.getFloat(KEY_SOUND_VOL, 0.7f),
            autoSaveToGallery = prefs.getBoolean(KEY_AUTO_SAVE, true),
            keepScreenOn = prefs.getBoolean(KEY_KEEP_SCREEN, true),
            includeSystemApps = prefs.getBoolean(KEY_SYSTEM_APPS, false)
        )
    }

    fun update(transform: (UserPrefs) -> UserPrefs) {
        val next = transform(_state.value)
        _state.value = next
        prefs.edit()
            .putString(KEY_PALETTE, next.paletteId)
            .putBoolean(KEY_DARK_MODE, next.darkMode)
            .putString(KEY_DEVICE_NAME, next.deviceName)
            .putBoolean(KEY_PREFER_HOTSPOT, next.preferHotspotOffline)
            .putInt(KEY_CHUNK_BYTES, next.chunkSizeBytes)
            .putBoolean(KEY_HAPTICS, next.hapticsEnabled)
            .putBoolean(KEY_SOUND, next.soundEffectsEnabled)
            .putFloat(KEY_SOUND_VOL, next.soundVolume)
            .putBoolean(KEY_AUTO_SAVE, next.autoSaveToGallery)
            .putBoolean(KEY_KEEP_SCREEN, next.keepScreenOn)
            .putBoolean(KEY_SYSTEM_APPS, next.includeSystemApps)
            .apply()
    }

    fun getOrCreateDeviceId(): String {
        val existing = prefs.getString(KEY_DEVICE_ID, null)?.takeIf { it.isNotBlank() }
        if (existing != null) return existing
        val chars = "ABCDEFGHJKLMNPQRSTUVWXYZ23456789"
        val rnd = java.security.SecureRandom()
        val created = buildString(10) {
            repeat(10) { append(chars[rnd.nextInt(chars.length)]) }
        }
        prefs.edit().putString(KEY_DEVICE_ID, created).apply()
        return created
    }

    private companion object {
        const val PREFS_NAME = "jholok_share_prefs_v2"
        const val KEY_DEVICE_ID = "stable_device_id"
        const val KEY_PALETTE = "palette_id"
        const val KEY_DARK_MODE = "dark_mode"
        const val KEY_DEVICE_NAME = "device_name"
        const val KEY_PREFER_HOTSPOT = "prefer_hotspot_offline"
        const val KEY_CHUNK_BYTES = "chunk_bytes"
        const val KEY_HAPTICS = "haptics_enabled"
        const val KEY_SOUND = "sound_effects"
        const val KEY_SOUND_VOL = "sound_volume"
        const val KEY_AUTO_SAVE = "auto_save_to_gallery"
        const val KEY_KEEP_SCREEN = "keep_screen_on"
        const val KEY_SYSTEM_APPS = "include_system_apps"
    }
}
