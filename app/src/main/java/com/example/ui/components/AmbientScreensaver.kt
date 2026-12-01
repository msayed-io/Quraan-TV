package com.example.ui.components

import android.os.SystemClock
import android.view.KeyEvent
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.focusable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.key.onKeyEvent
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.time.AccurateTimeManager
import com.example.time.AccurateTimeState
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * Radical Apple-Style Ambient OLED Screensaver.
 * Uses AccurateTimeState anchored to SystemClock.elapsedRealtime() so the clock
 * is 100% immune to Android TV system clock jumps, resets, or wrong default timezones.
 * Dismisses instantly on any D-Pad button press.
 */
@Composable
fun AmbientScreensaver(
    timeState: AccurateTimeState,
    trackTitle: String = "",
    progress: Float = 0f,
    onDismiss: () -> Unit,
    modifier: Modifier = Modifier
) {
    val focusRequester = remember { FocusRequester() }

    LaunchedEffect(Unit) {
        focusRequester.requestFocus()
    }

    // Monotonic elapsedRealtime ticker (completely independent of TV's System.currentTimeMillis)
    var elapsedNowMs by remember { mutableLongStateOf(SystemClock.elapsedRealtime()) }

    LaunchedEffect(Unit) {
        while (isActive) {
            elapsedNowMs = SystemClock.elapsedRealtime()
            delay(500L)
        }
    }

    val trueUtcMillis = timeState.currentTrueUtcMillis(elapsedNowMs)
    val currentDate = Date(trueUtcMillis)
    val resolvedTz = remember(timeState.timeZoneId) { timeState.resolvedTimeZone() }

    val hoursFormat = remember(resolvedTz) {
        SimpleDateFormat("h", Locale.ENGLISH).apply { timeZone = resolvedTz }
    }
    val minutesFormat = remember(resolvedTz) {
        SimpleDateFormat("mm", Locale.ENGLISH).apply { timeZone = resolvedTz }
    }
    val amPmFormat = remember(resolvedTz) {
        SimpleDateFormat("a", Locale.ENGLISH).apply { timeZone = resolvedTz }
    }
    val dateFormat = remember(resolvedTz) {
        SimpleDateFormat("EEEE • d MMMM", Locale("ar")).apply { timeZone = resolvedTz }
    }

    val hoursText = hoursFormat.format(currentDate)
    val minutesText = minutesFormat.format(currentDate)
    val amPmText = amPmFormat.format(currentDate)
    val dateText = dateFormat.format(currentDate)
    val regionName = remember(timeState.timeZoneId) {
        AccurateTimeManager.getRegionDisplayName(timeState.timeZoneId)
    }

    // Smooth infinite blinking transition for the clock colon
    val infiniteTransition = rememberInfiniteTransition(label = "colon_blink_transition")
    val colonAlpha by infiniteTransition.animateFloat(
        initialValue = 1.0f,
        targetValue = 0.2f,
        animationSpec = infiniteRepeatable(
            animation = tween(durationMillis = 1000, easing = LinearEasing),
            repeatMode = RepeatMode.Reverse
        ),
        label = "colon_alpha"
    )

    val platinumWhite = Color(0xFFFAFAFA)

    CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Ltr) {
        Box(
            modifier = modifier
                .fillMaxSize()
                .background(Color.Black)
                .focusRequester(focusRequester)
                .focusable()
                .onKeyEvent { event ->
                    if (event.nativeKeyEvent.action == KeyEvent.ACTION_DOWN) {
                        onDismiss()
                        true
                    } else {
                        false
                    }
                },
            contentAlignment = Alignment.Center
        ) {
            Column(
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.Center
            ) {
                // Center-aligned Apple Watch / iOS Lockscreen Digital Clock
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.Center,
                    modifier = Modifier.padding(horizontal = 16.dp)
                ) {
                    // Hours
                    Text(
                        text = hoursText,
                        color = platinumWhite,
                        fontSize = 110.sp,
                        fontFamily = FontFamily.SansSerif,
                        fontWeight = FontWeight.Black,
                        letterSpacing = (-2).sp
                    )

                    // Smoothly blinking colon :
                    Text(
                        text = ":",
                        color = platinumWhite,
                        fontSize = 105.sp,
                        fontFamily = FontFamily.SansSerif,
                        fontWeight = FontWeight.Black,
                        modifier = Modifier.alpha(colonAlpha)
                    )

                    // Minutes
                    Text(
                        text = minutesText,
                        color = platinumWhite,
                        fontSize = 110.sp,
                        fontFamily = FontFamily.SansSerif,
                        fontWeight = FontWeight.Black,
                        letterSpacing = (-2).sp
                    )

                    Spacer(modifier = Modifier.width(16.dp))

                    // AM / PM indicator
                    Text(
                        text = amPmText,
                        color = platinumWhite.copy(alpha = 0.65f),
                        fontSize = 32.sp,
                        fontFamily = FontFamily.SansSerif,
                        fontWeight = FontWeight.Bold
                    )
                }

                Spacer(modifier = Modifier.height(10.dp))

                // Subtle OLED-safe Region & Sync Status Subtitle
                CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Rtl) {
                    Text(
                        text = "$dateText  •  $regionName  •  ${timeState.syncSource.displayLabelArabic}",
                        color = platinumWhite.copy(alpha = 0.42f),
                        fontSize = 14.sp,
                        fontWeight = FontWeight.Medium
                    )
                }
            }
        }
    }
}
