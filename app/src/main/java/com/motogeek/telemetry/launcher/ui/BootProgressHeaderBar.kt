package com.motogeek.telemetry.launcher.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.motogeek.telemetry.ui.theme.LocalMotoTheme

@Immutable
data class BootProgressUiState(
    val progress: Float,
    val activeStageLabel: String,
    val motto: String,
    val visible: Boolean
)

/**
 * Pure JVM boot-progress state evaluator for the non-blocking cockpit header bar.
 */
object BootProgressEvaluator {

    const val READY_TIMEOUT_MS = 12_000L
    const val AUTO_HIDE_DELAY_MS = 1_500L
    const val MAX_VISIBLE_MS = 14_000L

    val MOTTOS = listOf(
        "V-STROM 650 • OFFLINE NAV READY",
        "DL650 • ZERO-DATA COCKPIT",
        "ADVENTURE TELEMETRY • ARMED",
        "TWISTIES MODE • SENSORS LIVE",
        "DUAL-CAM DVR • GUARDING RIDE",
        "SUZUKI V-TWIN • READY TO ROLL"
    )

    internal val MILESTONES = listOf(
        "SYS" to 0.20f,
        "MAP" to 0.50f,
        "DVR" to 0.72f,
        "GPS" to 0.88f,
        "READY" to 1.00f
    )

    fun evaluate(
        mapReady: Boolean,
        dvrRecording: Boolean,
        gpsLocked: Boolean,
        elapsedMs: Long,
        bootIndex: Int,
        readyAtElapsedMs: Long? = null
    ): BootProgressUiState {
        val safeElapsed = elapsedMs.coerceAtLeast(0L)
        val allReady = mapReady && dvrRecording && gpsLocked
        val isReady = allReady || safeElapsed >= READY_TIMEOUT_MS

        val (progress, activeStageLabel) = when {
            isReady -> 1.00f to "READY"
            gpsLocked -> 0.88f to "GPS"
            dvrRecording -> 0.72f to "DVR"
            mapReady -> 0.50f to "MAP"
            else -> 0.20f to "SYS"
        }

        val effectiveReadyAtMs = when {
            readyAtElapsedMs != null -> readyAtElapsedMs
            safeElapsed >= READY_TIMEOUT_MS -> READY_TIMEOUT_MS
            else -> null
        }
        val visible = when {
            safeElapsed >= MAX_VISIBLE_MS -> false
            isReady && effectiveReadyAtMs != null && (safeElapsed - effectiveReadyAtMs) >= AUTO_HIDE_DELAY_MS -> false
            else -> true
        }

        val mottoIdx = ((bootIndex % MOTTOS.size) + MOTTOS.size) % MOTTOS.size
        return BootProgressUiState(
            progress = progress,
            activeStageLabel = activeStageLabel,
            motto = MOTTOS[mottoIdx],
            visible = visible
        )
    }
}

/**
 * Slim 30.dp dark matte non-clickable pass-through boot progress header bar.
 * Lives in its own file to keep `MotoDvrCockpitScreenKt` DEX registers under 256.
 */
@Composable
fun BootProgressHeaderBar(
    state: BootProgressUiState,
    modifier: Modifier = Modifier
) {
    if (!state.visible) return

    val motoTheme = LocalMotoTheme.current
    val primary = motoTheme.primary
    val secondary = motoTheme.secondary
    val clampedProgress = state.progress.coerceIn(0f, 1f)

    Column(
        modifier = modifier
            .fillMaxWidth()
            .height(30.dp)
            .clip(RoundedCornerShape(8.dp))
            .background(motoTheme.cardHeaderBg.copy(alpha = 0.92f))
            .border(1.dp, motoTheme.accentBorder, RoundedCornerShape(8.dp))
            .testTag("boot_progress_header_bar")
    ) {
        Row(
            modifier = Modifier
                .weight(1f)
                .fillMaxWidth()
                .padding(horizontal = 10.dp),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(
                text = state.motto,
                color = primary,
                fontSize = 10.sp,
                fontWeight = FontWeight.ExtraBold,
                letterSpacing = 0.6.sp,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier
                    .weight(1f, fill = false)
                    .padding(end = 8.dp)
            )

            Row(
                horizontalArrangement = Arrangement.spacedBy(4.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                BootProgressEvaluator.MILESTONES.forEach { (label, threshold) ->
                    val isActive = state.activeStageLabel == label
                    val isCompleted = clampedProgress >= threshold
                    val chipBg = when {
                        isActive -> primary
                        isCompleted -> motoTheme.surfaceElevated
                        else -> motoTheme.surface
                    }
                    val chipText = when {
                        isActive -> motoTheme.onPrimary
                        isCompleted -> secondary
                        else -> motoTheme.textMuted
                    }
                    Text(
                        text = label,
                        color = chipText,
                        fontSize = 9.sp,
                        fontWeight = FontWeight.Black,
                        maxLines = 1,
                        modifier = Modifier
                            .clip(RoundedCornerShape(4.dp))
                            .background(chipBg)
                            .padding(horizontal = 5.dp, vertical = 1.dp)
                    )
                }
            }
        }

        Box(
            modifier = Modifier
                .fillMaxWidth()
                .height(3.dp)
                .background(motoTheme.surfaceElevated)
        ) {
            Box(
                modifier = Modifier
                    .fillMaxWidth(clampedProgress)
                    .fillMaxHeight()
                    .background(Brush.horizontalGradient(listOf(primary, secondary)))
            )
        }
    }
}
