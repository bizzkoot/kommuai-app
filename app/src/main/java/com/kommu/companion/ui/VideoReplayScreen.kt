package com.kommu.companion.ui

import android.net.Uri
import android.view.ViewGroup
import android.widget.FrameLayout
import androidx.annotation.OptIn
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Sync
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.media3.common.MediaItem
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.ui.PlayerView
import com.kommu.companion.logs.DriveLogEntry
import com.kommu.companion.logs.DriveLogPoint
import kotlinx.coroutines.delay
import kotlin.math.abs
import kotlin.math.roundToInt

/**
 * Phase 4: In-App UI Replay over downloaded dashcam MP4 segments.
 *
 * Requires `androidx.media3:media3-exoplayer` and `androidx.media3:media3-ui`.
 * Overlays live speed & engagement status synced to [segmentStartMs], with an
 * optional ±1 s manual nudge slider for phone-recorded logs.
 */
@OptIn(UnstableApi::class)
@Composable
fun VideoReplayScreen(
    videoUri: Uri,
    title: String = "Dashcam Replay",
    driveLog: DriveLogEntry? = null,
    segmentStartMs: Long? = null,
    onBack: () -> Unit = {},
    onSyncTelemetryClick: (() -> Unit)? = null,
    modifier: Modifier = Modifier,
) {
    val context = LocalContext.current
    val lifecycleOwner = LocalLifecycleOwner.current

    val exoPlayer = remember(videoUri) {
        ExoPlayer.Builder(context).build().apply {
            setMediaItem(MediaItem.fromUri(videoUri))
            prepare()
            playWhenReady = true
        }
    }

    var playerPositionMs by remember { mutableLongStateOf(0L) }
    var syncOffsetMs by remember { mutableLongStateOf(0L) }
    var showSyncSlider by remember { mutableStateOf(false) }

    // Pause on background and release strictly on dispose to prevent decoder leaks.
    DisposableEffect(lifecycleOwner, exoPlayer) {
        val observer = LifecycleEventObserver { _, event ->
            when (event) {
                Lifecycle.Event.ON_PAUSE, Lifecycle.Event.ON_STOP -> exoPlayer.pause()
                else -> Unit
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose {
            lifecycleOwner.lifecycle.removeObserver(observer)
            exoPlayer.release()
        }
    }

    // Poll playback position smoothly for HUD overlay updates.
    LaunchedEffect(exoPlayer) {
        while (true) {
            playerPositionMs = exoPlayer.currentPosition.coerceAtLeast(0L)
            delay(100L)
        }
    }

    val anchorStartMs = segmentStartMs ?: driveLog?.startTimeMs
    val currentPoint: DriveLogPoint? = remember(driveLog, anchorStartMs, playerPositionMs, syncOffsetMs) {
        if (driveLog == null || driveLog.points.isEmpty() || anchorStartMs == null) {
            null
        } else {
            val targetTs = anchorStartMs + playerPositionMs + syncOffsetMs
            findNearestLogPoint(driveLog.points, targetTs)
        }
    }

    val hasTelemetry = currentPoint != null
    val isEngaged = currentPoint?.engaged == true
    val borderColor = when {
        !hasTelemetry -> Color.Transparent
        isEngaged -> Color(0xFF22C55E) // Green when engaged
        else -> Color(0xFF94A3B8) // Neutral slate when standby/manual
    }

    Box(
        modifier = modifier
            .fillMaxSize()
            .background(Color.Black)
            .border(width = if (hasTelemetry) 3.dp else 0.dp, color = borderColor),
    ) {
        AndroidView(
            factory = { ctx ->
                PlayerView(ctx).apply {
                    player = exoPlayer
                    useController = true
                    layoutParams = FrameLayout.LayoutParams(
                        ViewGroup.LayoutParams.MATCH_PARENT,
                        ViewGroup.LayoutParams.MATCH_PARENT,
                    )
                }
            },
            update = { view -> view.player = exoPlayer },
            modifier = Modifier.fillMaxSize(),
        )

        // Top overlay bar: Back, title, and telemetry status / engagement dot
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .align(Alignment.TopCenter)
                .background(Color.Black.copy(alpha = 0.55f))
                .padding(horizontal = 8.dp, vertical = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                IconButton(onClick = onBack) {
                    Icon(
                        imageVector = Icons.AutoMirrored.Filled.ArrowBack,
                        contentDescription = "Back",
                        tint = Color.White,
                    )
                }
                Column {
                    Text(
                        text = title,
                        color = Color.White,
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.SemiBold,
                    )
                    if (driveLog != null && driveLog.carName.isNotBlank()) {
                        Text(
                            text = driveLog.carName,
                            color = Color.White.copy(alpha = 0.72f),
                            style = MaterialTheme.typography.labelSmall,
                        )
                    }
                }
            }

            if (hasTelemetry) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Surface(
                        color = Color.Black.copy(alpha = 0.65f),
                        shape = RoundedCornerShape(999.dp),
                    ) {
                        Row(
                            modifier = Modifier.padding(horizontal = 10.dp, vertical = 5.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Box(
                                modifier = Modifier
                                    .size(9.dp)
                                    .clip(CircleShape)
                                    .background(if (isEngaged) Color(0xFF22C55E) else Color(0xFF94A3B8)),
                            )
                            Spacer(modifier = Modifier.width(6.dp))
                            Text(
                                text = if (isEngaged) "ENGAGED" else "MANUAL",
                                color = Color.White,
                                fontSize = 11.sp,
                                fontWeight = FontWeight.Bold,
                            )
                        }
                    }

                    TextButton(onClick = { showSyncSlider = !showSyncSlider }) {
                        Icon(
                            imageVector = Icons.Default.Sync,
                            contentDescription = "Toggle sync nudge",
                            tint = Color.White,
                            modifier = Modifier.size(16.dp),
                        )
                        Spacer(modifier = Modifier.width(4.dp))
                        Text(
                            text = if (syncOffsetMs == 0L) "Sync" else "%+.1fs".format(syncOffsetMs / 1000.0),
                            color = Color.White,
                            fontSize = 12.sp,
                        )
                    }
                }
            } else {
                Surface(
                    onClick = { onSyncTelemetryClick?.invoke() },
                    color = Color(0xFFF59E0B).copy(alpha = 0.22f),
                    shape = RoundedCornerShape(999.dp),
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 10.dp, vertical = 5.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Icon(
                            imageVector = Icons.Default.Warning,
                            contentDescription = null,
                            tint = Color(0xFFFBBF24),
                            modifier = Modifier.size(14.dp),
                        )
                        Spacer(modifier = Modifier.width(5.dp))
                        Text(
                            text = "No telemetry synced",
                            color = Color(0xFFFEF3C7),
                            fontSize = 11.sp,
                            fontWeight = FontWeight.Medium,
                        )
                    }
                }
            }
        }

        // Speed readout overlay (top-left below header)
        if (currentPoint != null) {
            Surface(
                color = Color.Black.copy(alpha = 0.65f),
                shape = RoundedCornerShape(14.dp),
                modifier = Modifier
                    .align(Alignment.TopStart)
                    .padding(top = 64.dp, start = 14.dp),
            ) {
                Row(
                    modifier = Modifier.padding(horizontal = 14.dp, vertical = 8.dp),
                    verticalAlignment = Alignment.Bottom,
                ) {
                    Text(
                        text = currentPoint.speedKph.roundToInt().toString(),
                        color = Color.White,
                        fontSize = 30.sp,
                        fontWeight = FontWeight.Bold,
                    )
                    Spacer(modifier = Modifier.width(4.dp))
                    Text(
                        text = "km/h",
                        color = Color.White.copy(alpha = 0.72f),
                        fontSize = 12.sp,
                        modifier = Modifier.padding(bottom = 4.dp),
                    )
                }
            }
        }

        // Optional ±1 s telemetry sync nudge slider
        if (hasTelemetry && showSyncSlider) {
            Surface(
                color = Color.Black.copy(alpha = 0.78f),
                shape = RoundedCornerShape(12.dp),
                modifier = Modifier
                    .align(Alignment.BottomCenter)
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp, vertical = 88.dp),
            ) {
                Column(modifier = Modifier.padding(horizontal = 14.dp, vertical = 10.dp)) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text(
                            text = "Telemetry Sync Nudge",
                            color = Color.White,
                            style = MaterialTheme.typography.labelMedium,
                        )
                        Text(
                            text = "%+.2f s".format(syncOffsetMs / 1000.0),
                            color = Color(0xFF38BDF8),
                            style = MaterialTheme.typography.labelMedium,
                            fontWeight = FontWeight.Bold,
                        )
                    }
                    Slider(
                        value = syncOffsetMs.toFloat(),
                        onValueChange = { syncOffsetMs = it.roundToInt().toLong() },
                        valueRange = -1000f..1000f,
                        colors = SliderDefaults.colors(
                            thumbColor = Color(0xFF38BDF8),
                            activeTrackColor = Color(0xFF38BDF8),
                        ),
                    )
                }
            }
        }
    }
}

private fun findNearestLogPoint(points: List<DriveLogPoint>, targetMs: Long): DriveLogPoint? {
    if (points.isEmpty()) return null
    var low = 0
    var high = points.lastIndex
    while (low < high) {
        val mid = (low + high) / 2
        if (points[mid].timestampMs < targetMs) {
            low = mid + 1
        } else {
            high = mid
        }
    }
    val curr = points[low]
    val prev = if (low > 0) points[low - 1] else curr
    return if (abs(prev.timestampMs - targetMs) <= abs(curr.timestampMs - targetMs)) prev else curr
}
