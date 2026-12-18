package com.motogeek.telemetry.launcher

import android.content.Context
import android.util.Log
import com.motogeek.telemetry.data.local.MotoGeekDatabase
import com.motogeek.telemetry.data.local.TelemetryTrackPointEntity
import com.motogeek.telemetry.domain.dsp.LeanAngleFilterPolicy
import kotlinx.coroutines.CancellationException
import java.io.File
import java.util.Locale
import kotlin.math.abs
import kotlin.math.roundToInt

/**
 * Pure SubRip (`.srt`) formatter that renders 1 Hz HUD telemetry cues from ride track points.
 */
object DvrTelemetrySrtFormatter {
    private const val MAX_SAMPLE_GAP_MS = 1_500L

    fun formatSrtTimestamp(offsetMs: Long): String {
        val clamped = offsetMs.coerceAtLeast(0L)
        val hours = clamped / 3_600_000L
        val minutes = (clamped % 3_600_000L) / 60_000L
        val seconds = (clamped % 60_000L) / 1_000L
        val millis = clamped % 1_000L
        return String.format(Locale.US, "%02d:%02d:%02d,%03d", hours, minutes, seconds, millis)
    }

    fun formatHudCueText(
        point: TelemetryTrackPointEntity,
        highlightBadge: String? = null
    ): String {
        val speedInt = if (point.speedKmh.isFinite()) point.speedKmh.roundToInt() else 0
        val line1 = listOfNotNull(
            "$speedInt km/h",
            LeanAngleFilterPolicy.formatSignedLean(point.leanAngleDeg),
            point.estimatedGear?.takeIf { it.isNotBlank() }?.let { "G$it" },
            point.engineRpm?.let { String.format(Locale.US, "%,d RPM", it) }
        ).joinToString("  |  ")

        val lateralG = if (point.lateralG.isFinite()) abs(point.lateralG) else 0.0
        val line2 = listOfNotNull(
            point.throttlePct?.takeIf { it.isFinite() }?.let { "TPS ${it.roundToInt()}%" },
            point.coolantTempC?.takeIf { it.isFinite() }?.let { "${it.roundToInt()}°C" },
            String.format(Locale.US, "%.2fG", lateralG),
            point.batteryVoltageV?.takeIf { it.isFinite() }?.let { String.format(Locale.US, "%.1fV", it) },
            highlightBadge?.takeIf { it.isNotBlank() }
        ).joinToString("  •  ")

        return if (line2.isNotEmpty()) "$line1\n$line2" else line1
    }

    fun buildSrtContent(
        clipStartEpochMs: Long,
        clipDurationMs: Long,
        points: List<TelemetryTrackPointEntity>,
        highlightBadge: String? = null
    ): String? {
        if (points.isEmpty() || clipDurationMs <= 0L) return null
        val durationSec = ((clipDurationMs + 999L) / 1_000L).toInt()
        if (durationSec <= 0) return null

        val sortedPoints = points.sortedBy { it.timestampMs }
        val sb = StringBuilder()
        var cursor = 0
        var cueIndex = 1

        for (sec in 0 until durationSec) {
            val targetEpochMs = clipStartEpochMs + sec * 1_000L
            while (
                cursor + 1 < sortedPoints.size &&
                abs(sortedPoints[cursor + 1].timestampMs - targetEpochMs) <=
                abs(sortedPoints[cursor].timestampMs - targetEpochMs)
            ) {
                cursor++
            }
            val nearest = sortedPoints[cursor]
            if (abs(nearest.timestampMs - targetEpochMs) > MAX_SAMPLE_GAP_MS) {
                continue
            }
            val startMs = sec * 1_000L
            val endMs = minOf((sec + 1) * 1_000L, clipDurationMs)
            if (endMs <= startMs) continue

            if (cueIndex > 1) {
                sb.append('\n')
            }
            sb.append(cueIndex++).append('\n')
            sb.append(formatSrtTimestamp(startMs))
                .append(" --> ")
                .append(formatSrtTimestamp(endMs))
                .append('\n')
            sb.append(formatHudCueText(nearest, highlightBadge)).append('\n')
        }

        return if (cueIndex == 1) null else sb.toString()
    }
}

/**
 * Generates an on-device `.srt` telemetry HUD sidecar file synchronized to a DVR clip's start epoch.
 */
object DvrTelemetrySrtGenerator {
    private const val TAG = "DvrTelemetrySrtGenerator"
    private const val QUERY_MARGIN_MS = 2_000L

    suspend fun generateSidecarForClip(
        context: Context,
        videoFile: File,
        outputSrtFile: File,
        clipDurationMs: Long = 185_000L
    ): File? {
        val clipStartMs = DvrRecordHighlightPolicy.parseClipStartEpochMs(videoFile.name) ?: return null
        return try {
            val dao = MotoGeekDatabase.getDatabase(context.applicationContext).motoGeekDao()
            val points = dao.getTrackPointsInTimeRange(
                startMs = clipStartMs - QUERY_MARGIN_MS,
                endMs = clipStartMs + clipDurationMs + QUERY_MARGIN_MS
            )
            val badge = DvrRecordHighlightPolicy.extractHighlightBadgeFromFilename(videoFile.name)
            val srtContent = DvrTelemetrySrtFormatter.buildSrtContent(
                clipStartEpochMs = clipStartMs,
                clipDurationMs = clipDurationMs,
                points = points,
                highlightBadge = badge
            ) ?: return null

            val parent = outputSrtFile.parentFile
            if (parent != null && !parent.exists() && !parent.mkdirs()) {
                Log.w(TAG, "Unable to create directory for SRT sidecar: ${parent.absolutePath}")
                return null
            }

            val tmpFile = File(parent ?: File("."), "${outputSrtFile.name}.tmp")
            if (tmpFile.exists()) {
                tmpFile.delete()
            }
            tmpFile.writeText(srtContent, Charsets.UTF_8)
            if (!tmpFile.renameTo(outputSrtFile)) {
                if (outputSrtFile.exists()) {
                    outputSrtFile.delete()
                }
                if (!tmpFile.renameTo(outputSrtFile)) {
                    outputSrtFile.writeText(srtContent, Charsets.UTF_8)
                    tmpFile.delete()
                }
            }
            outputSrtFile
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.w(TAG, "Failed to generate SRT sidecar for ${videoFile.name}", e)
            null
        }
    }
}
