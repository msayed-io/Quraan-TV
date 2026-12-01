package com.example.time

import android.content.Context
import android.os.Build
import android.os.SystemClock
import android.provider.Settings
import android.util.Log
import com.example.data.PreferencesManager
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONObject
import java.net.DatagramPacket
import java.net.DatagramSocket
import java.net.InetAddress
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date
import java.util.Locale
import java.util.TimeZone
import java.util.concurrent.TimeUnit

enum class TimeSyncSource(val displayLabelArabic: String) {
    NTP("مزامنة ذرية • NTP"),
    HTTP_SERVER("مزامنة الشبكة • HTTPS"),
    PHONE_COMPANION("مزامنة من الهاتف"),
    MANUAL("ضبط يدوي مستقل"),
    UNSYNCED("توقيت الشاشة (بانتظار المزامنة)")
}

data class RegionPreset(
    val zoneId: String,
    val arabicName: String
)

data class AccurateTimeState(
    val anchorUtcMs: Long = 0L,
    val anchorElapsedMs: Long = 0L,
    val timeZoneId: String = "Africa/Cairo",
    val syncSource: TimeSyncSource = TimeSyncSource.UNSYNCED,
    val isSynced: Boolean = false,
    val isSyncing: Boolean = false,
    val lastSyncedAtMs: Long = 0L,
    val roundTripMs: Long = 0L,
    val lastError: String? = null
) {
    /**
     * Computes true UTC epoch milliseconds strictly using the monotonic hardware
     * elapsedRealtime() ticker so OS/TV system clock jumps can NEVER corrupt our clock.
     */
    fun currentTrueUtcMillis(elapsedNowMs: Long = SystemClock.elapsedRealtime()): Long {
        return if (isSynced && anchorUtcMs > 0L) {
            val delta = (elapsedNowMs - anchorElapsedMs).coerceAtLeast(0L)
            anchorUtcMs + delta
        } else {
            System.currentTimeMillis()
        }
    }

    fun resolvedTimeZone(): TimeZone {
        return TimeZone.getTimeZone(timeZoneId)
    }
}

/**
 * Monotonic, TV-Clock-Independent Time & Region Engine.
 *
 * Solves the Android TV system-clock drift / reset / wrong-timezone problem:
 * 1. Synchronizes true UTC time via direct SNTP (UDP port 123) or HTTPS Date/API fallback.
 * 2. Auto-detects the user's real geographic IANA timezone via HTTPS IP geolocation
 *    (falling back to user-selected or persisted region timezone, never blindly trusting TV defaults).
 * 3. Supports instant zero-internet time & timezone sync from the companion phone remote.
 * 4. Anchors time to SystemClock.elapsedRealtime() so even if the TV jumps to 1970 or +5h,
 *    the displayed clock stays 100% accurate and drift-free.
 */
class AccurateTimeManager(
    private val context: Context,
    private val prefsManager: PreferencesManager
) {
    companion object {
        private const val TAG = "AccurateTimeManager"
        private const val NTP_PORT = 123
        private const val NTP_PACKET_SIZE = 48
        private const val NTP_MODE_CLIENT = 3
        private const val NTP_VERSION = 3
        private const val TRANSMIT_TIME_OFFSET = 40
        private const val ORIGINATE_TIME_OFFSET = 24
        private const val RECEIVE_TIME_OFFSET = 32
        private const val OFFSET_1900_TO_1970 = 2208988800L

        private val NTP_SERVERS = listOf(
            "time.google.com",
            "time.cloudflare.com",
            "pool.ntp.org",
            "time.windows.com"
        )

        val REGION_PRESETS = listOf(
            RegionPreset("Africa/Cairo", "القاهرة (مصر)"),
            RegionPreset("Asia/Riyadh", "الرياض / مكة (السعودية)"),
            RegionPreset("Asia/Dubai", "دبي / أبوظبي (الإمارات)"),
            RegionPreset("Asia/Kuwait", "الكويت"),
            RegionPreset("Asia/Qatar", "الدوحة (قطر)"),
            RegionPreset("Asia/Bahrain", "المنامة (البحرين)"),
            RegionPreset("Asia/Muscat", "مسقط (عُمان)"),
            RegionPreset("Asia/Amman", "عمّان (الأردن)"),
            RegionPreset("Asia/Beirut", "بيروت (لبنان)"),
            RegionPreset("Asia/Baghdad", "بغداد (العراق)"),
            RegionPreset("Asia/Damascus", "دمشق (سوريا)"),
            RegionPreset("Asia/Jerusalem", "القدس (فلسطين)"),
            RegionPreset("Africa/Tripoli", "طرابلس (ليبيا)"),
            RegionPreset("Africa/Tunis", "تونس"),
            RegionPreset("Africa/Algiers", "الجزائر"),
            RegionPreset("Africa/Casablanca", "الدار البيضاء (المغرب)"),
            RegionPreset("Africa/Khartoum", "الخرطوم (السودان)"),
            RegionPreset("Europe/Istanbul", "إسطنبول (تركيا)"),
            RegionPreset("Europe/London", "لندن (بريطانيا)")
        )

        fun getRegionDisplayName(zoneId: String): String {
            return REGION_PRESETS.firstOrNull { it.zoneId == zoneId }?.arabicName
                ?: zoneId.substringAfterLast('/').replace('_', ' ')
        }

        /**
         * Pure function to compute monotonic clock time from an anchor,
         * cleanly testable on JVM without Android framework dependencies.
         */
        fun computeMonotonicUtcMillis(
            anchorUtcMs: Long,
            anchorElapsedMs: Long,
            currentElapsedMs: Long
        ): Long {
            val delta = (currentElapsedMs - anchorElapsedMs).coerceAtLeast(0L)
            return anchorUtcMs + delta
        }

        /**
         * Decodes an 8-byte NTP timestamp (seconds since 1900 + fractional seconds) into Unix epoch ms.
         */
        fun decodeNtpTimestamp(buffer: ByteArray, offset: Int): Long {
            var seconds = 0L
            for (i in 0 until 4) {
                seconds = (seconds shl 8) or (buffer[offset + i].toLong() and 0xFFL)
            }
            var fraction = 0L
            for (i in 4 until 8) {
                fraction = (fraction shl 8) or (buffer[offset + i].toLong() and 0xFFL)
            }
            val unixSeconds = seconds - OFFSET_1900_TO_1970
            val millisFromFraction = (fraction * 1000L) ushr 32
            return unixSeconds * 1000L + millisFromFraction
        }

        /**
         * Encodes Unix epoch milliseconds into an 8-byte NTP timestamp at buffer[offset..offset+7].
         */
        fun encodeNtpTimestamp(buffer: ByteArray, offset: Int, timeMs: Long) {
            val unixSeconds = timeMs / 1000L
            val ntpSeconds = unixSeconds + OFFSET_1900_TO_1970
            val remainderMs = timeMs - (unixSeconds * 1000L)
            val fraction = (remainderMs shl 32) / 1000L

            for (i in 0 until 4) {
                buffer[offset + i] = ((ntpSeconds shr ((3 - i) * 8)) and 0xFFL).toByte()
            }
            for (i in 0 until 4) {
                buffer[offset + 4 + i] = ((fraction shr ((3 - i) * 8)) and 0xFFL).toByte()
            }
        }
    }

    private val httpClient = OkHttpClient.Builder()
        .connectTimeout(4, TimeUnit.SECONDS)
        .readTimeout(4, TimeUnit.SECONDS)
        .build()

    private val _timeState = MutableStateFlow(buildInitialState())
    val timeState: StateFlow<AccurateTimeState> = _timeState.asStateFlow()

    private fun buildInitialState(): AccurateTimeState {
        val savedZone = prefsManager.getSavedTimeZoneId()
            ?: TimeZone.getDefault().id.takeIf { it.isNotBlank() && it != "GMT" && it != "UTC" }
            ?: "Africa/Cairo"

        val savedAnchor = prefsManager.getSavedTimeAnchor()
        val currentBoot = getCurrentBootCount()
        val elapsedNow = SystemClock.elapsedRealtime()

        if (savedAnchor != null &&
            currentBoot > 0 &&
            savedAnchor.bootCount == currentBoot &&
            elapsedNow >= savedAnchor.elapsedMs
        ) {
            val src = runCatching { TimeSyncSource.valueOf(savedAnchor.sourceName) }
                .getOrDefault(TimeSyncSource.NTP)
            return AccurateTimeState(
                anchorUtcMs = savedAnchor.utcMs,
                anchorElapsedMs = savedAnchor.elapsedMs,
                timeZoneId = savedZone,
                syncSource = src,
                isSynced = src != TimeSyncSource.UNSYNCED,
                lastSyncedAtMs = savedAnchor.utcMs
            )
        }

        return AccurateTimeState(
            timeZoneId = savedZone,
            syncSource = TimeSyncSource.UNSYNCED,
            isSynced = false
        )
    }

    private fun getCurrentBootCount(): Int {
        return try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.N) {
                Settings.Global.getInt(context.contentResolver, Settings.Global.BOOT_COUNT, -1)
            } else {
                -1
            }
        } catch (e: Exception) {
            -1
        }
    }

    /**
     * Synchronizes both true UTC time (via SNTP + HTTPS fallback) and geographic timezone.
     */
    suspend fun syncNow(detectRegion: Boolean = true): Boolean = withContext(Dispatchers.IO) {
        _timeState.update { it.copy(isSyncing = true, lastError = null) }

        var syncedUtcMs: Long? = null
        var syncSource: TimeSyncSource? = null
        var rttMs = 0L

        // 1. Try direct SNTP UDP servers first (highest precision)
        for (host in NTP_SERVERS) {
            val ntpResult = queryNtpServer(host)
            if (ntpResult != null) {
                syncedUtcMs = ntpResult.first
                rttMs = ntpResult.second
                syncSource = TimeSyncSource.NTP
                break
            }
        }

        // 2. Detect geographic region timezone + HTTPS time fallback
        var detectedZone: String? = null
        var httpUtcFallback: Long? = null

        if (detectRegion || syncedUtcMs == null) {
            val geoResult = queryIpTimezoneAndTime()
            detectedZone = geoResult.first
            httpUtcFallback = geoResult.second
        }

        // 3. If UDP NTP was blocked, try HTTPS Date headers from Google / Cloudflare
        if (syncedUtcMs == null) {
            val headerUtc = httpUtcFallback ?: queryHttpsDateHeader()
            if (headerUtc != null) {
                syncedUtcMs = headerUtc
                syncSource = TimeSyncSource.HTTP_SERVER
            }
        }

        val elapsedNow = SystemClock.elapsedRealtime()
        val finalZone = detectedZone ?: _timeState.value.timeZoneId
        if (detectedZone != null) {
            prefsManager.saveTimeZoneId(detectedZone)
        }

        if (syncedUtcMs != null && syncSource != null) {
            val bootCount = getCurrentBootCount()
            prefsManager.saveTimeAnchor(syncedUtcMs, elapsedNow, bootCount, syncSource.name)
            _timeState.update {
                it.copy(
                    anchorUtcMs = syncedUtcMs,
                    anchorElapsedMs = elapsedNow,
                    timeZoneId = finalZone,
                    syncSource = syncSource,
                    isSynced = true,
                    isSyncing = false,
                    lastSyncedAtMs = syncedUtcMs,
                    roundTripMs = rttMs,
                    lastError = null
                )
            }
            Log.i(TAG, "Time synchronized via $syncSource | UTC=$syncedUtcMs | TZ=$finalZone | RTT=${rttMs}ms")
            true
        } else {
            _timeState.update {
                it.copy(
                    timeZoneId = finalZone,
                    isSyncing = false,
                    lastError = "تعذر الوصول لخوادم التوقيت. يمكنك المزامنة من الهاتف أو الضبط اليدوي."
                )
            }
            false
        }
    }

    /**
     * Instantly calibrates the TV clock from the user's phone companion browser over local Wi-Fi.
     * Requires ZERO internet on the TV!
     */
    fun syncFromCompanionPhone(phoneEpochMs: Long, phoneTimeZoneId: String?) {
        if (phoneEpochMs < 1_577_836_800_000L) return // Sanity check (>= 2020-01-01)
        val elapsedNow = SystemClock.elapsedRealtime()
        val validZone = phoneTimeZoneId?.takeIf {
            it.isNotBlank() && TimeZone.getAvailableIDs().contains(it)
        } ?: _timeState.value.timeZoneId

        prefsManager.saveTimeZoneId(validZone)
        prefsManager.saveTimeAnchor(
            utcMs = phoneEpochMs,
            elapsedMs = elapsedNow,
            bootCount = getCurrentBootCount(),
            sourceName = TimeSyncSource.PHONE_COMPANION.name
        )

        _timeState.update {
            it.copy(
                anchorUtcMs = phoneEpochMs,
                anchorElapsedMs = elapsedNow,
                timeZoneId = validZone,
                syncSource = TimeSyncSource.PHONE_COMPANION,
                isSynced = true,
                isSyncing = false,
                lastSyncedAtMs = phoneEpochMs,
                lastError = null
            )
        }
        Log.i(TAG, "Time synchronized from Phone Companion | UTC=$phoneEpochMs | TZ=$validZone")
    }

    /**
     * Allows manual local time calibration when completely offline.
     */
    fun setManualTime(hour24: Int, minute: Int, zoneId: String = _timeState.value.timeZoneId) {
        val validZone = zoneId.takeIf { TimeZone.getAvailableIDs().contains(it) } ?: "Africa/Cairo"
        val tz = TimeZone.getTimeZone(validZone)

        // Use current anchored date (or fallback if date >= 2024, else keep current date)
        val baseMillis = _timeState.value.currentTrueUtcMillis()
        val cal = Calendar.getInstance(tz).apply {
            timeInMillis = baseMillis
            set(Calendar.HOUR_OF_DAY, hour24.coerceIn(0, 23))
            set(Calendar.MINUTE, minute.coerceIn(0, 59))
            set(Calendar.SECOND, 0)
            set(Calendar.MILLISECOND, 0)
        }

        val manualUtcMs = cal.timeInMillis
        val elapsedNow = SystemClock.elapsedRealtime()

        prefsManager.saveTimeZoneId(validZone)
        prefsManager.saveTimeAnchor(
            utcMs = manualUtcMs,
            elapsedMs = elapsedNow,
            bootCount = getCurrentBootCount(),
            sourceName = TimeSyncSource.MANUAL.name
        )

        _timeState.update {
            it.copy(
                anchorUtcMs = manualUtcMs,
                anchorElapsedMs = elapsedNow,
                timeZoneId = validZone,
                syncSource = TimeSyncSource.MANUAL,
                isSynced = true,
                isSyncing = false,
                lastSyncedAtMs = manualUtcMs,
                lastError = null
            )
        }
    }

    fun setTimeZone(zoneId: String) {
        if (!TimeZone.getAvailableIDs().contains(zoneId)) return
        prefsManager.saveTimeZoneId(zoneId)
        _timeState.update { it.copy(timeZoneId = zoneId) }
    }

    private fun queryNtpServer(host: String): Pair<Long, Long>? {
        var socket: DatagramSocket? = null
        return try {
            socket = DatagramSocket().apply { soTimeout = 3000 }
            val address = InetAddress.getByName(host)
            val buffer = ByteArray(NTP_PACKET_SIZE)
            buffer[0] = ((NTP_VERSION shl 3) or NTP_MODE_CLIENT).toByte()

            val t1Elapsed = SystemClock.elapsedRealtime()
            val t1System = System.currentTimeMillis()
            encodeNtpTimestamp(buffer, TRANSMIT_TIME_OFFSET, t1System)

            val request = DatagramPacket(buffer, buffer.size, address, NTP_PORT)
            socket.send(request)

            val response = DatagramPacket(buffer, buffer.size)
            socket.receive(response)
            val t4Elapsed = SystemClock.elapsedRealtime()
            val rtt = (t4Elapsed - t1Elapsed).coerceAtLeast(0L)
            val t4System = t1System + rtt

            val originateTime = decodeNtpTimestamp(buffer, ORIGINATE_TIME_OFFSET)
            val receiveTime = decodeNtpTimestamp(buffer, RECEIVE_TIME_OFFSET)
            val transmitTime = decodeNtpTimestamp(buffer, TRANSMIT_TIME_OFFSET)

            val t1 = if (originateTime > 0L) originateTime else t1System
            val clockOffset = ((receiveTime - t1) + (transmitTime - t4System)) / 2L
            val trueUtcMs = t4System + clockOffset

            if (trueUtcMs > 1_577_836_800_000L) {
                Pair(trueUtcMs, rtt)
            } else {
                null
            }
        } catch (e: Exception) {
            Log.w(TAG, "SNTP query failed for $host: ${e.message}")
            null
        } finally {
            try {
                socket?.close()
            } catch (_: Exception) {
            }
        }
    }

    private fun queryIpTimezoneAndTime(): Pair<String?, Long?> {
        // 1. ipapi.co/json/ (HTTPS, returns timezone + utc_offset)
        try {
            val req = Request.Builder()
                .url("https://ipapi.co/json/")
                .header("User-Agent", "QuranTV/1.0")
                .build()
            httpClient.newCall(req).execute().use { resp ->
                if (resp.isSuccessful) {
                    val body = resp.body?.string()
                    if (!body.isNullOrBlank()) {
                        val json = JSONObject(body)
                        val tz = json.optString("timezone").takeIf {
                            it.isNotBlank() && TimeZone.getAvailableIDs().contains(it)
                        }
                        val headerTime = parseHttpDateHeader(resp.header("Date"))
                        if (tz != null) return Pair(tz, headerTime)
                    }
                }
            }
        } catch (e: Exception) {
            Log.w(TAG, "ipapi.co failed: ${e.message}")
        }

        // 2. ipwho.is (HTTPS, returns timezone.id)
        try {
            val req = Request.Builder()
                .url("https://ipwho.is/")
                .header("User-Agent", "QuranTV/1.0")
                .build()
            httpClient.newCall(req).execute().use { resp ->
                if (resp.isSuccessful) {
                    val body = resp.body?.string()
                    if (!body.isNullOrBlank()) {
                        val json = JSONObject(body)
                        val tz = json.optJSONObject("timezone")?.optString("id")?.takeIf {
                            it.isNotBlank() && TimeZone.getAvailableIDs().contains(it)
                        }
                        val headerTime = parseHttpDateHeader(resp.header("Date"))
                        if (tz != null) return Pair(tz, headerTime)
                    }
                }
            }
        } catch (e: Exception) {
            Log.w(TAG, "ipwho.is failed: ${e.message}")
        }

        // 3. worldtimeapi.org/api/ip (HTTPS, returns both unixtime and timezone)
        try {
            val req = Request.Builder()
                .url("https://worldtimeapi.org/api/ip")
                .header("User-Agent", "QuranTV/1.0")
                .build()
            httpClient.newCall(req).execute().use { resp ->
                if (resp.isSuccessful) {
                    val body = resp.body?.string()
                    if (!body.isNullOrBlank()) {
                        val json = JSONObject(body)
                        val tz = json.optString("timezone").takeIf {
                            it.isNotBlank() && TimeZone.getAvailableIDs().contains(it)
                        }
                        val unixSec = json.optLong("unixtime", 0L)
                        val utcMs = if (unixSec > 0L) unixSec * 1000L else parseHttpDateHeader(resp.header("Date"))
                        if (tz != null || utcMs != null) return Pair(tz, utcMs)
                    }
                }
            }
        } catch (e: Exception) {
            Log.w(TAG, "worldtimeapi.org failed: ${e.message}")
        }

        return Pair(null, null)
    }

    private fun queryHttpsDateHeader(): Long? {
        val urls = listOf("https://www.google.com/generate_204", "https://1.1.1.1/cdn-cgi/trace")
        for (url in urls) {
            try {
                val req = Request.Builder().url(url).head().build()
                httpClient.newCall(req).execute().use { resp ->
                    val parsed = parseHttpDateHeader(resp.header("Date"))
                    if (parsed != null && parsed > 1_577_836_800_000L) {
                        return parsed
                    }
                }
            } catch (e: Exception) {
                Log.w(TAG, "HTTPS Date header failed for $url: ${e.message}")
            }
        }
        return null
    }

    private fun parseHttpDateHeader(dateStr: String?): Long? {
        if (dateStr.isNullOrBlank()) return null
        return try {
            val fmt = SimpleDateFormat("EEE, dd MMM yyyy HH:mm:ss zzz", Locale.US).apply {
                timeZone = TimeZone.getTimeZone("GMT")
            }
            fmt.parse(dateStr)?.time
        } catch (e: Exception) {
            null
        }
    }
}
