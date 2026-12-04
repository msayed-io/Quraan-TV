package com.example.ui.components

import android.view.KeyEvent
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.focusable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsFocusedAsState
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.GraphicEq
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.material3.ripple
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.scale
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.key.onKeyEvent
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextDirection
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.data.AudioTrack
import com.example.ui.theme.AppleBaseBackground
import com.example.ui.theme.AppleFocusBorder
import com.example.ui.theme.AppleQuaternaryBackground
import com.example.ui.theme.AppleSeparator
import com.example.ui.theme.AppleSubtleBorder
import com.example.ui.theme.AppleTertiaryBackground
import com.example.ui.theme.AppleTextPrimary
import com.example.ui.theme.AppleTextSecondary
import com.example.ui.theme.AppleTextTertiary

import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.Favorite
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material3.DropdownMenu
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.window.PopupProperties

/**
 * Apple Fluid Interactive Track Capsule Item
 * Features:
 * 1. The Elastic Pinch: Scale down to 0.96 on press, bounce back on release
 * 2. Focus Glow & Specular Hairline: Elevated 2dp white focus outline on TV Remote focus
 * 3. Shared Element State Transition: Morphing audio equalizer & badge colors
 * 4. Favorites support: Long press OK on remote or heart button click toggles favorite status
 */
@Composable
fun TrackCapsuleItem(
    track: AudioTrack,
    isSelected: Boolean,
    isPlaying: Boolean,
    index: Int,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    isFavorite: Boolean = false,
    onToggleFavorite: (() -> Unit)? = null,
    onRename: (() -> Unit)? = null,
    onDelete: (() -> Unit)? = null
) {
    val interactionSource = remember { MutableInteractionSource() }
    val isFocused by interactionSource.collectIsFocusedAsState()
    val isPressed by interactionSource.collectIsPressedAsState()
    var showTrackMenu by remember { mutableStateOf(false) }

    // 1. Elastic Pinch / Physical Spring Scale Animation for TV
    val targetScale = when {
        isPressed -> 0.96f // Elastic Pinch when user presses
        isFocused -> 1.04f // High-visibility TV Remote elevation
        else -> 1.0f
    }

    val scale by animateFloatAsState(
        targetValue = targetScale,
        animationSpec = spring(
            dampingRatio = Spring.DampingRatioMediumBouncy,
            stiffness = Spring.StiffnessMedium
        ),
        label = "track_elastic_scale"
    )

    val shape = RoundedCornerShape(18.dp)

    // Animated Apple Elevation Background
    val targetBgColor = when {
        isFocused -> AppleQuaternaryBackground
        isSelected -> AppleQuaternaryBackground
        else -> AppleTertiaryBackground
    }

    val backgroundColor by animateColorAsState(
        targetValue = targetBgColor,
        animationSpec = tween(durationMillis = 200, easing = AppleFluidEasing),
        label = "track_bg_color"
    )

    // Specular Hairline & Glowing White Focus Ring (TV Optimizations)
    val border = when {
        isFocused -> BorderStroke(2.5.dp, Color.White)
        isSelected -> BorderStroke(1.dp, AppleSeparator)
        else -> BorderStroke(0.8.dp, AppleSubtleBorder)
    }

    val shadowElevation = if (isFocused) 8.dp else 0.dp

    Box(
        modifier = modifier
            .testTag("track_item_${track.id}")
            .fillMaxWidth()
            .scale(scale)
            .shadow(
                elevation = shadowElevation,
                shape = shape,
                ambientColor = Color.Black,
                spotColor = Color.Black
            )
            .clip(shape)
            .background(backgroundColor)
            .border(border, shape)
            .focusable(interactionSource = interactionSource)
            .onKeyEvent { keyEvent ->
                val nativeEvent = keyEvent.nativeKeyEvent
                if (nativeEvent.action == KeyEvent.ACTION_DOWN) {
                    when (nativeEvent.keyCode) {
                        KeyEvent.KEYCODE_DPAD_CENTER,
                        KeyEvent.KEYCODE_ENTER,
                        KeyEvent.KEYCODE_NUMPAD_ENTER,
                        KeyEvent.KEYCODE_BUTTON_A -> {
                            if (nativeEvent.isLongPress || nativeEvent.repeatCount > 10) {
                                onToggleFavorite?.invoke()
                                true
                            } else if (nativeEvent.repeatCount == 0) {
                                onClick()
                                true
                            } else {
                                false
                            }
                        }
                        KeyEvent.KEYCODE_MENU -> {
                            showTrackMenu = true
                            true
                        }
                        else -> false
                    }
                } else {
                    false
                }
            }
            .clickable(
                interactionSource = interactionSource,
                indication = ripple(color = Color.White),
                onClick = onClick
            )
            .defaultMinSize(minHeight = 56.dp)
            .padding(horizontal = 14.dp, vertical = 10.dp)
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            // 4. Smooth Morphing Badge (Index / Play / Equalizer Wave)
            val badgeBgColor by animateColorAsState(
                targetValue = if (isSelected) AppleTextPrimary else AppleQuaternaryBackground,
                animationSpec = tween(durationMillis = 250, easing = AppleFluidEasing),
                label = "badge_bg"
            )

            Box(
                modifier = Modifier
                    .size(36.dp)
                    .clip(CircleShape)
                    .background(badgeBgColor),
                contentAlignment = Alignment.Center
            ) {
                AnimatedContent(
                    targetState = Triple(isSelected, isPlaying, index),
                    transitionSpec = {
                        fadeIn(animationSpec = tween(180, easing = AppleFluidEasing)) togetherWith
                                fadeOut(animationSpec = tween(150, easing = AppleFluidEasing))
                    },
                    label = "badge_content"
                ) { (selected, playing, idx) ->
                    if (selected && playing) {
                        Icon(
                            imageVector = Icons.Default.GraphicEq,
                            contentDescription = "Playing",
                            tint = AppleBaseBackground,
                            modifier = Modifier.size(18.dp)
                        )
                    } else if (selected) {
                        Icon(
                            imageVector = Icons.Default.PlayArrow,
                            contentDescription = "Selected",
                            tint = AppleBaseBackground,
                            modifier = Modifier.size(18.dp)
                        )
                    } else {
                        Text(
                            text = "${idx + 1}",
                            color = if (isFocused) AppleTextPrimary else AppleTextSecondary,
                            fontSize = 13.sp,
                            fontWeight = FontWeight.Bold
                        )
                    }
                }
            }

            Spacer(modifier = Modifier.width(12.dp))

            // Surah Title & Reciter Info
            Column(
                modifier = Modifier.weight(1f),
                verticalArrangement = Arrangement.Center
            ) {
                Text(
                    text = track.surahNameArabic,
                    color = if (isSelected || isFocused) AppleTextPrimary else AppleTextPrimary.copy(alpha = 0.9f),
                    fontSize = 15.sp,
                    fontWeight = if (isSelected || isFocused) FontWeight.Bold else FontWeight.Medium,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    style = androidx.compose.ui.text.TextStyle(textDirection = TextDirection.ContentOrRtl)
                )

                Spacer(modifier = Modifier.width(2.dp))

                Text(
                    text = track.reciterOrSubtitle,
                    color = if (isFocused) AppleTextSecondary else AppleTextTertiary,
                    fontSize = 12.sp,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    style = androidx.compose.ui.text.TextStyle(textDirection = TextDirection.ContentOrRtl)
                )
            }

            // Favorite Icon, Duration Badge & 3-Dot Track Menu
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                if (isFavorite) {
                    Icon(
                        imageVector = Icons.Default.Favorite,
                        contentDescription = "المفضلة",
                        tint = Color(0xFFFF3B30),
                        modifier = Modifier.size(17.dp)
                    )
                }

                if (track.durationMs > 0) {
                    Text(
                        text = formatDuration(track.durationMs),
                        color = if (isFocused) AppleTextSecondary else AppleTextTertiary,
                        fontSize = 12.sp,
                        fontWeight = FontWeight.Medium
                    )
                }

                if (onRename != null || onDelete != null) {
                    Box {
                        var isMoreFocused by remember { mutableStateOf(false) }
                        Box(
                            modifier = Modifier
                                .testTag("track_more_${track.id}")
                                .size(32.dp)
                                .clip(CircleShape)
                                .background(
                                    when {
                                        showTrackMenu -> Color.White.copy(alpha = 0.22f)
                                        isMoreFocused -> Color.White.copy(alpha = 0.18f)
                                        else -> Color.Transparent
                                    }
                                )
                                .onFocusChanged { isMoreFocused = it.isFocused }
                                .focusable()
                                .onKeyEvent { ke ->
                                    val ne = ke.nativeKeyEvent
                                    if (ne.action == KeyEvent.ACTION_DOWN &&
                                        (ne.keyCode == KeyEvent.KEYCODE_DPAD_CENTER ||
                                            ne.keyCode == KeyEvent.KEYCODE_ENTER ||
                                            ne.keyCode == KeyEvent.KEYCODE_NUMPAD_ENTER ||
                                            ne.keyCode == KeyEvent.KEYCODE_BUTTON_A)
                                    ) {
                                        showTrackMenu = true
                                        true
                                    } else {
                                        false
                                    }
                                }
                                .clickable { showTrackMenu = true },
                            contentAlignment = Alignment.Center
                        ) {
                            Icon(
                                imageVector = Icons.Default.MoreVert,
                                contentDescription = "خيارات التلاوة",
                                tint = if (isMoreFocused || showTrackMenu) AppleTextPrimary else AppleTextSecondary,
                                modifier = Modifier.size(18.dp)
                            )
                        }

                        DropdownMenu(
                            expanded = showTrackMenu,
                            onDismissRequest = { showTrackMenu = false },
                            shape = RoundedCornerShape(14.dp),
                            containerColor = Color(0xFF1C1C1E),
                            border = BorderStroke(0.5.dp, Color.White.copy(alpha = 0.08f)),
                            tonalElevation = 0.dp,
                            shadowElevation = 16.dp,
                            modifier = Modifier
                                .width(196.dp)
                                .padding(2.dp),
                            properties = PopupProperties(focusable = true)
                        ) {
                            if (onRename != null) {
                                TrackMenuOptionItem(
                                    label = "إعادة التسمية",
                                    icon = Icons.Default.Edit,
                                    onClick = {
                                        showTrackMenu = false
                                        onRename()
                                    }
                                )
                            }
                            if (onRename != null && onDelete != null) {
                                Box(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .padding(horizontal = 12.dp, vertical = 2.dp)
                                        .background(Color.White.copy(alpha = 0.08f))
                                        .defaultMinSize(minHeight = 0.5.dp)
                                        .size(height = 0.5.dp, width = 172.dp)
                                )
                            }
                            if (onDelete != null) {
                                TrackMenuOptionItem(
                                    label = "حذف التلاوة",
                                    icon = Icons.Default.Delete,
                                    isDanger = true,
                                    onClick = {
                                        showTrackMenu = false
                                        onDelete()
                                    }
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun TrackMenuOptionItem(
    label: String,
    icon: ImageVector,
    isDanger: Boolean = false,
    onClick: () -> Unit
) {
    var isFocused by remember { mutableStateOf(false) }
    val tint = if (isDanger) Color(0xFFFF453A) else AppleTextPrimary

    Row(
        modifier = Modifier
            .fillMaxWidth()
            .defaultMinSize(minHeight = 44.dp)
            .padding(horizontal = 4.dp, vertical = 2.dp)
            .clip(RoundedCornerShape(8.dp))
            .background(if (isFocused) Color.White.copy(alpha = 0.16f) else Color.Transparent)
            .onFocusChanged { isFocused = it.isFocused }
            .focusable()
            .onKeyEvent { ke ->
                val ne = ke.nativeKeyEvent
                if (ne.action == KeyEvent.ACTION_DOWN &&
                    (ne.keyCode == KeyEvent.KEYCODE_DPAD_CENTER ||
                        ne.keyCode == KeyEvent.KEYCODE_ENTER ||
                        ne.keyCode == KeyEvent.KEYCODE_NUMPAD_ENTER ||
                        ne.keyCode == KeyEvent.KEYCODE_BUTTON_A)
                ) {
                    onClick()
                    true
                } else {
                    false
                }
            }
            .clickable(onClick = onClick)
            .padding(horizontal = 12.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween
    ) {
        Text(
            text = label,
            color = tint,
            fontSize = 13.sp,
            fontWeight = if (isFocused) FontWeight.SemiBold else FontWeight.Medium,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            textAlign = TextAlign.Start,
            modifier = Modifier.weight(1f),
            style = androidx.compose.ui.text.TextStyle(textDirection = TextDirection.ContentOrRtl)
        )
        Icon(
            imageVector = icon,
            contentDescription = null,
            tint = if (isDanger) Color(0xFFFF453A) else if (isFocused) AppleTextPrimary else AppleTextSecondary,
            modifier = Modifier.size(18.dp)
        )
    }
}

private fun formatDuration(ms: Long): String {
    val totalSeconds = (ms / 1000).toInt()
    val minutes = totalSeconds / 60
    val seconds = totalSeconds % 60
    return String.format("%02d:%02d", minutes, seconds)
}
