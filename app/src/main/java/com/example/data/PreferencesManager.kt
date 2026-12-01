package com.example.data

import android.content.Context
import android.content.SharedPreferences

class PreferencesManager(context: Context) {
    private val prefs: SharedPreferences = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)

    // =========================================================================
    // 1. FAVORITES MANAGEMENT
    // =========================================================================
    fun getFavorites(): Set<String> {
        return prefs.getStringSet(KEY_FAVORITES, emptySet()) ?: emptySet()
    }

    fun isFavorite(filePath: String): Boolean {
        return getFavorites().contains(filePath)
    }

    fun toggleFavorite(filePath: String): Boolean {
        val current = getFavorites().toMutableSet()
        val isFavNow = if (current.contains(filePath)) {
            current.remove(filePath)
            false
        } else {
            current.add(filePath)
            true
        }
        prefs.edit().putStringSet(KEY_FAVORITES, current).apply()
        return isFavNow
    }

    // =========================================================================
    // 2. AUTO-RESUME / BOOKMARK MANAGEMENT
    // =========================================================================
    fun saveBookmark(filePath: String, positionMs: Long) {
        if (filePath.isBlank()) return
        prefs.edit()
            .putString(KEY_BOOKMARK_FILE, filePath)
            .putLong(KEY_BOOKMARK_POS, positionMs)
            .apply()
    }

    fun getBookmark(): Pair<String, Long>? {
        val path = prefs.getString(KEY_BOOKMARK_FILE, null) ?: return null
        val pos = prefs.getLong(KEY_BOOKMARK_POS, 0L)
        return Pair(path, pos)
    }

    fun clearBookmark() {
        prefs.edit()
            .remove(KEY_BOOKMARK_FILE)
            .remove(KEY_BOOKMARK_POS)
            .apply()
    }

    companion object {
        private const val PREFS_NAME = "quran_tv_prefs"
        private const val KEY_FAVORITES = "key_favorites"
        private const val KEY_BOOKMARK_FILE = "key_bookmark_file"
        private const val KEY_BOOKMARK_POS = "key_bookmark_pos"
        private const val KEY_NIGHT_MODE = "key_night_mode"
        private const val KEY_TIME_ZONE_ID = "key_time_zone_id"
        private const val KEY_ANCHOR_UTC_MS = "key_anchor_utc_ms"
        private const val KEY_ANCHOR_ELAPSED_MS = "key_anchor_elapsed_ms"
        private const val KEY_ANCHOR_BOOT_COUNT = "key_anchor_boot_count"
        private const val KEY_SYNC_SOURCE = "key_sync_source"
    }

    // =========================================================================
    // 3. NIGHT AUDIO MODE (VOCAL BOOSTER)
    // =========================================================================
    fun isNightMode(): Boolean {
        return prefs.getBoolean(KEY_NIGHT_MODE, false)
    }

    fun setNightMode(enabled: Boolean) {
        prefs.edit().putBoolean(KEY_NIGHT_MODE, enabled).apply()
    }

    // =========================================================================
    // 4. INDEPENDENT ACCURATE CLOCK & REGION TIMEZONE PERSISTENCE
    // =========================================================================
    fun getSavedTimeZoneId(): String? {
        return prefs.getString(KEY_TIME_ZONE_ID, null)
    }

    fun saveTimeZoneId(zoneId: String) {
        prefs.edit().putString(KEY_TIME_ZONE_ID, zoneId).apply()
    }

    fun saveTimeAnchor(
        utcMs: Long,
        elapsedMs: Long,
        bootCount: Int,
        sourceName: String
    ) {
        prefs.edit()
            .putLong(KEY_ANCHOR_UTC_MS, utcMs)
            .putLong(KEY_ANCHOR_ELAPSED_MS, elapsedMs)
            .putInt(KEY_ANCHOR_BOOT_COUNT, bootCount)
            .putString(KEY_SYNC_SOURCE, sourceName)
            .apply()
    }

    fun getSavedTimeAnchor(): SavedTimeAnchor? {
        if (!prefs.contains(KEY_ANCHOR_UTC_MS)) return null
        val utcMs = prefs.getLong(KEY_ANCHOR_UTC_MS, 0L)
        val elapsedMs = prefs.getLong(KEY_ANCHOR_ELAPSED_MS, -1L)
        val bootCount = prefs.getInt(KEY_ANCHOR_BOOT_COUNT, -1)
        val sourceName = prefs.getString(KEY_SYNC_SOURCE, null) ?: return null
        if (utcMs <= 0L || elapsedMs < 0L) return null
        return SavedTimeAnchor(utcMs, elapsedMs, bootCount, sourceName)
    }
}

data class SavedTimeAnchor(
    val utcMs: Long,
    val elapsedMs: Long,
    val bootCount: Int,
    val sourceName: String
)
