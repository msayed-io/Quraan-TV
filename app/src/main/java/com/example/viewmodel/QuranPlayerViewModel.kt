package com.example.viewmodel

import android.app.Application
import android.content.Context
import android.media.AudioManager
import android.media.MediaMetadataRetriever
import android.os.SystemClock
import android.util.Log
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.example.data.AudioTrack
import com.example.data.PreferencesManager
import com.example.data.QuranMediaSaver
import com.example.data.QuranScanner
import com.example.data.ReciterCategorizer
import com.example.data.ReciterCategory
import com.example.data.RepeatMode
import com.example.data.SavedAudioResult
import com.example.player.AudioServiceBridge
import com.example.player.LocalHttpServer
import com.example.player.QuranAudioPlayer
import com.example.player.QuranAudioService
import com.example.time.AccurateTimeManager
import com.example.time.AccurateTimeState
import java.io.File
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext

enum class ViewMode {
    ALL,
    FAVORITES
}

enum class NoticeType {
    INFO,
    SUCCESS,
    TIMER,
    NIGHT,
    RENAME,
    DELETE,
    WARNING,
    ERROR
}

data class AppNotice(
    val id: Long,
    val message: String,
    val type: NoticeType = NoticeType.INFO
)

data class QuranPlayerUiState(
    val tracks: List<AudioTrack> = emptyList(),
    val currentTrack: AudioTrack? = null,
    val currentTrackIndex: Int = -1,
    val isPlaying: Boolean = false,
    val isBuffering: Boolean = false,
    val currentPositionMs: Long = 0L,
    val durationMs: Long = 0L,
    val progress: Float = 0f,
    val repeatMode: RepeatMode = RepeatMode.ALL,
    val isShuffle: Boolean = false,
    val hasStoragePermission: Boolean = false,
    val isLoadingFiles: Boolean = false,
    
    // New Advanced Features State
    val favorites: Set<String> = emptySet(),
    val currentViewMode: ViewMode = ViewMode.ALL,
    val searchQuery: String = "",
    val isSearchActive: Boolean = false,
    val sleepTimerMinutes: Int? = null,
    val sleepTimerRemainingSeconds: Int = 0,
    val sleepUntilEndOfTrack: Boolean = false,
    val isScreensaverActive: Boolean = false,

    // Smart Categorization
    val categories: List<ReciterCategory> = emptyList(),
    val selectedCategoryId: String = "all",

    // Night Audio Mode (Vocal Booster)
    val isNightMode: Boolean = false,

    // Volume & Audio Control (0..100)
    val volumePercent: Int = 100,
    val isMuted: Boolean = false,

    // Local HTTP Server
    val localServerIp: String? = null,
    val isQrDialogVisible: Boolean = false,
    val isTimeDialogVisible: Boolean = false,

    // Unified Compact Floating Top Capsule Notice
    val topNotice: AppNotice? = null
)

class QuranPlayerViewModel(application: Application) : AndroidViewModel(application) {

    companion object {
        private fun getCurrentSystemVolumePercent(audioManager: AudioManager): Int {
            return try {
                val max = audioManager.getStreamMaxVolume(AudioManager.STREAM_MUSIC)
                val current = audioManager.getStreamVolume(AudioManager.STREAM_MUSIC)
                if (max > 0) ((current.toFloat() / max) * 100).toInt().coerceIn(0, 100) else 100
            } catch (e: Exception) {
                100
            }
        }
    }

    private val prefsManager = PreferencesManager(application.applicationContext)
    private val audioManager = application.getSystemService(Context.AUDIO_SERVICE) as AudioManager
    private val accurateTimeManager = AccurateTimeManager(application.applicationContext, prefsManager)
    val timeState: StateFlow<AccurateTimeState> = accurateTimeManager.timeState

    private val _uiState = MutableStateFlow(
        QuranPlayerUiState(
            favorites = prefsManager.getFavorites(),
            isNightMode = prefsManager.isNightMode(),
            volumePercent = getCurrentSystemVolumePercent(application.getSystemService(Context.AUDIO_SERVICE) as AudioManager),
            isMuted = (getCurrentSystemVolumePercent(application.getSystemService(Context.AUDIO_SERVICE) as AudioManager)) == 0
        )
    )
    val uiState: StateFlow<QuranPlayerUiState> = _uiState.asStateFlow()

    private var progressJob: Job? = null
    private var sleepTimerJob: Job? = null
    private var timeSyncJob: Job? = null
    private var noticeJob: Job? = null
    private var onSleepFinishedCallback: (() -> Unit)? = null
    private var localServer: LocalHttpServer? = null

    private val player = QuranAudioPlayer(
        context = application.applicationContext,
        onTrackCompleted = { handleTrackCompleted() },
        onError = { msg ->
            _uiState.update {
                it.copy(
                    isPlaying = false,
                    isBuffering = false
                )
            }
            showTransientNotice(msg, NoticeType.ERROR, durationMs = 3000L)
            stopProgressTracker()
            QuranAudioService.updateService(getApplication(), _uiState.value.currentTrack, false)
        }
    )

    init {
        // Initialize player night mode state from preferences
        val initialNightMode = prefsManager.isNightMode()
        player.setNightMode(initialNightMode)

        // Connect AudioServiceBridge for TV remote / status notification actions
        AudioServiceBridge.onPlayPause = { togglePlayPause() }
        AudioServiceBridge.onNext = { playNext() }
        AudioServiceBridge.onPrev = { playPrevious() }
        AudioServiceBridge.onStop = {
            pausePlayback()
            QuranAudioService.stopService(getApplication())
        }

        // Initialize and start the local companion server
        startLocalServer()

        // Start independent monotonic clock synchronization (NTP + Region + periodic refresh)
        startPeriodicTimeSync()
    }

    private fun startLocalServer() {
        val ip = LocalHttpServer.getLocalIpAddress()
        _uiState.update { it.copy(localServerIp = ip) }
        
        if (localServer == null) {
            localServer = LocalHttpServer(
                port = 8080,
                onPlayPause = { togglePlayPause() },
                onNext = { playNext() },
                onPrev = { playPrevious() },
                onSearch = { setSearchQuery(it) },
                onPlayTrack = { id ->
                    val track = _uiState.value.tracks.find { it.id == id }
                    if (track != null) {
                        selectAndPlayTrack(track)
                    }
                },
                onToggleFavorite = { path ->
                    val track = _uiState.value.tracks.find { it.filePath == path || it.id == path }
                    if (track != null) {
                        toggleFavorite(track)
                    }
                },
                onToggleNightMode = { toggleNightMode() },
                onSetSleepTimer = { mins -> setSleepTimer(mins) },
                onToggleShuffle = { toggleShuffle() },
                onToggleRepeat = { cycleRepeatMode() },
                onSetVolume = { vol -> setVolumePercent(vol) },
                onAdjustVolume = { delta -> adjustVolumeDelta(delta) },
                onToggleMute = { toggleMute() },
                appContext = getApplication<Application>().applicationContext,
                cacheDir = getApplication<Application>().cacheDir,
                onPlayCustomAudio = { savedResult, playNow -> playCastedAudio(savedResult, playNow) },
                onSyncTime = { epochMs, tz -> syncTimeFromPhone(epochMs, tz) },
                onSeekMs = { posMs -> seekToMs(posMs) },
                onRenameTrack = { id, newTitle, newReciter ->
                    runBlocking { renameTrackSync(id, newTitle, newReciter) }
                },
                onDeleteTrack = { id ->
                    runBlocking { deleteTrackSync(id) }
                },
                getCurrentState = { _uiState.value }
            ).apply {
                start()
            }
        }
    }

    fun onPermissionResult(granted: Boolean) {
        val wasGranted = _uiState.value.hasStoragePermission
        _uiState.update { it.copy(hasStoragePermission = granted) }
        if (granted && (_uiState.value.tracks.isEmpty() || !wasGranted)) {
            loadAudioFiles()
        }
    }

    fun loadAudioFiles() {
        viewModelScope.launch {
            val existingTracks = _uiState.value.tracks
            val cachedTracks = if (existingTracks.isEmpty()) {
                QuranScanner.loadCachedLibrary(getApplication())
            } else {
                existingTracks
            }

            if (cachedTracks.isNotEmpty()) {
                applyScannedTracks(
                    tracks = cachedTracks,
                    isInitialFastCache = true
                )
            } else {
                _uiState.update { it.copy(isLoadingFiles = true) }
            }

            try {
                val scannedTracks = QuranScanner.scanDownloadFolder(
                    context = getApplication(),
                    cachedTracks = cachedTracks
                ).distinctBy { it.fileName.lowercase() }

                val changed = cachedTracks.isEmpty() || tracksDiffer(cachedTracks, scannedTracks)
                if (changed) {
                    applyScannedTracks(
                        tracks = scannedTracks,
                        isInitialFastCache = false
                    )
                } else {
                    _uiState.update { it.copy(isLoadingFiles = false) }
                }
            } catch (e: Exception) {
                if (cachedTracks.isEmpty()) {
                    _uiState.update {
                        it.copy(
                            isLoadingFiles = false,
                            tracks = emptyList()
                        )
                    }
                    showTransientNotice("تعذر فحص ملفات التخزين", NoticeType.ERROR, durationMs = 3000L)
                } else {
                    _uiState.update { it.copy(isLoadingFiles = false) }
                }
            }
        }
    }

    private fun tracksDiffer(oldList: List<AudioTrack>, newList: List<AudioTrack>): Boolean {
        if (oldList.size != newList.size) return true
        for (i in oldList.indices) {
            val a = oldList[i]
            val b = newList[i]
            if (a.id != b.id || a.sizeBytes != b.sizeBytes || a.durationMs != b.durationMs || a.lastModifiedMs != b.lastModifiedMs) {
                return true
            }
        }
        return false
    }

    private fun applyScannedTracks(tracks: List<AudioTrack>, isInitialFastCache: Boolean) {
        val lastTrackPath = prefsManager.getLastTrackPath()
        val generatedCategories = ReciterCategorizer.categorize(tracks)

        _uiState.update { state ->
            val current = state.currentTrack
            val selected = current?.let { curr ->
                tracks.find { it.filePath == curr.filePath } ?: curr
            } ?: lastTrackPath?.let { path ->
                tracks.find { it.filePath == path }
            } ?: tracks.firstOrNull()

            val selectedIndex = if (selected != null) tracks.indexOfFirst { it.id == selected.id } else -1

            // Smart Per-Track Resume restoration (STRICTLY WITHOUT auto-play on startup)
            val savedPosMs = if (!state.isPlaying && !player.hasActivePlayer && selected != null) {
                val rawSaved = prefsManager.getTrackPosition(selected.filePath)
                if (selected.durationMs > 0L && rawSaved >= selected.durationMs - 2500L) 0L else rawSaved
            } else {
                state.currentPositionMs
            }

            val duration = selected?.durationMs?.takeIf { it > 0 } ?: state.durationMs
            val prog = if (duration > 0) (savedPosMs.toFloat() / duration).coerceIn(0f, 1f) else 0f

            val validCategoryId = if (generatedCategories.any { it.id == state.selectedCategoryId }) {
                state.selectedCategoryId
            } else {
                ReciterCategorizer.ALL_CATEGORY_ID
            }

            state.copy(
                tracks = tracks,
                categories = generatedCategories,
                selectedCategoryId = validCategoryId,
                currentTrack = selected,
                currentTrackIndex = selectedIndex,
                currentPositionMs = savedPosMs,
                durationMs = duration,
                progress = prog,
                isLoadingFiles = if (isInitialFastCache) false else false
            )
        }
    }

    fun selectAndPlayTrack(track: AudioTrack) {
        saveBookmark()
        val tracks = _uiState.value.tracks
        val index = tracks.indexOfFirst { it.id == track.id }

        val rawSavedMs = if (track.filePath.isNotBlank()) prefsManager.getTrackPosition(track.filePath) else 0L
        val resumeMs = if (track.durationMs > 0L && rawSavedMs >= track.durationMs - 2500L) 0L else rawSavedMs
        val initialProg = if (track.durationMs > 0L && resumeMs > 0L) {
            (resumeMs.toFloat() / track.durationMs).coerceIn(0f, 1f)
        } else {
            0f
        }

        _uiState.update {
            it.copy(
                currentTrack = track,
                currentTrackIndex = index,
                isBuffering = true,
                isPlaying = false,
                currentPositionMs = resumeMs,
                durationMs = track.durationMs,
                progress = initialProg
            )
        }

        if (track.filePath.isNotBlank()) {
            prefsManager.saveBookmark(track.filePath, resumeMs)
        }

        if (resumeMs > 5000L) {
            showTransientNotice(
                "استئناف من ${AudioTrack.formatDuration(resumeMs)}",
                NoticeType.INFO,
                durationMs = 2400L
            )
        }

        player.playTrack(track, startPositionMs = resumeMs) {
            val actualDuration = player.duration
            val effectiveDuration = if (actualDuration > 0) actualDuration else track.durationMs
            val currentPos = player.currentPosition.takeIf { it > 0 } ?: resumeMs
            val prog = if (effectiveDuration > 0) (currentPos.toFloat() / effectiveDuration).coerceIn(0f, 1f) else 0f

            _uiState.update {
                it.copy(
                    isPlaying = true,
                    isBuffering = false,
                    currentPositionMs = currentPos,
                    durationMs = effectiveDuration,
                    progress = prog
                )
            }
            startProgressTracker()
            // Keep background foreground service in sync for seamless TV home-screen playback
            QuranAudioService.updateService(getApplication(), track, true)
        }
    }

    fun togglePlayPause() {
        val state = _uiState.value
        val track = state.currentTrack ?: state.tracks.firstOrNull() ?: return

        if (state.currentTrack == null || !player.hasActivePlayer) {
            selectAndPlayTrack(track)
            return
        }

        if (state.isPlaying) {
            pausePlayback()
        } else {
            if (player.isPlaying) {
                _uiState.update { it.copy(isPlaying = true) }
                startProgressTracker()
                QuranAudioService.updateService(getApplication(), state.currentTrack, true)
            } else {
                player.resume()
                _uiState.update { it.copy(isPlaying = true) }
                startProgressTracker()
                QuranAudioService.updateService(getApplication(), state.currentTrack, true)
            }
        }
    }

    fun pausePlayback() {
        val curr = _uiState.value.currentTrack
        saveBookmark()
        player.pause {
            _uiState.update { it.copy(isPlaying = false) }
        }
        _uiState.update { it.copy(isPlaying = false) }
        stopProgressTracker()
        QuranAudioService.updateService(getApplication(), curr, false)
    }

    // =========================================================================
    // SMART RECITERS & CATEGORIZATION
    // =========================================================================
    fun selectCategory(categoryId: String) {
        _uiState.update { it.copy(selectedCategoryId = categoryId) }
    }

    // =========================================================================
    // NIGHT AUDIO MODE (VOCAL BOOSTER EQUALIZER)
    // =========================================================================
    fun toggleNightMode() {
        val newMode = !_uiState.value.isNightMode
        prefsManager.setNightMode(newMode)
        player.setNightMode(newMode)
        _uiState.update { it.copy(isNightMode = newMode) }
        showTransientNotice(
            if (newMode) "تم تفعيل الوضع الليلي" else "تم إيقاف الوضع الليلي",
            NoticeType.NIGHT,
            durationMs = 2200L
        )
    }

    // =========================================================================
    // FAVORITES & VIEW MODE
    // =========================================================================
    fun toggleFavorite(track: AudioTrack) {
        val added = prefsManager.toggleFavorite(track.filePath)
        _uiState.update { it.copy(favorites = prefsManager.getFavorites()) }
        showTransientNotice(
            if (added) "أُضيفت للمفضلة" else "أُزيلت من المفضلة",
            NoticeType.INFO,
            durationMs = 2000L
        )
    }

    fun setViewMode(mode: ViewMode) {
        _uiState.update { it.copy(currentViewMode = mode) }
    }

    // =========================================================================
    // SEARCH PANEL
    // =========================================================================
    fun setSearchQuery(query: String) {
        _uiState.update { it.copy(searchQuery = query) }
    }

    fun toggleSearchActive(active: Boolean) {
        _uiState.update { 
            it.copy(
                isSearchActive = active,
                searchQuery = if (!active) "" else it.searchQuery
            ) 
        }
    }

    // =========================================================================
    // SLEEP TIMER (MONOTONIC REALTIME + END OF CURRENT SURAH)
    // =========================================================================
    fun setSleepTimer(minutes: Int?, onFinish: (() -> Unit)? = null) {
        if (minutes == -1) {
            setSleepUntilEndOfTrack()
            return
        }

        sleepTimerJob?.cancel()
        sleepTimerJob = null
        onSleepFinishedCallback = onFinish

        val wasActive = _uiState.value.sleepTimerMinutes != null || _uiState.value.sleepUntilEndOfTrack

        if (minutes == null || minutes <= 0) {
            _uiState.update {
                it.copy(
                    sleepTimerMinutes = null,
                    sleepTimerRemainingSeconds = 0,
                    sleepUntilEndOfTrack = false
                )
            }
            if (wasActive) {
                showTransientNotice("تم إيقاف مؤقت النوم", NoticeType.TIMER, durationMs = 2200L)
            }
            return
        }

        val totalSeconds = minutes * 60
        val deadlineElapsedMs = SystemClock.elapsedRealtime() + (minutes * 60_000L)
        _uiState.update {
            it.copy(
                sleepTimerMinutes = minutes,
                sleepTimerRemainingSeconds = totalSeconds,
                sleepUntilEndOfTrack = false
            )
        }
        showTransientNotice("المؤقت: بعد $minutes دقيقة", NoticeType.TIMER, durationMs = 2500L)

        sleepTimerJob = viewModelScope.launch {
            while (isActive) {
                val remainingMs = deadlineElapsedMs - SystemClock.elapsedRealtime()
                if (remainingMs <= 0L) break

                val remainingSec = ((remainingMs + 999L) / 1000L).toInt().coerceAtLeast(1)
                if (_uiState.value.sleepTimerRemainingSeconds != remainingSec) {
                    _uiState.update { it.copy(sleepTimerRemainingSeconds = remainingSec) }
                }
                delay(500L)
            }

            if (isActive) {
                executeSleepStop("انتهى المؤقت — تم الإيقاف")
                onSleepFinishedCallback?.invoke()
            }
        }
    }

    fun setSleepUntilEndOfTrack() {
        sleepTimerJob?.cancel()
        sleepTimerJob = null
        onSleepFinishedCallback = null
        _uiState.update {
            it.copy(
                sleepTimerMinutes = null,
                sleepTimerRemainingSeconds = 0,
                sleepUntilEndOfTrack = true
            )
        }
        showTransientNotice("سيتوقف بنهاية السورة", NoticeType.TIMER, durationMs = 2500L)
    }

    private fun executeSleepStop(noticeText: String) {
        saveBookmark()
        player.pauseImmediately()
        stopProgressTracker()
        QuranAudioService.stopService(getApplication())
        _uiState.update {
            it.copy(
                isPlaying = false,
                sleepTimerMinutes = null,
                sleepTimerRemainingSeconds = 0,
                sleepUntilEndOfTrack = false
            )
        }
        showTransientNotice(noticeText, NoticeType.TIMER, durationMs = 2800L)
    }

    // =========================================================================
    // SCREENSAVER
    // =========================================================================
    fun setScreensaverActive(active: Boolean) {
        _uiState.update { it.copy(isScreensaverActive = active) }
    }

    // =========================================================================
    // PER-TRACK SMART RESUME / BOOKMARK SAVING
    // =========================================================================
    fun saveBookmark() {
        val state = _uiState.value
        val curr = state.currentTrack ?: return
        val pos = if (player.hasActivePlayer) player.currentPosition else state.currentPositionMs
        if (curr.filePath.isNotBlank() && pos >= 0L) {
            prefsManager.saveBookmark(curr.filePath, pos)
        }
    }

    fun playNext() {
        val state = _uiState.value
        if (state.tracks.isEmpty()) return

        val nextIndex = if (state.isShuffle) {
            state.tracks.indices.random()
        } else {
            if (state.currentTrackIndex < state.tracks.size - 1) {
                state.currentTrackIndex + 1
            } else {
                0
            }
        }

        val nextTrack = state.tracks.getOrNull(nextIndex) ?: return
        selectAndPlayTrack(nextTrack)
    }

    fun playPrevious() {
        val state = _uiState.value
        if (state.tracks.isEmpty()) return

        if (player.currentPosition > 3000) {
            player.seekTo(0)
            _uiState.update { it.copy(currentPositionMs = 0L, progress = 0f) }
            return
        }

        val prevIndex = if (state.isShuffle) {
            state.tracks.indices.random()
        } else {
            if (state.currentTrackIndex > 0) {
                state.currentTrackIndex - 1
            } else {
                state.tracks.size - 1
            }
        }

        val prevTrack = state.tracks.getOrNull(prevIndex) ?: return
        selectAndPlayTrack(prevTrack)
    }

    fun seekToFraction(fraction: Float) {
        val total = (if (player.hasActivePlayer) player.duration else 0L).takeIf { it > 0 }
            ?: _uiState.value.durationMs
        if (total > 0) {
            val targetMs = (fraction * total).toLong().coerceIn(0L, total)
            seekToMs(targetMs)
        }
    }

    fun seekToMs(positionMs: Long) {
        val total = (if (player.hasActivePlayer) player.duration else 0L).takeIf { it > 0 }
            ?: _uiState.value.durationMs
        val clamped = if (total > 0) positionMs.coerceIn(0L, total) else positionMs.coerceAtLeast(0L)
        if (player.hasActivePlayer) {
            player.seekTo(clamped)
            updateCurrentProgressManually()
        } else {
            val prog = if (total > 0) (clamped.toFloat() / total).coerceIn(0f, 1f) else 0f
            _uiState.update { it.copy(currentPositionMs = clamped, progress = prog) }
        }
        _uiState.value.currentTrack?.filePath?.takeIf { it.isNotBlank() }?.let {
            prefsManager.saveBookmark(it, clamped)
        }
    }

    fun cycleRepeatMode() {
        _uiState.update {
            val nextMode = when (it.repeatMode) {
                RepeatMode.ALL -> RepeatMode.ONE
                RepeatMode.ONE -> RepeatMode.OFF
                RepeatMode.OFF -> RepeatMode.ALL
            }
            it.copy(repeatMode = nextMode)
        }
    }

    fun toggleShuffle() {
        _uiState.update { it.copy(isShuffle = !it.isShuffle) }
    }

    fun clearNoticeMessage() {
        noticeJob?.cancel()
        _uiState.update { it.copy(topNotice = null) }
    }

    private fun abbreviateName(name: String, maxLen: Int = 18): String {
        val clean = name.trim()
        return if (clean.length <= maxLen) clean else clean.take(maxLen - 1).trimEnd() + "…"
    }

    private fun showTransientNotice(
        message: String,
        type: NoticeType = NoticeType.INFO,
        durationMs: Long = 2600L
    ) {
        noticeJob?.cancel()
        val notice = AppNotice(id = SystemClock.elapsedRealtimeNanos(), message = message, type = type)
        _uiState.update { it.copy(topNotice = notice) }
        noticeJob = viewModelScope.launch {
            delay(durationMs)
            _uiState.update { state ->
                if (state.topNotice?.id == notice.id) state.copy(topNotice = null) else state
            }
        }
    }

    // =========================================================================
    // REMOTE & LOCAL FILE MANAGER (RENAME & DELETE)
    // =========================================================================
    fun renameTrack(track: AudioTrack, newTitleInput: String, newReciterInput: String? = null) {
        viewModelScope.launch {
            renameTrackSync(track.id, newTitleInput, newReciterInput)
        }
    }

    fun deleteTrack(track: AudioTrack) {
        viewModelScope.launch {
            deleteTrackSync(track.id)
        }
    }

    private suspend fun renameTrackSync(
        trackId: String,
        newTitleInput: String,
        newReciterInput: String?
    ): Pair<Boolean, String> {
        val state = _uiState.value
        val target = state.tracks.find { it.id == trackId }
            ?: return Pair(false, "لم يتم العثور على التلاوة")

        return try {
            val appCtx = getApplication<Application>().applicationContext
            val renamed = withContext(Dispatchers.IO) {
                QuranMediaSaver.renameTrackFile(appCtx, target, newTitleInput, newReciterInput)
            }

            prefsManager.updateFavoritePath(target.filePath, renamed.filePath)
            prefsManager.moveTrackPosition(target.filePath, renamed.filePath)

            val updatedTrack = target.copy(
                id = "file_${renamed.filePath.hashCode()}",
                title = renamed.title,
                surahNameArabic = renamed.title,
                reciterOrSubtitle = renamed.subtitle,
                fileName = renamed.fileName,
                filePath = renamed.filePath,
                uri = renamed.uri,
                lastModifiedMs = renamed.lastModifiedMs,
                reciterName = renamed.reciterName
            )

            var updatedListForCache: List<AudioTrack> = emptyList()
            withContext(Dispatchers.Main.immediate) {
                _uiState.update { s ->
                    val newList = s.tracks.map { if (it.id == target.id) updatedTrack else it }
                    updatedListForCache = newList
                    val newCats = ReciterCategorizer.categorize(newList)
                    val validCatId = if (newCats.any { it.id == s.selectedCategoryId }) {
                        s.selectedCategoryId
                    } else {
                        ReciterCategorizer.ALL_CATEGORY_ID
                    }
                    val isCurr = s.currentTrack?.id == target.id
                    val updatedCurr = if (isCurr) updatedTrack else s.currentTrack
                    val newCurrIndex = updatedCurr?.let { c -> newList.indexOfFirst { it.id == c.id } } ?: -1

                    s.copy(
                        tracks = newList,
                        categories = newCats,
                        selectedCategoryId = validCatId,
                        currentTrack = updatedCurr,
                        currentTrackIndex = newCurrIndex,
                        favorites = prefsManager.getFavorites()
                    )
                }
                if (_uiState.value.currentTrack?.id == updatedTrack.id && _uiState.value.isPlaying) {
                    QuranAudioService.updateService(appCtx, updatedTrack, true)
                }
            }

            if (updatedListForCache.isNotEmpty()) {
                QuranScanner.saveLibraryCache(appCtx, updatedListForCache)
            }

            val shortTitle = abbreviateName(updatedTrack.title)
            withContext(Dispatchers.Main.immediate) {
                showTransientNotice("تم التعديل: $shortTitle", NoticeType.RENAME, durationMs = 2600L)
            }
            Pair(true, "تم تعديل الاسم بنجاح")
        } catch (e: Exception) {
            val err = e.message ?: "تعذر تعديل التلاوة"
            withContext(Dispatchers.Main.immediate) {
                showTransientNotice(err, NoticeType.ERROR, durationMs = 3000L)
            }
            Pair(false, err)
        }
    }

    private suspend fun deleteTrackSync(trackId: String): Pair<Boolean, String> {
        val state = _uiState.value
        val target = state.tracks.find { it.id == trackId }
            ?: return Pair(false, "لم يتم العثور على التلاوة")

        return try {
            val appCtx = getApplication<Application>().applicationContext
            val wasCurrent = state.currentTrack?.id == target.id

            if (wasCurrent) {
                withContext(Dispatchers.Main.immediate) {
                    player.pauseImmediately()
                    stopProgressTracker()
                    QuranAudioService.stopService(appCtx)
                }
            }

            withContext(Dispatchers.IO) {
                QuranMediaSaver.deleteTrackFile(appCtx, target)
            }

            prefsManager.removeFavorite(target.filePath)
            prefsManager.clearTrackPosition(target.filePath)

            var updatedListForCache: List<AudioTrack> = emptyList()
            withContext(Dispatchers.Main.immediate) {
                _uiState.update { s ->
                    val oldIdx = s.tracks.indexOfFirst { it.id == target.id }
                    val newList = s.tracks.filterNot { it.id == target.id }
                    updatedListForCache = newList
                    val newCats = ReciterCategorizer.categorize(newList)
                    val validCatId = if (newCats.any { it.id == s.selectedCategoryId }) {
                        s.selectedCategoryId
                    } else {
                        ReciterCategorizer.ALL_CATEGORY_ID
                    }

                    val nextTrack = if (wasCurrent) {
                        newList.getOrNull(oldIdx.coerceAtMost((newList.size - 1).coerceAtLeast(0)))
                    } else {
                        s.currentTrack
                    }
                    val nextIndex = nextTrack?.let { c -> newList.indexOfFirst { it.id == c.id } } ?: -1
                    val nextPos = if (wasCurrent && nextTrack != null) {
                        val saved = prefsManager.getTrackPosition(nextTrack.filePath)
                        if (nextTrack.durationMs > 0L && saved >= nextTrack.durationMs - 2500L) 0L else saved
                    } else if (wasCurrent) {
                        0L
                    } else {
                        s.currentPositionMs
                    }
                    val nextDur = if (wasCurrent) (nextTrack?.durationMs ?: 0L) else s.durationMs
                    val nextProg = if (nextDur > 0L) (nextPos.toFloat() / nextDur).coerceIn(0f, 1f) else 0f

                    s.copy(
                        tracks = newList,
                        categories = newCats,
                        selectedCategoryId = validCatId,
                        currentTrack = nextTrack,
                        currentTrackIndex = nextIndex,
                        isPlaying = if (wasCurrent) false else s.isPlaying,
                        isBuffering = if (wasCurrent) false else s.isBuffering,
                        currentPositionMs = nextPos,
                        durationMs = nextDur,
                        progress = nextProg,
                        favorites = prefsManager.getFavorites()
                    )
                }
            }

            QuranScanner.saveLibraryCache(appCtx, updatedListForCache)

            val shortTitle = abbreviateName(target.title)
            withContext(Dispatchers.Main.immediate) {
                showTransientNotice("تم الحذف: $shortTitle", NoticeType.DELETE, durationMs = 2600L)
            }
            Pair(true, "تم حذف التلاوة بنجاح")
        } catch (e: Exception) {
            val err = e.message ?: "تعذر حذف التلاوة"
            withContext(Dispatchers.Main.immediate) {
                showTransientNotice(err, NoticeType.ERROR, durationMs = 3000L)
            }
            Pair(false, err)
        }
    }

    private fun handleTrackCompleted() {
        val state = _uiState.value
        val completedTrack = state.currentTrack
        if (completedTrack != null && completedTrack.filePath.isNotBlank()) {
            prefsManager.clearTrackPosition(completedTrack.filePath)
        }

        // End-of-Current-Surah Sleep Timer takes precedence over repeat modes
        if (state.sleepUntilEndOfTrack) {
            player.pauseImmediately()
            stopProgressTracker()
            QuranAudioService.stopService(getApplication())
            _uiState.update {
                it.copy(
                    isPlaying = false,
                    currentPositionMs = 0L,
                    progress = 0f,
                    sleepTimerMinutes = null,
                    sleepTimerRemainingSeconds = 0,
                    sleepUntilEndOfTrack = false
                )
            }
            showTransientNotice("اكتملت السورة — تم الإيقاف", NoticeType.TIMER, durationMs = 2800L)
            return
        }

        when (state.repeatMode) {
            RepeatMode.ONE -> {
                completedTrack?.let { selectAndPlayTrack(it) }
            }
            RepeatMode.ALL -> {
                playNext()
            }
            RepeatMode.OFF -> {
                if (state.currentTrackIndex < state.tracks.size - 1) {
                    playNext()
                } else {
                    _uiState.update {
                        it.copy(
                            isPlaying = false,
                            currentPositionMs = 0L,
                            progress = 0f
                        )
                    }
                    stopProgressTracker()
                    QuranAudioService.updateService(getApplication(), completedTrack, false)
                }
            }
        }
    }

    private fun startProgressTracker() {
        progressJob?.cancel()
        progressJob = viewModelScope.launch {
            var ticks = 0
            while (isActive) {
                val current = player.currentPosition
                val total = player.duration.takeIf { it > 0 } ?: _uiState.value.durationMs
                val prog = if (total > 0) (current.toFloat() / total).coerceIn(0f, 1f) else 0f

                _uiState.update {
                    it.copy(
                        currentPositionMs = current,
                        durationMs = total,
                        progress = prog
                    )
                }
                ticks++
                if (ticks % 10 == 0) { // Every 5 seconds (10 * 500ms)
                    saveBookmark()
                }
                delay(500L) // Ultra-lightweight 500ms cycle for 1GB RAM TV
            }
        }
    }

    private fun stopProgressTracker() {
        progressJob?.cancel()
        progressJob = null
    }

    private fun updateCurrentProgressManually() {
        val current = player.currentPosition
        val total = player.duration.takeIf { it > 0 } ?: _uiState.value.durationMs
        val prog = if (total > 0) (current.toFloat() / total).coerceIn(0f, 1f) else 0f
        _uiState.update {
            it.copy(
                currentPositionMs = current,
                durationMs = total,
                progress = prog
            )
        }
    }

    fun setVolumePercent(percent: Int) {
        try {
            val p = percent.coerceIn(0, 100)
            val max = audioManager.getStreamMaxVolume(AudioManager.STREAM_MUSIC)
            val target = ((p / 100f) * max).toInt().coerceIn(0, max)
            audioManager.setStreamVolume(AudioManager.STREAM_MUSIC, target, 0)
            _uiState.update { it.copy(volumePercent = p, isMuted = p == 0) }
        } catch (e: Exception) {
            Log.e("QuranPlayerViewModel", "Error setting volume: ${e.message}")
        }
    }

    fun adjustVolumeDelta(delta: Int) {
        val current = _uiState.value.volumePercent
        setVolumePercent((current + delta).coerceIn(0, 100))
    }

    fun toggleMute() {
        val state = _uiState.value
        if (state.isMuted || state.volumePercent == 0) {
            setVolumePercent(70)
        } else {
            setVolumePercent(0)
        }
    }

    fun playCastedAudio(savedResult: SavedAudioResult, playNow: Boolean = true) {
        viewModelScope.launch {
            try {
                val appCtx = getApplication<Application>().applicationContext
                val durationMs = withContext(Dispatchers.IO) {
                    var extracted = 0L
                    val retriever = MediaMetadataRetriever()
                    try {
                        var configured = false
                        if (savedResult.filePath.isNotBlank() && File(savedResult.filePath).canRead()) {
                            try {
                                retriever.setDataSource(savedResult.filePath)
                                configured = true
                            } catch (_: Exception) {
                            }
                        }
                        if (!configured && savedResult.uri != null) {
                            retriever.setDataSource(appCtx, savedResult.uri)
                            configured = true
                        }
                        if (configured) {
                            val durStr = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)
                            extracted = durStr?.toLongOrNull() ?: 0L
                        }
                    } catch (e: Exception) {
                        Log.w("QuranPlayerViewModel", "Could not extract metadata: ${e.message}")
                    } finally {
                        try {
                            retriever.release()
                        } catch (_: Exception) {
                        }
                    }
                    extracted
                }

                val displayFileName = savedResult.displayFileName
                val cleanTitle = displayFileName.substringBeforeLast('.', displayFileName)
                    .trim()
                    .ifBlank { "تلاوة صوتية" }

                val ext = displayFileName.substringAfterLast('.', "").uppercase()
                val formattedSize = AudioTrack.formatSizeBytes(savedResult.sizeBytes)

                val reciterName = if (savedResult.savedPermanently) {
                    ReciterCategorizer.extractReciterName(displayFileName)
                } else {
                    "الهاتف"
                }

                val subtitle = if (savedResult.savedPermanently) {
                    buildList {
                        if (reciterName.isNotBlank() && reciterName != "أخرى") add(reciterName)
                        add("محفوظ في ${savedResult.folderLabel}")
                        if (ext.isNotBlank()) add(ext)
                        if (formattedSize.isNotBlank()) add(formattedSize)
                    }.joinToString(" • ")
                } else {
                    buildList {
                        add("بث مؤقت من الهاتف")
                        if (ext.isNotBlank()) add(ext)
                        if (formattedSize.isNotBlank()) add(formattedSize)
                    }.joinToString(" • ")
                }

                val trackId = if (savedResult.savedPermanently) {
                    "file_${savedResult.filePath.hashCode()}"
                } else {
                    "cast_${System.currentTimeMillis()}"
                }

                val castedTrack = AudioTrack(
                    id = trackId,
                    title = cleanTitle,
                    surahNameArabic = cleanTitle,
                    reciterOrSubtitle = subtitle,
                    fileName = displayFileName,
                    filePath = savedResult.filePath,
                    uri = savedResult.uri,
                    durationMs = durationMs,
                    sizeBytes = savedResult.sizeBytes,
                    lastModifiedMs = System.currentTimeMillis(),
                    reciterName = reciterName
                )

                var updatedSavedList: List<AudioTrack> = emptyList()
                _uiState.update { state ->
                    val filtered = state.tracks.filter {
                        it.filePath != savedResult.filePath &&
                            (!savedResult.savedPermanently || !it.fileName.equals(displayFileName, ignoreCase = true))
                    }
                    val updatedTracks = listOf(castedTrack) + filtered
                    updatedSavedList = updatedTracks
                    val updatedCategories = ReciterCategorizer.categorize(updatedTracks)
                    val validCatId = if (updatedCategories.any { it.id == state.selectedCategoryId }) {
                        state.selectedCategoryId
                    } else {
                        ReciterCategorizer.ALL_CATEGORY_ID
                    }
                    val updatedCurrentIndex = state.currentTrack?.let { curr ->
                        updatedTracks.indexOfFirst { it.id == curr.id }
                    } ?: state.currentTrackIndex

                    state.copy(
                        tracks = updatedTracks,
                        categories = updatedCategories,
                        selectedCategoryId = validCatId,
                        currentTrackIndex = updatedCurrentIndex
                    )
                }

                if (savedResult.savedPermanently && updatedSavedList.isNotEmpty()) {
                    QuranScanner.saveLibraryCache(appCtx, updatedSavedList)
                }

                if (playNow) {
                    selectAndPlayTrack(castedTrack)
                }

                val shortCastName = abbreviateName(displayFileName.substringBeforeLast('.', displayFileName))
                if (!savedResult.warningMessage.isNullOrBlank()) {
                    showTransientNotice(savedResult.warningMessage, NoticeType.WARNING, durationMs = 3000L)
                } else if (savedResult.savedPermanently) {
                    showTransientNotice("حُفظت: $shortCastName", NoticeType.SUCCESS, durationMs = 2600L)
                } else {
                    showTransientNotice("بث مؤقت: $shortCastName", NoticeType.INFO, durationMs = 2600L)
                }
            } catch (e: Exception) {
                Log.e("QuranPlayerViewModel", "Failed to play casted audio", e)
                showTransientNotice("تعذر تشغيل التلاوة المرسلة", NoticeType.ERROR, durationMs = 3000L)
            }
        }
    }

    fun toggleQrDialog(visible: Boolean) {
        if (visible) {
            val ip = LocalHttpServer.getLocalIpAddress()
            _uiState.update { it.copy(isQrDialogVisible = true, localServerIp = ip) }
            startLocalServer()
        } else {
            _uiState.update { it.copy(isQrDialogVisible = false) }
        }
    }

    // =========================================================================
    // INDEPENDENT CLOCK & REGION SYNCHRONIZATION
    // =========================================================================
    private fun startPeriodicTimeSync() {
        timeSyncJob?.cancel()
        timeSyncJob = viewModelScope.launch {
            while (isActive) {
                accurateTimeManager.syncNow(detectRegion = true)
                delay(30 * 60 * 1000L) // Re-sync every 30 minutes
            }
        }
    }

    fun syncTimeNow() {
        viewModelScope.launch {
            accurateTimeManager.syncNow(detectRegion = true)
        }
    }

    fun syncTimeFromPhone(epochMs: Long, timeZoneId: String?) {
        accurateTimeManager.syncFromCompanionPhone(epochMs, timeZoneId)
    }

    fun setTimeZone(zoneId: String) {
        accurateTimeManager.setTimeZone(zoneId)
    }

    fun setManualClockTime(hour24: Int, minute: Int) {
        accurateTimeManager.setManualTime(hour24, minute)
    }

    fun toggleTimeDialog(visible: Boolean) {
        _uiState.update { it.copy(isTimeDialogVisible = visible) }
    }

    fun releasePlayer() {
        saveBookmark()
        sleepTimerJob?.cancel()
        stopProgressTracker()
        timeSyncJob?.cancel()
        localServer?.stop()
        QuranAudioService.stopService(getApplication())
        player.release()
    }

    override fun onCleared() {
        super.onCleared()
        releasePlayer()
    }
}

