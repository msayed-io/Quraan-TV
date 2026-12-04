package com.example.data

import android.content.Context
import android.content.SharedPreferences
import org.json.JSONObject

class PreferencesManager(context: Context) {
    private val prefs: SharedPreferences = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)

    // =========================================================================
    // 1. FAVORITES MANAGEMENT
    // =========================================================================
    fun getFavorites(): Set<String> {
        return prefs.getStringSet(KEY_FAVORITES, emptySet()) ?: emptySet()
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

    fun removeFavorite(filePath: String) {
        if (filePath.isBlank()) return
        val current = getFavorites().toMutableSet()
        if (current.remove(filePath)) {
            prefs.edit().putStringSet(KEY_FAVORITES, current).apply()
        }
    }

    fun updateFavoritePath(oldPath: String, newPath: String) {
        if (oldPath.isBlank() || newPath.isBlank() || oldPath == newPath) return
        val current = getFavorites().toMutableSet()
        if (current.remove(oldPath)) {
            current.add(newPath)
            prefs.edit().putStringSet(KEY_FAVORITES, current).apply()
        }
    }

    // =========================================================================
    // 2. SMART PER-TRACK RESUME / BOOKMARK MANAGEMENT (NO AUTO-PLAY)
    // =========================================================================
    fun saveBookmark(filePath: String, positionMs: Long) {
        if (filePath.isBlank()) return
        val map = loadPositionsMap()
        if (positionMs > MIN_RESUME_MS) {
            map.remove(filePath) // Move to most-recent end in LinkedHashMap
            map[filePath] = positionMs
            trimPositionsMap(map)
        } else {
            map.remove(filePath)
        }

        prefs.edit()
            .putString(KEY_BOOKMARK_FILE, filePath)
            .putLong(KEY_BOOKMARK_POS, positionMs.coerceAtLeast(0L))
            .putString(KEY_TRACK_POSITIONS_JSON, serializePositionsMap(map))
            .apply()
    }

    fun moveTrackPosition(oldPath: String, newPath: String) {
        if (oldPath.isBlank() || newPath.isBlank() || oldPath == newPath) return
        val oldPos = getTrackPosition(oldPath)
        val map = loadPositionsMap()
        map.remove(oldPath)
        if (oldPos > MIN_RESUME_MS) {
            map[newPath] = oldPos
        }
        val editor = prefs.edit().putString(KEY_TRACK_POSITIONS_JSON, serializePositionsMap(map))
        if (prefs.getString(KEY_BOOKMARK_FILE, null) == oldPath) {
            editor.putString(KEY_BOOKMARK_FILE, newPath)
        }
        editor.apply()
    }

    fun getLastTrackPath(): String? {
        return prefs.getString(KEY_BOOKMARK_FILE, null)
    }

    fun getTrackPosition(filePath: String): Long {
        if (filePath.isBlank()) return 0L
        val map = loadPositionsMap()
        val fromMap = map[filePath]
        if (fromMap != null && fromMap > MIN_RESUME_MS) {
            return fromMap
        }
        val legacyPath = prefs.getString(KEY_BOOKMARK_FILE, null)
        if (legacyPath == filePath) {
            val legacyPos = prefs.getLong(KEY_BOOKMARK_POS, 0L)
            if (legacyPos > MIN_RESUME_MS) return legacyPos
        }
        return 0L
    }

    fun clearTrackPosition(filePath: String) {
        if (filePath.isBlank()) return
        val map = loadPositionsMap()
        val removed = map.remove(filePath) != null
        val editor = prefs.edit()
        if (removed) {
            editor.putString(KEY_TRACK_POSITIONS_JSON, serializePositionsMap(map))
        }
        if (prefs.getString(KEY_BOOKMARK_FILE, null) == filePath) {
            editor.putLong(KEY_BOOKMARK_POS, 0L)
        }
        editor.apply()
    }

    private fun loadPositionsMap(): LinkedHashMap<String, Long> {
        val raw = prefs.getString(KEY_TRACK_POSITIONS_JSON, null).orEmpty()
        val map = LinkedHashMap<String, Long>()
        if (raw.isBlank()) return map
        try {
            val obj = JSONObject(raw)
            val keys = obj.keys()
            while (keys.hasNext()) {
                val k = keys.next()
                val v = obj.optLong(k, 0L)
                if (k.isNotBlank() && v > MIN_RESUME_MS) {
                    map[k] = v
                }
            }
        } catch (_: Exception) {
        }
        return map
    }

    private fun serializePositionsMap(map: Map<String, Long>): String {
        val obj = JSONObject()
        for ((k, v) in map) {
            obj.put(k, v)
        }
        return obj.toString()
    }

    private fun trimPositionsMap(map: LinkedHashMap<String, Long>) {
        while (map.size > MAX_TRACK_POSITIONS) {
            val oldestKey = map.keys.firstOrNull() ?: break
            map.remove(oldestKey)
        }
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

    companion object {
        private const val PREFS_NAME = "quran_tv_prefs"
        private const val KEY_FAVORITES = "key_favorites"
        private const val KEY_BOOKMARK_FILE = "key_bookmark_file"
        private const val KEY_BOOKMARK_POS = "key_bookmark_pos"
        private const val KEY_TRACK_POSITIONS_JSON = "key_track_positions_json"
        private const val KEY_NIGHT_MODE = "key_night_mode"
        private const val KEY_TIME_ZONE_ID = "key_time_zone_id"
        private const val KEY_ANCHOR_UTC_MS = "key_anchor_utc_ms"
        private const val KEY_ANCHOR_ELAPSED_MS = "key_anchor_elapsed_ms"
        private const val KEY_ANCHOR_BOOT_COUNT = "key_anchor_boot_count"
        private const val KEY_SYNC_SOURCE = "key_sync_source"
        private const val MIN_RESUME_MS = 2000L
        private const val MAX_TRACK_POSITIONS = 250
    }
}

data class SavedTimeAnchor(
    val utcMs: Long,
    val elapsedMs: Long,
    val bootCount: Int,
    val sourceName: String
)
