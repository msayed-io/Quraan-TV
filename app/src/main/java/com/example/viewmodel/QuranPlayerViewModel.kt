package com.example.viewmodel

import android.app.Application
import android.content.Context
import android.media.AudioManager
import android.media.MediaMetadataRetriever
import android.util.Log
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.example.data.AudioTrack
import com.example.data.PreferencesManager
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
import kotlinx.coroutines.withContext

enum class ViewMode {
    ALL,
    FAVORITES
}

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
    val errorMessage: String? = null,
    
    // New Advanced Features State
    val favorites: Set<String> = emptySet(),
    val currentViewMode: ViewMode = ViewMode.ALL,
    val searchQuery: String = "",
    val isSearchActive: Boolean = false,
    val sleepTimerMinutes: Int? = null,
    val sleepTimerRemainingSeconds: Int = 0,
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

    // Transient non-error banner (e.g. file saved to Download/Quran TV)
    val noticeMessage: String? = null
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
                    isBuffering = false,
                    errorMessage = msg
                )
            }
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
            _uiState.update { it.copy(isLoadingFiles = true, tracks = emptyList(), errorMessage = null) }
            try {
                val scannedTracks = QuranScanner.scanDownloadFolder(getApplication())
                    .distinctBy { it.fileName.lowercase() }
                val bookmark = prefsManager.getBookmark()
                
                var restoredTrack: AudioTrack? = null
                var restoredPosMs = 0L

                if (bookmark != null) {
                    restoredTrack = scannedTracks.find { it.filePath == bookmark.first }
                    if (restoredTrack != null) {
                        restoredPosMs = bookmark.second
                    }
                }

                val generatedCategories = ReciterCategorizer.categorize(scannedTracks)

                _uiState.update { state ->
                    val selected = state.currentTrack?.let { curr ->
                        scannedTracks.find { it.filePath == curr.filePath }
                    } ?: restoredTrack ?: scannedTracks.firstOrNull()

                    val selectedIndex = if (selected != null) scannedTracks.indexOfFirst { it.id == selected.id } else -1
                    val posMs = if (selected?.filePath == restoredTrack?.filePath) restoredPosMs else 0L
                    val duration = selected?.durationMs ?: 0L
                    val prog = if (duration > 0) (posMs.toFloat() / duration).coerceIn(0f, 1f) else 0f

                    val validCategoryId = if (generatedCategories.any { it.id == state.selectedCategoryId }) {
                        state.selectedCategoryId
                    } else {
                        ReciterCategorizer.ALL_CATEGORY_ID
                    }

                    state.copy(
                        tracks = scannedTracks,
                        categories = generatedCategories,
                        selectedCategoryId = validCategoryId,
                        currentTrack = selected,
                        currentTrackIndex = selectedIndex,
                        currentPositionMs = posMs,
                        durationMs = duration,
                        progress = prog,
                        isLoadingFiles = false
                    )
                }

                // If bookmark track was restored, seek player to saved position
                if (restoredTrack != null && restoredPosMs > 0) {
                    player.playTrack(restoredTrack) {
                        player.seekTo(restoredPosMs)
                        player.pause()
                        _uiState.update { it.copy(isPlaying = false, isBuffering = false) }
                    }
                }
            } catch (e: Exception) {
                _uiState.update {
                    it.copy(
                        isLoadingFiles = false,
                        tracks = emptyList(),
                        errorMessage = "حدث خطأ أثناء فحص مجلد Download: ${e.message}"
                    )
                }
            }
        }
    }

    fun selectAndPlayTrack(track: AudioTrack) {
        saveBookmark()
        val tracks = _uiState.value.tracks
        val index = tracks.indexOfFirst { it.id == track.id }
        _uiState.update {
            it.copy(
                currentTrack = track,
                currentTrackIndex = index,
                isBuffering = true,
                isPlaying = false,
                currentPositionMs = 0L,
                durationMs = track.durationMs,
                progress = 0f,
                errorMessage = null
            )
        }

        player.playTrack(track) {
            val actualDuration = player.duration
            _uiState.update {
                it.copy(
                    isPlaying = true,
                    isBuffering = false,
                    durationMs = if (actualDuration > 0) actualDuration else track.durationMs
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

        if (state.currentTrack == null) {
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
        player.pause {
            _uiState.update { it.copy(isPlaying = false) }
        }
        saveBookmark()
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
    }

    // =========================================================================
    // FAVORITES & VIEW MODE
    // =========================================================================
    fun toggleFavorite(track: AudioTrack) {
        prefsManager.toggleFavorite(track.filePath)
        _uiState.update { it.copy(favorites = prefsManager.getFavorites()) }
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
    // SLEEP TIMER
    // =========================================================================
    fun setSleepTimer(minutes: Int?, onFinish: (() -> Unit)? = null) {
        sleepTimerJob?.cancel()
        sleepTimerJob = null
        onSleepFinishedCallback = onFinish

        if (minutes == null || minutes <= 0) {
            _uiState.update { it.copy(sleepTimerMinutes = null, sleepTimerRemainingSeconds = 0) }
            return
        }

        val totalSeconds = minutes * 60
        _uiState.update { it.copy(sleepTimerMinutes = minutes, sleepTimerRemainingSeconds = totalSeconds) }

        sleepTimerJob = viewModelScope.launch {
            var remaining = totalSeconds
            while (isActive && remaining > 0) {
                delay(1000L)
                remaining--
                _uiState.update { it.copy(sleepTimerRemainingSeconds = remaining) }
            }

            if (remaining <= 0) {
                // Sleep Timer Expired: stop playback safely and finish Activity
                player.pause()
                saveBookmark()
                _uiState.update {
                    it.copy(
                        isPlaying = false,
                        sleepTimerMinutes = null,
                        sleepTimerRemainingSeconds = 0
                    )
                }
                stopProgressTracker()
                QuranAudioService.stopService(getApplication())
                onSleepFinishedCallback?.invoke()
            }
        }
    }

    // =========================================================================
    // SCREENSAVER
    // =========================================================================
    fun setScreensaverActive(active: Boolean) {
        _uiState.update { it.copy(isScreensaverActive = active) }
    }

    // =========================================================================
    // BOOKMARK SAVING
    // =========================================================================
    fun saveBookmark() {
        val curr = _uiState.value.currentTrack ?: return
        val pos = player.currentPosition
        if (curr.filePath.isNotBlank() && pos >= 0) {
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
        val total = player.duration.takeIf { it > 0 } ?: _uiState.value.durationMs
        if (total > 0) {
            val targetMs = (fraction * total).toLong()
            player.seekTo(targetMs)
            updateCurrentProgressManually()
        }
    }

    fun seekToMs(positionMs: Long) {
        val total = player.duration.takeIf { it > 0 } ?: _uiState.value.durationMs
        val clamped = if (total > 0) positionMs.coerceIn(0L, total) else positionMs.coerceAtLeast(0L)
        player.seekTo(clamped)
        updateCurrentProgressManually()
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

    fun clearErrorMessage() {
        _uiState.update { it.copy(errorMessage = null) }
    }

    fun clearNoticeMessage() {
        noticeJob?.cancel()
        _uiState.update { it.copy(noticeMessage = null) }
    }

    private fun showTransientNotice(message: String, durationMs: Long = 4500L) {
        noticeJob?.cancel()
        _uiState.update { it.copy(noticeMessage = message) }
        noticeJob = viewModelScope.launch {
            delay(durationMs)
            _uiState.update { it.copy(noticeMessage = null) }
        }
    }

    private fun handleTrackCompleted() {
        val state = _uiState.value
        when (state.repeatMode) {
            RepeatMode.ONE -> {
                state.currentTrack?.let { selectAndPlayTrack(it) }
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
                    isSample = false,
                    reciterName = reciterName
                )

                _uiState.update { state ->
                    val filtered = state.tracks.filter {
                        it.filePath != savedResult.filePath &&
                            (!savedResult.savedPermanently || !it.fileName.equals(displayFileName, ignoreCase = true))
                    }
                    val updatedTracks = listOf(castedTrack) + filtered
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

                if (playNow) {
                    selectAndPlayTrack(castedTrack)
                }

                if (!savedResult.warningMessage.isNullOrBlank()) {
                    _uiState.update { it.copy(errorMessage = savedResult.warningMessage) }
                } else if (savedResult.savedPermanently) {
                    showTransientNotice("تم حفظ «$displayFileName» في ${savedResult.folderLabel}")
                } else {
                    showTransientNotice("تم استلام «$displayFileName» للتشغيل المؤقت", durationMs = 3200L)
                }
            } catch (e: Exception) {
                Log.e("QuranPlayerViewModel", "Failed to play casted audio", e)
                _uiState.update { it.copy(errorMessage = "تعذر تشغيل التلاوة المرسلة من الهاتف: ${e.message}") }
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

