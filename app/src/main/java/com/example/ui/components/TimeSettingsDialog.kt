package com.example.ui.components

import android.os.SystemClock
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Public
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Remove
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.time.AccurateTimeManager
import com.example.time.AccurateTimeState
import com.example.ui.theme.AppleSecondaryBackground
import com.example.ui.theme.AppleSeparator
import com.example.ui.theme.AppleTertiaryBackground
import com.example.ui.theme.AppleTextPrimary
import com.example.ui.theme.AppleTextSecondary
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date
import java.util.Locale

@Composable
fun TimeSettingsDialog(
    timeState: AccurateTimeState,
    onSyncNow: () -> Unit,
    onSelectTimeZone: (String) -> Unit,
    onSetManualTime: (hour24: Int, minute: Int) -> Unit,
    onDismiss: () -> Unit
) {
    val closeFocusRequester = remember { FocusRequester() }
    var elapsedNowMs by remember { mutableLongStateOf(SystemClock.elapsedRealtime()) }

    LaunchedEffect(Unit) {
        try {
            closeFocusRequester.requestFocus()
        } catch (_: Exception) {
        }
        while (isActive) {
            elapsedNowMs = SystemClock.elapsedRealtime()
            delay(500L)
        }
    }

    val trueUtcMs = timeState.currentTrueUtcMillis(elapsedNowMs)
    val resolvedTz = remember(timeState.timeZoneId) { timeState.resolvedTimeZone() }

    val timeFmt = remember(resolvedTz) {
        SimpleDateFormat("hh:mm:ss a", Locale.ENGLISH).apply { timeZone = resolvedTz }
    }
    val dateFmt = remember(resolvedTz) {
        SimpleDateFormat("EEEE، d MMMM yyyy", Locale("ar")).apply { timeZone = resolvedTz }
    }

    val liveTimeText = timeFmt.format(Date(trueUtcMs))
    val liveDateText = dateFmt.format(Date(trueUtcMs))
    val regionName = remember(timeState.timeZoneId) {
        AccurateTimeManager.getRegionDisplayName(timeState.timeZoneId)
    }

    fun adjustManualMinutes(deltaMinutes: Int) {
        val cal = Calendar.getInstance(resolvedTz).apply {
            timeInMillis = trueUtcMs
            add(Calendar.MINUTE, deltaMinutes)
        }
        onSetManualTime(cal.get(Calendar.HOUR_OF_DAY), cal.get(Calendar.MINUTE))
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
                .width(560.dp)
                .clip(RoundedCornerShape(24.dp))
                .background(AppleSecondaryBackground)
                .border(BorderStroke(1.2.dp, AppleSeparator), RoundedCornerShape(24.dp))
                .padding(24.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(14.dp)
        ) {
            Text(
                text = "الساعة المستقلة والمنطقة الزمنية",
                color = AppleTextPrimary,
                fontSize = 18.sp,
                fontWeight = FontWeight.Bold,
                textAlign = TextAlign.Center
            )

            // Live Independent Clock Card
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(18.dp))
                    .background(AppleTertiaryBackground)
                    .padding(vertical = 14.dp, horizontal = 16.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(4.dp)
            ) {
                Text(
                    text = liveTimeText,
                    color = Color(0xFFFAFAFA),
                    fontSize = 34.sp,
                    fontFamily = FontFamily.SansSerif,
                    fontWeight = FontWeight.Black,
                    letterSpacing = 1.sp
                )
                Text(
                    text = "$liveDateText  •  $regionName",
                    color = AppleTextSecondary,
                    fontSize = 13.sp,
                    style = androidx.compose.ui.text.TextStyle(textDirection = TextDirection.ContentOrRtl)
                )
                Text(
                    text = if (timeState.isSyncing) {
                        "جارِ المزامنة مع خوادم التوقيت..."
                    } else {
                        "المصدر: ${timeState.syncSource.displayLabelArabic}"
                    },
                    color = if (timeState.isSynced) Color(0xFF30D158) else Color(0xFFFFD60A),
                    fontSize = 12.sp,
                    fontWeight = FontWeight.SemiBold
                )
            }

            if (!timeState.lastError.isNullOrBlank()) {
                Text(
                    text = timeState.lastError,
                    color = Color(0xFFFF9F0A),
                    fontSize = 12.sp,
                    textAlign = TextAlign.Center,
                    style = androidx.compose.ui.text.TextStyle(textDirection = TextDirection.ContentOrRtl)
                )
            }

            // Auto Sync Action + Manual Adjustments
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(10.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                FocusableCapsuleButton(
                    onClick = onSyncNow,
                    icon = Icons.Default.Refresh,
                    label = if (timeState.isSyncing) "جارِ المزامنة..." else "مزامنة تلقائية",
                    isPrimary = true,
                    buttonSize = 38.dp,
                    shape = RoundedCornerShape(19.dp),
                    testTag = "btn_time_sync_now",
                    modifier = Modifier.weight(1.2f)
                )

                FocusableCapsuleButton(
                    onClick = { adjustManualMinutes(-60) },
                    icon = Icons.Default.Remove,
                    label = "ساعة",
                    isDiskStyle = true,
                    buttonSize = 38.dp,
                    shape = RoundedCornerShape(19.dp),
                    testTag = "btn_time_minus_hour"
                )
                FocusableCapsuleButton(
                    onClick = { adjustManualMinutes(60) },
                    icon = Icons.Default.Add,
                    label = "ساعة",
                    isDiskStyle = true,
                    buttonSize = 38.dp,
                    shape = RoundedCornerShape(19.dp),
                    testTag = "btn_time_plus_hour"
                )
                FocusableCapsuleButton(
                    onClick = { adjustManualMinutes(-1) },
                    icon = Icons.Default.Remove,
                    label = "د",
                    isDiskStyle = true,
                    buttonSize = 38.dp,
                    shape = RoundedCornerShape(19.dp),
                    testTag = "btn_time_minus_min"
                )
                FocusableCapsuleButton(
                    onClick = { adjustManualMinutes(1) },
                    icon = Icons.Default.Add,
                    label = "د",
                    isDiskStyle = true,
                    buttonSize = 38.dp,
                    shape = RoundedCornerShape(19.dp),
                    testTag = "btn_time_plus_min"
                )
            }

            // Region / TimeZone Selector
            Column(
                modifier = Modifier.fillMaxWidth(),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    IconLabelRegion()
                    Text(
                        text = "اختر منطقتك الزمنية:",
                        color = AppleTextSecondary,
                        fontSize = 12.sp,
                        fontWeight = FontWeight.SemiBold
                    )
                }

                LazyRow(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    contentPadding = PaddingValues(horizontal = 2.dp)
                ) {
                    items(AccurateTimeManager.REGION_PRESETS, key = { it.zoneId }) { preset ->
                        val isSelected = preset.zoneId == timeState.timeZoneId
                        FocusableCapsuleButton(
                            onClick = { onSelectTimeZone(preset.zoneId) },
                            label = preset.arabicName,
                            isPrimary = isSelected,
                            buttonSize = 34.dp,
                            shape = RoundedCornerShape(17.dp),
                            testTag = "btn_tz_${preset.zoneId}"
                        )
                    }
                }
            }

            // Close button
            FocusableCapsuleButton(
                onClick = onDismiss,
                icon = Icons.Default.Close,
                label = "إغلاق",
                isDiskStyle = true,
                buttonSize = 38.dp,
                shape = RoundedCornerShape(19.dp),
                testTag = "btn_close_time_dialog",
                modifier = Modifier
                    .focusRequester(closeFocusRequester)
                    .width(150.dp)
            )
        }
    }
}

@Composable
private fun IconLabelRegion() {
    androidx.compose.material3.Icon(
        imageVector = Icons.Default.Public,
        contentDescription = null,
        tint = AppleTextSecondary,
        modifier = Modifier.padding(top = 1.dp)
    )
}
