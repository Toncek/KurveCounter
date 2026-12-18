package com.motogeek.telemetry.launcher.ui

import android.os.SystemClock
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.runtime.withFrameNanos

/** Pure JVM timeline for the V-Strom 650 startup animation (unit-testable). */
object VStromStartupTimeline {
    const val TOTAL_DURATION_MS = 2800L

    data class StartupFrame(
        val heroAlpha: Float,
        val sweepProgress: Float,
        val badgeAlpha: Float,
        val checkStage: Int,
        val exitAlpha: Float,
        val finished: Boolean
    )

    private fun ramp(t: Long, from: Long, to: Long): Float =
        ((t - from).toFloat() / (to - from).toFloat()).coerceIn(0f, 1f)

    fun evaluate(elapsedMs: Long): StartupFrame {
        val t = elapsedMs.coerceAtLeast(0L)
        val stage = when {
            t >= 1650L -> 3
            t >= 1200L -> 2
            t >= 750L -> 1
            else -> 0
        }
        return StartupFrame(
            heroAlpha = ramp(t, 0L, 450L),
            sweepProgress = ramp(t, 250L, 1500L),
            badgeAlpha = ramp(t, 350L, 900L),
            checkStage = stage,
            exitAlpha = 1f - ramp(t, 2300L, TOTAL_DURATION_MS),
            finished = t >= TOTAL_DURATION_MS
        )
    }
}

private val ChampionYellow = Color(0xFFFFD100)
private val Obsidian = Color(0xFF090B0E)

/**
 * Frame-clock driven overlay (works even when system animator_duration_scale is 0).
 */
@Composable
fun VStromStartupOverlay(
    dvrRecording: Boolean,
    tpmsReady: Boolean,
    onFinished: () -> Unit
) {
    val context = LocalContext.current
    val heroRes = remember {
        context.resources.getIdentifier("vstrom_startup_hero", "drawable", context.packageName)
    }
    var elapsedMs by remember { mutableLongStateOf(0L) }

    LaunchedEffect(Unit) {
        val start = SystemClock.uptimeMillis()
        while (true) {
            withFrameNanos { }
            elapsedMs = SystemClock.uptimeMillis() - start
            if (elapsedMs >= VStromStartupTimeline.TOTAL_DURATION_MS) break
        }
        onFinished()
    }

    val frame = VStromStartupTimeline.evaluate(elapsedMs)

    Box(
        modifier = Modifier
            .fillMaxSize()
            .alpha(frame.exitAlpha)
            .background(Obsidian)
            .clickable { onFinished() }
    ) {
        if (heroRes != 0) {
            Image(
                painter = painterResource(heroRes),
                contentDescription = null,
                contentScale = ContentScale.Crop,
                modifier = Modifier
                    .fillMaxSize()
                    .alpha(frame.heroAlpha)
            )
        }
        Canvas(modifier = Modifier.fillMaxSize()) {
            val barH = 10.dp.toPx()
            val y = size.height - barH * 3
            drawRect(Color(0x33FFD100), Offset(0f, y), Size(size.width, barH))
            drawRect(ChampionYellow, Offset(0f, y), Size(size.width * frame.sweepProgress, barH))
        }
        Column(
            modifier = Modifier
                .align(Alignment.CenterStart)
                .padding(start = 40.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Text(
                text = "V-STROM 650",
                color = ChampionYellow,
                fontSize = 46.sp,
                fontWeight = FontWeight.Black,
                modifier = Modifier.alpha(frame.badgeAlpha)
            )
            Text(
                text = "ADVENTURE COCKPIT",
                color = Color.White,
                fontSize = 16.sp,
                fontWeight = FontWeight.Bold,
                modifier = Modifier.alpha(frame.badgeAlpha)
            )
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                StartupPill("DVR REC", frame.checkStage >= 1, dvrRecording)
                StartupPill("TPMS OK", frame.checkStage >= 2, tpmsReady)
                StartupPill("OFFLINE NAV", frame.checkStage >= 3, true)
            }
        }
    }
}

@Composable
private fun StartupPill(label: String, visible: Boolean, ok: Boolean) {
    val bg = if (ok) ChampionYellow else Color(0xFF2B3442)
    val fg = if (ok) Color.Black else Color.White
    Text(
        text = label,
        color = fg,
        fontSize = 13.sp,
        fontWeight = FontWeight.ExtraBold,
        modifier = Modifier
            .alpha(if (visible) 1f else 0.15f)
            .clip(RoundedCornerShape(8.dp))
            .background(bg)
            .padding(horizontal = 10.dp, vertical = 5.dp)
    )
}
