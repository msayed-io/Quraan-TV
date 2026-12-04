package com.example.ui.screens

import android.Manifest
import android.content.pm.PackageManager
import android.os.Build
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.FolderOpen
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextDirection
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.ContextCompat
import com.example.R
import androidx.compose.ui.graphics.asImageBitmap
import com.example.player.QrCodeGenerator
import com.example.ui.components.FocusableCapsuleButton
import com.example.ui.components.PlayerControlPanel
import com.example.ui.components.TrackCapsuleItem
import com.example.ui.theme.AppleBaseBackground
import com.example.ui.theme.AppleSecondaryBackground
import com.example.ui.theme.AppleSeparator
import com.example.ui.theme.AppleSubtleBorder
import com.example.ui.theme.AppleTertiaryBackground
import com.example.ui.theme.AppleTextPrimary
import com.example.ui.theme.AppleTextSecondary
import com.example.viewmodel.QuranPlayerViewModel

import android.view.KeyEvent
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.filled.Favorite
import androidx.compose.material.icons.filled.FavoriteBorder
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Timer
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.input.key.onKeyEvent
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.animation.core.tween
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.Image
import androidx.compose.foundation.clickable
import androidx.compose.foundation.focusable
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.wrapContentWidth
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.filled.Bedtime
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.ErrorOutline
import androidx.compose.material.icons.filled.Info
import androidx.compose.material.icons.filled.WarningAmber
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.style.TextOverflow
import com.example.data.AudioTrack
import com.example.data.ReciterCategorizer
import com.example.ui.components.AmbientScreensaver
import com.example.ui.components.ProgressiveBlurEdge
import com.example.ui.components.ProgressiveTopBlur
import com.example.ui.components.TimeSettingsDialog
import com.example.ui.components.specularRim
import com.example.viewmodel.AppNotice
import com.example.viewmodel.NoticeType
import com.example.viewmodel.ViewMode
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.graphics.layer.drawLayer
import androidx.compose.ui.graphics.rememberGraphicsLayer
import androidx.compose.ui.zIndex
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive

@Composable
fun QuranTvMainScreen(
    viewModel: QuranPlayerViewModel,
    modifier: Modifier = Modifier
) {
    val context = LocalContext.current
    val uiState by viewModel.uiState.collectAsState()
    val timeState by viewModel.timeState.collectAsState()
    val playPauseFocusRequester = remember { FocusRequester() }
    val searchFocusRequester = remember { FocusRequester() }
    val listState = rememberLazyListState()

    var lastInteractionTime by remember { mutableLongStateOf(System.currentTimeMillis()) }
    var isSplashVisible by remember { mutableStateOf(true) }
    var trackPendingRename by remember { mutableStateOf<AudioTrack?>(null) }
    var trackPendingDelete by remember { mutableStateOf<AudioTrack?>(null) }
    var retainedNotice by remember { mutableStateOf<AppNotice?>(null) }
    LaunchedEffect(uiState.topNotice) {
        if (uiState.topNotice != null) {
            retainedNotice = uiState.topNotice
        }
    }

    // Permission launcher for Storage (includes WRITE_EXTERNAL_STORAGE on Android 9 TV for Download/Quran TV saving)
    val permissionLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestMultiplePermissions()
    ) { permissions ->
        val readPerm = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            Manifest.permission.READ_MEDIA_AUDIO
        } else {
            Manifest.permission.READ_EXTERNAL_STORAGE
        }
        val granted = permissions[readPerm] == true ||
            ContextCompat.checkSelfPermission(context, readPerm) == PackageManager.PERMISSION_GRANTED
        viewModel.onPermissionResult(granted)
    }

    LaunchedEffect(Unit) {
        val readPermissionToCheck = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            Manifest.permission.READ_MEDIA_AUDIO
        } else {
            Manifest.permission.READ_EXTERNAL_STORAGE
        }

        val requiredPermissions = when {
            Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU -> arrayOf(Manifest.permission.READ_MEDIA_AUDIO)
            Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q -> arrayOf(Manifest.permission.READ_EXTERNAL_STORAGE)
            else -> arrayOf(Manifest.permission.READ_EXTERNAL_STORAGE, Manifest.permission.WRITE_EXTERNAL_STORAGE)
        }

        val isReadGranted = ContextCompat.checkSelfPermission(
            context,
            readPermissionToCheck
        ) == PackageManager.PERMISSION_GRANTED

        val allGranted = requiredPermissions.all {
            ContextCompat.checkSelfPermission(context, it) == PackageManager.PERMISSION_GRANTED
        }

        viewModel.onPermissionResult(isReadGranted)

        // Brief non-blocking welcome reveal so cached library renders immediately
        delay(400L)
        isSplashVisible = false

        // Request storage permission AFTER the splash screen fades out if not already granted
        if (!allGranted) {
            permissionLauncher.launch(requiredPermissions)
        }
    }

    // Inactivity Ambient Screensaver Monitor (5 Minutes during playback)
    LaunchedEffect(uiState.isPlaying) {
        while (isActive) {
            delay(10000L) // Check every 10 seconds
            val now = System.currentTimeMillis()
            if (uiState.isPlaying && (now - lastInteractionTime >= 300_000L) && !uiState.isScreensaverActive) {
                viewModel.setScreensaverActive(true)
            }
        }
    }

    // Filter tracks based on ViewMode, Reciter Category & Search Query
    val filteredTracks = remember(uiState.tracks, uiState.favorites, uiState.currentViewMode, uiState.searchQuery, uiState.selectedCategoryId, uiState.categories) {
        var list = uiState.tracks
        if (uiState.currentViewMode == ViewMode.FAVORITES) {
            list = list.filter { uiState.favorites.contains(it.filePath) }
        }
        if (uiState.currentViewMode == ViewMode.ALL && uiState.selectedCategoryId != "all") {
            val cat = uiState.categories.find { it.id == uiState.selectedCategoryId }
            if (cat != null) {
                list = list.filter { ReciterCategorizer.isTrackInCategory(it, cat) }
            }
        }
        if (uiState.searchQuery.isNotBlank()) {
            val q = uiState.searchQuery.trim()
            list = list.filter {
                it.title.contains(q, ignoreCase = true) ||
                it.surahNameArabic.contains(q, ignoreCase = true) ||
                it.fileName.contains(q, ignoreCase = true) ||
                it.reciterOrSubtitle.contains(q, ignoreCase = true) ||
                it.reciterName.contains(q, ignoreCase = true)
            }
        }
        list
    }

    val showCategoryTabs = !uiState.isSearchActive && uiState.currentViewMode == ViewMode.ALL && uiState.categories.size > 1

    // RTL Layout Direction for Quran TV interface
    CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Rtl) {
        Box(
            modifier = modifier
                .fillMaxSize()
                .background(AppleBaseBackground)
                .onKeyEvent {
                    lastInteractionTime = System.currentTimeMillis()
                    if (uiState.isScreensaverActive) {
                        viewModel.setScreensaverActive(false)
                        true
                    } else {
                        false
                    }
                }
                .padding(horizontal = 24.dp, vertical = 18.dp)
        ) {
            Column(modifier = Modifier.fillMaxSize()) {
                // Main TV 2-Panel Content Area
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .weight(1f),
                    horizontalArrangement = Arrangement.spacedBy(22.dp)
                ) {
                    // =========================================================================
                    // 1. RIGHT SIDE: Floating Apple Capsules, Header & Tracklist
                    // =========================================================================
                    val contentLayer = rememberGraphicsLayer()

                    Box(
                        modifier = Modifier
                            .weight(1.15f)
                            .fillMaxHeight()
                    ) {
                        // Tracklist body (recorded cleanly for ProgressiveTopBlur at zIndex=0)
                        Box(
                            modifier = Modifier
                                .fillMaxSize()
                                .zIndex(0f)
                                .drawWithContent {
                                    contentLayer.record {
                                        this@drawWithContent.drawContent()
                                    }
                                    drawLayer(contentLayer)
                                }
                        ) {
                        if (uiState.isLoadingFiles) {
                            Box(
                                modifier = Modifier.fillMaxSize(),
                                contentAlignment = Alignment.Center
                            ) {
                                Column(horizontalAlignment = Alignment.CenterHorizontally) {
                                    CircularProgressIndicator(
                                        color = AppleTextPrimary,
                                        strokeWidth = 2.5.dp,
                                        modifier = Modifier.size(36.dp)
                                    )
                                    Spacer(modifier = Modifier.height(12.dp))
                                    Text(
                                        text = "جار فحص ملفات القرآن...",
                                        color = AppleTextSecondary,
                                        fontSize = 13.sp
                                    )
                                }
                            }
                        } else if (filteredTracks.isEmpty()) {
                            // Empty state
                            Box(
                                modifier = Modifier
                                    .fillMaxSize()
                                    .padding(top = 64.dp)
                                    .clip(RoundedCornerShape(20.dp))
                                    .background(AppleTertiaryBackground)
                                    .border(BorderStroke(1.dp, AppleSubtleBorder), RoundedCornerShape(20.dp))
                                    .padding(24.dp),
                                contentAlignment = Alignment.Center
                            ) {
                                Column(horizontalAlignment = Alignment.CenterHorizontally) {
                                    Icon(
                                        imageVector = Icons.Default.FolderOpen,
                                        contentDescription = null,
                                        tint = AppleTextSecondary,
                                        modifier = Modifier.size(48.dp)
                                    )
                                    Spacer(modifier = Modifier.height(14.dp))
                                    Text(
                                        text = if (uiState.currentViewMode == ViewMode.FAVORITES) "لا توجد تلاوات في المفضلة"
                                               else if (uiState.searchQuery.isNotBlank()) "لا توجد نتائج مطابقة للبحث"
                                               else stringResource(R.string.no_audio_files),
                                        color = AppleTextPrimary,
                                        fontSize = 16.sp,
                                        fontWeight = FontWeight.Bold,
                                        textAlign = TextAlign.Center,
                                        style = androidx.compose.ui.text.TextStyle(textDirection = TextDirection.ContentOrRtl)
                                    )
                                    Spacer(modifier = Modifier.height(18.dp))
                                    if (uiState.currentViewMode == ViewMode.FAVORITES) {
                                        FocusableCapsuleButton(
                                            onClick = { viewModel.setViewMode(ViewMode.ALL) },
                                            icon = Icons.Default.Close,
                                            label = "العودة للتلاوات العامة",
                                            isPrimary = true,
                                            testTag = "btn_empty_fav_back"
                                        )
                                    } else {
                                        FocusableCapsuleButton(
                                            onClick = { viewModel.loadAudioFiles() },
                                            icon = Icons.Default.Refresh,
                                            label = stringResource(R.string.scan_storage),
                                            isDiskStyle = true,
                                            testTag = "btn_empty_refresh"
                                        )
                                    }
                                }
                            }
                        } else {
                            // Scrollable list passing underneath floating header
                            LazyColumn(
                                state = listState,
                                modifier = Modifier.fillMaxSize(),
                                verticalArrangement = Arrangement.spacedBy(8.dp),
                                contentPadding = PaddingValues(top = if (showCategoryTabs) 104.dp else 62.dp, bottom = 28.dp)
                            ) {
                                itemsIndexed(
                                    items = filteredTracks,
                                    key = { _, track -> track.id }
                                ) { index, track ->
                                    TrackCapsuleItem(
                                        track = track,
                                        isSelected = uiState.currentTrack?.id == track.id,
                                        isPlaying = uiState.isPlaying && uiState.currentTrack?.id == track.id,
                                        index = index,
                                        isFavorite = uiState.favorites.contains(track.filePath),
                                        onClick = { viewModel.selectAndPlayTrack(track) },
                                        onToggleFavorite = { viewModel.toggleFavorite(track) },
                                        onRename = { trackPendingRename = track },
                                        onDelete = { trackPendingDelete = track }
                                    )
                                }
                            }
                        }
                        } // End Tracklist body recorded container

                        // Progressive Top Blur (zIndex 18: under top capsules zIndex=20, above tracklist zIndex=0)
                        ProgressiveTopBlur(
                            sourceLayer = contentLayer,
                            height = if (showCategoryTabs) 134.dp else 92.dp,
                            backgroundColor = AppleBaseBackground,
                            edge = ProgressiveBlurEdge.TOP,
                            modifier = Modifier
                                .align(Alignment.TopCenter)
                                .zIndex(18f)
                        )

                        // Progressive Bottom Blur (smaller 54.dp height with identical 6dp/22dp passes & density)
                        ProgressiveTopBlur(
                            sourceLayer = contentLayer,
                            height = 54.dp,
                            backgroundColor = AppleBaseBackground,
                            edge = ProgressiveBlurEdge.BOTTOM,
                            modifier = Modifier
                                .align(Alignment.BottomCenter)
                                .zIndex(18f)
                        )

                        // Floating Header System (zIndex 20: strictly above ProgressiveTopBlur)
                        Box(
                            modifier = Modifier
                                .fillMaxWidth()
                                .align(Alignment.TopCenter)
                                .zIndex(20f)
                                .padding(horizontal = 4.dp, vertical = 4.dp)
                        ) {
                            Column(
                                modifier = Modifier.fillMaxWidth(),
                                verticalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                androidx.compose.animation.AnimatedVisibility(
                                    visible = uiState.isSearchActive,
                                    enter = fadeIn(),
                                    exit = fadeOut()
                                ) {
                                    // Full-width Capsule Search Bar
                                    Box(
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .height(48.dp)
                                            .clip(RoundedCornerShape(24.dp))
                                            .background(AppleTertiaryBackground)
                                            .specularRim(cornerRadius = 24.dp, isCircular = false)
                                            .padding(horizontal = 14.dp),
                                        contentAlignment = Alignment.CenterStart
                                    ) {
                                        Row(
                                            modifier = Modifier.fillMaxSize(),
                                            verticalAlignment = Alignment.CenterVertically,
                                            horizontalArrangement = Arrangement.SpaceBetween
                                        ) {
                                            Row(
                                                modifier = Modifier.weight(1f),
                                                verticalAlignment = Alignment.CenterVertically
                                            ) {
                                                Icon(
                                                    imageVector = Icons.Default.Search,
                                                    contentDescription = "البحث",
                                                    tint = AppleTextPrimary,
                                                    modifier = Modifier.size(20.dp)
                                                )
                                                Spacer(modifier = Modifier.width(10.dp))
                                                BasicTextField(
                                                    value = uiState.searchQuery,
                                                    onValueChange = { viewModel.setSearchQuery(it) },
                                                    singleLine = true,
                                                    textStyle = androidx.compose.ui.text.TextStyle(
                                                        color = AppleTextPrimary,
                                                        fontSize = 15.sp,
                                                        fontWeight = FontWeight.Medium,
                                                        textDirection = TextDirection.ContentOrRtl
                                                    ),
                                                    cursorBrush = SolidColor(AppleTextPrimary),
                                                    keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
                                                    keyboardActions = KeyboardActions(onSearch = { }),
                                                    modifier = Modifier
                                                        .weight(1f)
                                                        .focusRequester(searchFocusRequester),
                                                    decorationBox = { innerTextField ->
                                                        if (uiState.searchQuery.isEmpty()) {
                                                            Text(
                                                                text = "ابحث عن سورة أو قارئ...",
                                                                color = AppleTextSecondary,
                                                                fontSize = 14.sp
                                                            )
                                                        }
                                                        innerTextField()
                                                    }
                                                )
                                            }

                                            FocusableCapsuleButton(
                                                onClick = { viewModel.toggleSearchActive(false) },
                                                icon = Icons.Default.Close,
                                                contentDescription = "إغلاق البحث",
                                                buttonSize = 32.dp,
                                                iconSize = 18.dp,
                                                shape = CircleShape,
                                                testTag = "btn_close_search"
                                            )
                                        }
                                    }

                                    LaunchedEffect(Unit) {
                                        delay(100L)
                                        searchFocusRequester.requestFocus()
                                    }
                                }

                                androidx.compose.animation.AnimatedVisibility(
                                    visible = !uiState.isSearchActive,
                                    enter = fadeIn(),
                                    exit = fadeOut()
                                ) {
                                    Row(
                                        modifier = Modifier.fillMaxWidth(),
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.SpaceBetween
                                    ) {
                                        // Title Capsule (التلاوات or المفضلة - Pure Title Only)
                                        Box(
                                            modifier = Modifier
                                                .clip(RoundedCornerShape(24.dp))
                                                .background(AppleTertiaryBackground)
                                                .specularRim(cornerRadius = 24.dp, isCircular = false)
                                                .padding(horizontal = 16.dp, vertical = 8.dp)
                                        ) {
                                            Text(
                                                text = if (uiState.currentViewMode == ViewMode.FAVORITES) "المفضلة" else "التلاوات",
                                                color = AppleTextPrimary,
                                                fontSize = 15.sp,
                                                fontWeight = FontWeight.Bold
                                            )
                                        }

                                        // Standalone Opposite Floating Capsule (Search & Favorites Icons in ViewMode.ALL, or Circular Exit Capsule in ViewMode.FAVORITES)
                                        if (uiState.currentViewMode == ViewMode.ALL) {
                                            Box(
                                                modifier = Modifier
                                                    .clip(RoundedCornerShape(24.dp))
                                                    .background(AppleTertiaryBackground)
                                                    .specularRim(cornerRadius = 24.dp, isCircular = false)
                                                    .padding(horizontal = 6.dp, vertical = 4.dp)
                                            ) {
                                                Row(
                                                    verticalAlignment = Alignment.CenterVertically,
                                                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                                                ) {
                                                    // 1. Search Icon Button (inside parent rimmed capsule, no inner rim)
                                                    FocusableCapsuleButton(
                                                        onClick = { viewModel.toggleSearchActive(true) },
                                                        icon = Icons.Default.Search,
                                                        contentDescription = "البحث",
                                                        buttonSize = 32.dp,
                                                        iconSize = 18.dp,
                                                        shape = CircleShape,
                                                        enableSpecularRim = false,
                                                        testTag = "btn_header_search"
                                                    )

                                                    // 2. Favorites Heart Icon Button (inside parent rimmed capsule, no inner rim)
                                                    FocusableCapsuleButton(
                                                        onClick = { viewModel.setViewMode(ViewMode.FAVORITES) },
                                                        icon = if (uiState.favorites.isNotEmpty()) Icons.Default.Favorite else Icons.Default.FavoriteBorder,
                                                        contentDescription = "عرض المفضلة",
                                                        buttonSize = 32.dp,
                                                        iconSize = 18.dp,
                                                        shape = CircleShape,
                                                        enableSpecularRim = false,
                                                        testTag = "btn_header_fav"
                                                    )
                                                }
                                            }
                                        } else {
                                            // Circular Floating Exit Capsule Button (Icon-only, no text label)
                                            FocusableCapsuleButton(
                                                onClick = { viewModel.setViewMode(ViewMode.ALL) },
                                                icon = Icons.Default.Close,
                                                contentDescription = "العودة للتلاوات العامة",
                                                isPrimary = true,
                                                buttonSize = 38.dp,
                                                iconSize = 20.dp,
                                                shape = CircleShape,
                                                testTag = "btn_exit_fav"
                                            )
                                        }
                                    }
                                }

                                // Smart Reciter / Category Tabs (Horizontal Apple HIG Capsule row)
                                if (showCategoryTabs) {
                                    LazyRow(
                                        modifier = Modifier.fillMaxWidth(),
                                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                                        contentPadding = PaddingValues(horizontal = 2.dp)
                                    ) {
                                        items(uiState.categories, key = { it.id }) { cat ->
                                            val isSelected = uiState.selectedCategoryId == cat.id
                                            FocusableCapsuleButton(
                                                onClick = { viewModel.selectCategory(cat.id) },
                                                label = "${cat.displayName} (${cat.trackCount})",
                                                isPrimary = isSelected,
                                                buttonSize = 34.dp,
                                                shape = RoundedCornerShape(17.dp),
                                                testTag = "tab_cat_${cat.id}"
                                            )
                                        }
                                    }
                                }
                            }
                        }
                    }

                    // =========================================================================
                    // 2. LEFT SIDE: Apple Media Control Player Panel
                    // =========================================================================
                    PlayerControlPanel(
                        state = uiState,
                        onTogglePlayPause = { viewModel.togglePlayPause() },
                        onPlayNext = { viewModel.playNext() },
                        onPlayPrevious = { viewModel.playPrevious() },
                        onSeekToFraction = { frac -> viewModel.seekToFraction(frac) },
                        onCycleRepeat = { viewModel.cycleRepeatMode() },
                        onToggleShuffle = { viewModel.toggleShuffle() },
                        onRefreshFiles = { viewModel.loadAudioFiles() },
                        onToggleNightMode = { viewModel.toggleNightMode() },
                        onShowQrDialog = { viewModel.toggleQrDialog(true) },
                        onShowTimeDialog = { viewModel.toggleTimeDialog(true) },
                        onShowScreensaver = { viewModel.setScreensaverActive(true) },
                        onSetSleepTimer = { mins ->
                            viewModel.setSleepTimer(mins)
                        },
                        playPauseFocusRequester = playPauseFocusRequester,
                        modifier = Modifier
                            .weight(0.85f)
                            .fillMaxHeight()
                    )
                }

                // Storage Permission Notice
                if (!uiState.hasStoragePermission) {
                    Spacer(modifier = Modifier.height(10.dp))
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(16.dp))
                            .background(AppleTertiaryBackground)
                            .border(BorderStroke(1.dp, AppleSeparator), RoundedCornerShape(16.dp))
                            .padding(horizontal = 16.dp, vertical = 10.dp)
                    ) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween
                        ) {
                            Row(
                                modifier = Modifier.weight(1f),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Icon(
                                    imageVector = Icons.Default.Lock,
                                    contentDescription = null,
                                    tint = AppleTextPrimary,
                                    modifier = Modifier.size(18.dp)
                                )
                                Spacer(modifier = Modifier.width(10.dp))
                                Text(
                                    text = stringResource(R.string.storage_permission_required),
                                    color = AppleTextPrimary,
                                    fontSize = 13.sp
                                )
                            }
                            FocusableCapsuleButton(
                                onClick = {
                                    val perms = when {
                                        Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU -> arrayOf(Manifest.permission.READ_MEDIA_AUDIO)
                                        Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q -> arrayOf(Manifest.permission.READ_EXTERNAL_STORAGE)
                                        else -> arrayOf(Manifest.permission.READ_EXTERNAL_STORAGE, Manifest.permission.WRITE_EXTERNAL_STORAGE)
                                    }
                                    permissionLauncher.launch(perms)
                                },
                                label = stringResource(R.string.grant_permission),
                                isPrimary = true,
                                testTag = "btn_grant_permission"
                            )
                        }
                    }
                }
            }

            // Compact Floating Top Notification Capsule (2.5s auto-dismiss, semantic colors)
            AnimatedVisibility(
                visible = uiState.topNotice != null,
                enter = fadeIn(tween(180)) + slideInVertically(tween(260)) { -it - 24 },
                exit = fadeOut(tween(200)) + slideOutVertically(tween(220)) { -it - 24 },
                modifier = Modifier
                    .align(Alignment.TopCenter)
                    .zIndex(60f)
                    .padding(top = 6.dp)
            ) {
                val activeNotice = uiState.topNotice ?: retainedNotice
                if (activeNotice != null) {
                    TopFloatingNotificationPill(notice = activeNotice)
                }
            }

            // -------------------------------------------------------------------------
            // COMPANION REMOTE CONTROL QR DIALOG
            // -------------------------------------------------------------------------
            AnimatedVisibility(
                visible = uiState.isQrDialogVisible,
                enter = fadeIn(),
                exit = fadeOut()
            ) {
                val qrCloseFocusRequester = remember { FocusRequester() }

                LaunchedEffect(uiState.isQrDialogVisible) {
                    if (uiState.isQrDialogVisible) {
                        try {
                            qrCloseFocusRequester.requestFocus()
                        } catch (e: Exception) {
                            // Focus safety fallback
                        }
                    }
                }

                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .background(Color.Black.copy(alpha = 0.85f))
                        .padding(24.dp),
                    contentAlignment = Alignment.Center
                ) {
                    Column(
                        modifier = Modifier
                            .width(460.dp)
                            .clip(RoundedCornerShape(24.dp))
                            .background(AppleSecondaryBackground)
                            .border(BorderStroke(1.2.dp, AppleSeparator), RoundedCornerShape(24.dp))
                            .padding(28.dp),
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(16.dp)
                    ) {
                        Text(
                            text = "التحكم عن بعد الذكي (بدون إنترنت)",
                            color = AppleTextPrimary,
                            fontSize = 18.sp,
                            fontWeight = FontWeight.Bold,
                            textAlign = TextAlign.Center
                        )

                        Text(
                            text = "امسح رمز الـ QR أدناه بهاتفك المحمول للتحكم الكامل في التلفاز، اختيار السور، البحث السريع، وتفعيل المؤقت الليلي بكل سهولة ومباشرة عبر الشبكة المحلية.",
                            color = AppleTextSecondary,
                            fontSize = 12.sp,
                            textAlign = TextAlign.Center,
                            lineHeight = 18.sp,
                            style = androidx.compose.ui.text.TextStyle(textDirection = TextDirection.ContentOrRtl)
                        )

                        val ip = uiState.localServerIp
                        if (!ip.isNullOrBlank()) {
                            val serverUrl = "http://$ip:8080"
                            val qrBitmap = remember(serverUrl) {
                                try {
                                    QrCodeGenerator.generateQrCode(serverUrl, 250)
                                } catch (e: Exception) {
                                    null
                                }
                            }

                            if (qrBitmap != null) {
                                Box(
                                    modifier = Modifier
                                        .size(180.dp)
                                        .clip(RoundedCornerShape(16.dp))
                                        .background(Color.White)
                                        .padding(10.dp),
                                    contentAlignment = Alignment.Center
                                ) {
                                    androidx.compose.foundation.Image(
                                        bitmap = qrBitmap.asImageBitmap(),
                                        contentDescription = "QR Code Link",
                                        modifier = Modifier.fillMaxSize()
                                    )
                                }
                            }

                            Text(
                                text = "رابط الاتصال المباشر:\n$serverUrl",
                                color = AppleTextPrimary,
                                fontSize = 13.sp,
                                fontWeight = FontWeight.SemiBold,
                                textAlign = TextAlign.Center,
                                style = androidx.compose.ui.text.TextStyle(textDirection = TextDirection.Ltr)
                            )
                        } else {
                            Box(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .height(140.dp)
                                    .clip(RoundedCornerShape(16.dp))
                                    .background(Color(0xFFFF453A).copy(alpha = 0.15f))
                                    .border(BorderStroke(1.dp, Color(0xFFFF453A)), RoundedCornerShape(16.dp))
                                    .padding(16.dp),
                                contentAlignment = Alignment.Center
                            ) {
                                Text(
                                    text = "يرجى توصيل الشاشة أو التلفزيون بشبكة الـ Wi-Fi المنزلية لتشغيل الخادم المحلي وبدء ميزة التحكم عن بعد.",
                                    color = Color(0xFFFF453A),
                                    fontSize = 13.sp,
                                    fontWeight = FontWeight.Bold,
                                    textAlign = TextAlign.Center,
                                    style = androidx.compose.ui.text.TextStyle(textDirection = TextDirection.ContentOrRtl)
                                )
                            }
                        }

                        Spacer(modifier = Modifier.height(4.dp))

                        FocusableCapsuleButton(
                            onClick = { viewModel.toggleQrDialog(false) },
                            label = "إغلاق النافذة",
                            isPrimary = true,
                            buttonSize = 38.dp,
                            shape = RoundedCornerShape(19.dp),
                            testTag = "btn_close_qr_dialog",
                            modifier = Modifier
                                .focusRequester(qrCloseFocusRequester)
                                .width(150.dp)
                        )
                    }
                }
            }

            // Independent Time & Region Settings Dialog
            AnimatedVisibility(
                visible = uiState.isTimeDialogVisible,
                enter = fadeIn(),
                exit = fadeOut()
            ) {
                TimeSettingsDialog(
                    timeState = timeState,
                    onSyncNow = { viewModel.syncTimeNow() },
                    onSelectTimeZone = { zoneId -> viewModel.setTimeZone(zoneId) },
                    onSetManualTime = { h, m -> viewModel.setManualClockTime(h, m) },
                    onDismiss = { viewModel.toggleTimeDialog(false) }
                )
            }

            // Full Overlay Ambient Screensaver
            AnimatedVisibility(
                visible = uiState.isScreensaverActive,
                enter = fadeIn(),
                exit = fadeOut()
            ) {
                AmbientScreensaver(
                    timeState = timeState,
                    trackTitle = uiState.currentTrack?.title ?: "",
                    progress = uiState.progress,
                    onDismiss = { viewModel.setScreensaverActive(false) }
                )
            }

            // Track Rename Dialog Overlay (Matching TV Apple Dark Dialogs)
            val renameTarget = trackPendingRename
            if (renameTarget != null) {
                TvRenameTrackDialog(
                    track = renameTarget,
                    onConfirm = { newTitle, newReciter ->
                        trackPendingRename = null
                        viewModel.renameTrack(renameTarget, newTitle, newReciter)
                    },
                    onDismiss = { trackPendingRename = null }
                )
            }

            // Track Delete Confirmation Dialog Overlay
            val deleteTarget = trackPendingDelete
            if (deleteTarget != null) {
                TvDeleteTrackDialog(
                    track = deleteTarget,
                    onConfirm = {
                        trackPendingDelete = null
                        viewModel.deleteTrack(deleteTarget)
                    },
                    onDismiss = { trackPendingDelete = null }
                )
            }

            // Welcome Splash Screen Overlay (Guaranteed high-res image display)
            AnimatedVisibility(
                visible = isSplashVisible,
                enter = fadeIn(animationSpec = tween(0)),
                exit = fadeOut(animationSpec = tween(250))
            ) {
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .background(Color.Black),
                    contentAlignment = Alignment.Center
                ) {
                    Image(
                        painter = painterResource(id = R.drawable.quran_tv_welcome),
                        contentDescription = "QURAN TV Welcome Screen",
                        modifier = Modifier.fillMaxSize(),
                        contentScale = ContentScale.Fit
                    )
                }
            }
        }
    }
}

@Composable
private fun TopFloatingNotificationPill(notice: AppNotice) {
    val (bgColor, accentColor, iconVec) = when (notice.type) {
        NoticeType.SUCCESS -> Triple(Color(0xFF15291C).copy(alpha = 0.94f), Color(0xFF30D158), Icons.Default.CheckCircle)
        NoticeType.RENAME -> Triple(Color(0xFF15291C).copy(alpha = 0.94f), Color(0xFF30D158), Icons.Default.Edit)
        NoticeType.DELETE -> Triple(Color(0xFF2D1414).copy(alpha = 0.94f), Color(0xFFFF453A), Icons.Default.Delete)
        NoticeType.ERROR -> Triple(Color(0xFF2D1414).copy(alpha = 0.94f), Color(0xFFFF453A), Icons.Default.ErrorOutline)
        NoticeType.WARNING -> Triple(Color(0xFF2E2212).copy(alpha = 0.94f), Color(0xFFFF9F0A), Icons.Default.WarningAmber)
        NoticeType.TIMER -> Triple(Color(0xFF2D2314).copy(alpha = 0.94f), Color(0xFFFF9F0A), Icons.Default.Timer)
        NoticeType.NIGHT -> Triple(Color(0xFF142133).copy(alpha = 0.94f), Color(0xFF0A84FF), Icons.Default.Bedtime)
        NoticeType.INFO -> Triple(Color(0xFF1B2330).copy(alpha = 0.94f), Color(0xFF0A84FF), Icons.Default.Info)
    }

    Box(
        modifier = Modifier
            .wrapContentWidth()
            .widthIn(min = 120.dp, max = 380.dp)
            .clip(RoundedCornerShape(50))
            .background(bgColor)
            .specularRim(cornerRadius = 50.dp, isCircular = false)
            .padding(horizontal = 16.dp, vertical = 9.dp)
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Icon(
                imageVector = iconVec,
                contentDescription = null,
                tint = accentColor,
                modifier = Modifier.size(16.dp)
            )
            Text(
                text = notice.message,
                color = AppleTextPrimary,
                fontSize = 13.sp,
                fontWeight = FontWeight.SemiBold,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                style = androidx.compose.ui.text.TextStyle(textDirection = TextDirection.ContentOrRtl)
            )
        }
    }
}

@Composable
private fun TvRenameTrackDialog(
    track: AudioTrack,
    onConfirm: (String, String?) -> Unit,
    onDismiss: () -> Unit
) {
    val initialReciter = track.reciterName.takeIf { it.isNotBlank() && it != "أخرى" }.orEmpty()
    val initialTitle = remember(track.id) {
        val raw = track.title
        if (initialReciter.isNotBlank() && raw.startsWith(initialReciter)) {
            raw.removePrefix(initialReciter).trimStart(' ', '-', '–', '—', '_', '|', '.', ':').ifBlank { raw }
        } else {
            raw
        }
    }

    var titleText by remember(track.id) { mutableStateOf(initialTitle) }
    var reciterText by remember(track.id) { mutableStateOf(initialReciter) }
    val titleFocusRequester = remember { FocusRequester() }

    LaunchedEffect(track.id) {
        try {
            titleFocusRequester.requestFocus()
        } catch (_: Exception) {
        }
    }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .zIndex(70f)
            .background(Color.Black.copy(alpha = 0.82f))
            .padding(24.dp),
        contentAlignment = Alignment.Center
    ) {
        Column(
            modifier = Modifier
                .width(420.dp)
                .clip(RoundedCornerShape(24.dp))
                .background(AppleSecondaryBackground)
                .border(BorderStroke(1.dp, AppleSeparator), RoundedCornerShape(24.dp))
                .padding(24.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(14.dp)
        ) {
            Text(
                text = "إعادة التسمية",
                color = AppleTextPrimary,
                fontSize = 18.sp,
                fontWeight = FontWeight.Bold
            )

            TvModalTextField(
                label = "اسم السورة / التلاوة",
                value = titleText,
                onValueChange = { titleText = it },
                placeholder = "اكتب اسم السورة",
                focusRequester = titleFocusRequester
            )

            TvModalTextField(
                label = "اسم القارئ (اختياري)",
                value = reciterText,
                onValueChange = { reciterText = it },
                placeholder = "اكتب اسم القارئ"
            )

            Spacer(modifier = Modifier.height(2.dp))

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                FocusableCapsuleButton(
                    onClick = onDismiss,
                    label = "إلغاء",
                    buttonSize = 42.dp,
                    shape = RoundedCornerShape(21.dp),
                    testTag = "btn_tv_rename_cancel",
                    modifier = Modifier.weight(1f)
                )
                FocusableCapsuleButton(
                    onClick = {
                        if (titleText.isNotBlank() || reciterText.isNotBlank()) {
                            onConfirm(titleText.trim(), reciterText.trim().ifBlank { null })
                        }
                    },
                    label = "حفظ التعديل",
                    isPrimary = true,
                    buttonSize = 42.dp,
                    shape = RoundedCornerShape(21.dp),
                    testTag = "btn_tv_rename_save",
                    modifier = Modifier.weight(1f)
                )
            }
        }
    }
}

@Composable
private fun TvModalTextField(
    label: String,
    value: String,
    onValueChange: (String) -> Unit,
    placeholder: String,
    focusRequester: FocusRequester? = null
) {
    var isFocused by remember { mutableStateOf(false) }

    Column(
        modifier = Modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(5.dp)
    ) {
        Text(
            text = label,
            color = AppleTextSecondary,
            fontSize = 12.sp,
            fontWeight = FontWeight.Medium
        )
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .height(46.dp)
                .clip(RoundedCornerShape(14.dp))
                .background(AppleTertiaryBackground)
                .border(
                    BorderStroke(
                        width = if (isFocused) 1.6.dp else 0.8.dp,
                        color = if (isFocused) Color(0xFF0A84FF) else AppleSubtleBorder
                    ),
                    RoundedCornerShape(14.dp)
                )
                .padding(horizontal = 14.dp),
            contentAlignment = Alignment.CenterStart
        ) {
            BasicTextField(
                value = value,
                onValueChange = onValueChange,
                singleLine = true,
                textStyle = androidx.compose.ui.text.TextStyle(
                    color = AppleTextPrimary,
                    fontSize = 14.sp,
                    fontWeight = FontWeight.Medium,
                    textDirection = TextDirection.ContentOrRtl
                ),
                cursorBrush = SolidColor(AppleTextPrimary),
                keyboardOptions = KeyboardOptions(imeAction = ImeAction.Done),
                modifier = Modifier
                    .fillMaxWidth()
                    .onFocusChanged { isFocused = it.isFocused }
                    .then(if (focusRequester != null) Modifier.focusRequester(focusRequester) else Modifier),
                decorationBox = { innerTextField ->
                    if (value.isEmpty()) {
                        Text(
                            text = placeholder,
                            color = AppleTextSecondary.copy(alpha = 0.65f),
                            fontSize = 13.sp
                        )
                    }
                    innerTextField()
                }
            )
        }
    }
}

@Composable
private fun TvDeleteTrackDialog(
    track: AudioTrack,
    onConfirm: () -> Unit,
    onDismiss: () -> Unit
) {
    val cancelFocus = remember { FocusRequester() }

    LaunchedEffect(track.id) {
        try {
            cancelFocus.requestFocus()
        } catch (_: Exception) {
        }
    }

    val shortTitle = if (track.title.length <= 28) track.title else track.title.take(27) + "…"

    Box(
        modifier = Modifier
            .fillMaxSize()
            .zIndex(70f)
            .background(Color.Black.copy(alpha = 0.82f))
            .padding(24.dp),
        contentAlignment = Alignment.Center
    ) {
        Column(
            modifier = Modifier
                .width(400.dp)
                .clip(RoundedCornerShape(24.dp))
                .background(AppleSecondaryBackground)
                .border(BorderStroke(1.dp, AppleSeparator), RoundedCornerShape(24.dp))
                .padding(24.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Text(
                text = "حذف التلاوة",
                color = AppleTextPrimary,
                fontSize = 18.sp,
                fontWeight = FontWeight.Bold
            )

            Text(
                text = "هل تريد حذف «$shortTitle» نهائيًا من التلفاز؟",
                color = AppleTextSecondary,
                fontSize = 13.sp,
                textAlign = TextAlign.Center,
                style = androidx.compose.ui.text.TextStyle(textDirection = TextDirection.ContentOrRtl)
            )

            Spacer(modifier = Modifier.height(4.dp))

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                FocusableCapsuleButton(
                    onClick = onDismiss,
                    label = "إلغاء",
                    buttonSize = 42.dp,
                    shape = RoundedCornerShape(21.dp),
                    focusRequester = cancelFocus,
                    testTag = "btn_tv_delete_cancel",
                    modifier = Modifier.weight(1f)
                )

                var isDelFocused by remember { mutableStateOf(false) }
                Box(
                    modifier = Modifier
                        .weight(1f)
                        .height(42.dp)
                        .clip(RoundedCornerShape(21.dp))
                        .background(if (isDelFocused) Color(0xFFFF6961) else Color(0xFFFF453A))
                        .specularRim(cornerRadius = 21.dp, isCircular = false)
                        .onFocusChanged { isDelFocused = it.isFocused }
                        .focusable()
                        .onKeyEvent { ke ->
                            val ne = ke.nativeKeyEvent
                            if (ne.action == KeyEvent.ACTION_DOWN &&
                                (ne.keyCode == KeyEvent.KEYCODE_DPAD_CENTER ||
                                    ne.keyCode == KeyEvent.KEYCODE_ENTER ||
                                    ne.keyCode == KeyEvent.KEYCODE_NUMPAD_ENTER ||
                                    ne.keyCode == KeyEvent.KEYCODE_BUTTON_A)
                            ) {
                                onConfirm()
                                true
                            } else {
                                false
                            }
                        }
                        .clickable(onClick = onConfirm),
                    contentAlignment = Alignment.Center
                ) {
                    Text(
                        text = "حذف",
                        color = Color.White,
                        fontSize = 14.sp,
                        fontWeight = FontWeight.Bold
                    )
                }
            }
        }
    }
}
