package com.motogeek.telemetry.launcher

import android.content.Context
import android.util.Log
import androidx.sqlite.db.SupportSQLiteDatabase
import com.motogeek.telemetry.data.local.MotoGeekDatabase
import com.motogeek.telemetry.domain.dsp.RideQualityFilter
import com.motogeek.telemetry.service.TelemetryForegroundService
import kotlinx.coroutines.runBlocking
import java.io.File
import java.io.FileOutputStream
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.pow
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * Hardens GPX persistence and cleans up truncated artifacts or orphaned ride rows after power loss.
 */
object PowerLossRecoveryManager {
    private const val TAG = "PowerLossRecovery"

    fun repairTruncatedGpxXml(raw: String): String {
        val cleaned = raw.trimEnd('\u0000', ' ', '\t', '\r', '\n')
        if (cleaned.isBlank() || lastOpenTagIndex(cleaned, "gpx") < 0) {
            return raw
        }
        val gpxCloseIdx = cleaned.lastIndexOf("</gpx>")
        if (gpxCloseIdx >= 0) {
            return cleaned.substring(0, gpxCloseIdx + "</gpx>".length) + "\n"
        }

        var body = cleaned

        // Drop any trailing incomplete <trkpt>...</trkpt>
        val lastTrkptOpen = lastOpenTagIndex(body, "trkpt")
        val lastTrkptClose = body.lastIndexOf("</trkpt>")
        if (lastTrkptOpen > lastTrkptClose) {
            body = body.substring(0, lastTrkptOpen)
        }

        // Drop any trailing incomplete <wpt>...</wpt> before <trk>
        val lastWptOpen = lastOpenTagIndex(body, "wpt")
        val lastWptClose = body.lastIndexOf("</wpt>")
        val lastTrkOpenBeforeWptCheck = lastOpenTagIndex(body, "trk")
        if (lastWptOpen > lastWptClose && lastWptOpen > lastTrkOpenBeforeWptCheck) {
            body = body.substring(0, lastWptOpen)
        }

        // Strip any dangling partial tag at the end (e.g. "<ele>12.3" without ">" or "<trkse")
        val lastLt = body.lastIndexOf('<')
        val lastGt = body.lastIndexOf('>')
        if (lastLt > lastGt) {
            body = body.substring(0, lastLt)
        }
        body = body.trimEnd()

        if (lastOpenTagIndex(body, "gpx") < 0) {
            return raw
        }

        val sb = StringBuilder(body)

        val metaOpen = lastOpenTagIndex(body, "metadata")
        val metaClose = body.lastIndexOf("</metadata>")
        if (metaOpen > metaClose) {
            trimOpenLeafElements(sb, metaOpen, listOf("name", "time", "desc"))
            sb.append("\n  </metadata>")
        }

        val current = sb.toString()
        val trkSegOpen = lastOpenTagIndex(current, "trkseg")
        val trkSegClose = current.lastIndexOf("</trkseg>")
        if (trkSegOpen > trkSegClose) {
            sb.append("\n    </trkseg>")
        }

        val afterSeg = sb.toString()
        val trkOpen = lastOpenTagIndex(afterSeg, "trk")
        val trkClose = afterSeg.lastIndexOf("</trk>")
        if (trkOpen > trkClose) {
            if (trkSegOpen <= trkOpen) {
                trimOpenLeafElements(sb, trkOpen, listOf("name"))
            }
            sb.append("\n  </trk>")
        }

        sb.append("\n</gpx>\n")
        return sb.toString()
    }

    fun writeTextDurably(file: File, content: String) {
        file.parentFile?.mkdirs()
        FileOutputStream(file).use { fos ->
            fos.write(content.toByteArray(Charsets.UTF_8))
            fos.flush()
            fos.fd.sync()
        }
    }

    fun recoverAfterColdBoot(context: Context, preserveRideId: Long? = null) {
        val appCtx = context.applicationContext
        repairTruncatedGpxFiles(appCtx)
        finalizeOrphanedRideSessions(appCtx, preserveRideId)
    }

    private fun repairTruncatedGpxFiles(context: Context) {
        val gpxDir = File(context.filesDir, "gpx")
        if (!gpxDir.exists() || !gpxDir.isDirectory) return
        val gpxFiles = gpxDir.listFiles { file ->
            file.isFile && file.extension.equals("gpx", ignoreCase = true)
        }.orEmpty()

        for (file in gpxFiles) {
            runCatching {
                val raw = file.readText(Charsets.UTF_8)
                val trimmed = raw.trimEnd('\u0000', ' ', '\t', '\r', '\n')
                if (trimmed.isNotBlank() && lastOpenTagIndex(trimmed, "gpx") >= 0 && !trimmed.endsWith("</gpx>")) {
                    val repaired = repairTruncatedGpxXml(raw)
                    if (repaired.contains("</gpx>")) {
                        writeTextDurably(file, repaired)
                        Log.w(TAG, "Repaired truncated GPX file: ${file.name}")
                    }
                }
            }.onFailure { err ->
                Log.e(TAG, "Failed repairing GPX file ${file.name}", err)
            }
        }
    }

    fun finalizeOrphanedRideSessions(context: Context, preserveRideId: Long? = null) {
        runCatching {
            val database = MotoGeekDatabase.getDatabase(context)
            val db = database.openHelper.writableDatabase
            val dao = database.motoGeekDao()
            val orphans = mutableListOf<OrphanRideRow>()
            db.query(
                "SELECT rideId, startTimeEpochMs, distanceKm, maxSpeedKmh, maxLeanLeftDeg, maxLeanRightDeg, maxLateralG, maxBrakingG, maxAccelG " +
                    "FROM ride_sessions WHERE endTimeEpochMs <= 0 OR endTimeEpochMs < startTimeEpochMs"
            ).use { cursor ->
                while (cursor.moveToNext()) {
                    val rowRideId = cursor.getLong(0)
                    val activeRideId = TelemetryForegroundService.currentActiveRideId
                    if ((preserveRideId != null && preserveRideId > 0L && rowRideId == preserveRideId) ||
                        (activeRideId > 0L && rowRideId == activeRideId)
                    ) {
                        continue
                    }
                    orphans += OrphanRideRow(
                        rideId = rowRideId,
                        startTimeEpochMs = cursor.getLong(1),
                        distanceKm = cursor.getDouble(2),
                        maxSpeedKmh = cursor.getDouble(3),
                        maxLeanLeftDeg = cursor.getDouble(4),
                        maxLeanRightDeg = cursor.getDouble(5),
                        maxLateralG = cursor.getDouble(6),
                        maxBrakingG = cursor.getDouble(7),
                        maxAccelG = cursor.getDouble(8)
                    )
                }
            }

            if (orphans.isEmpty()) return

            val discardedOrphanIds = mutableListOf<Long>()
            db.beginTransaction()
            try {
                for (orphan in orphans) {
                    if (!finalizeSingleOrphan(db, orphan)) {
                        discardedOrphanIds += orphan.rideId
                    }
                }
                db.setTransactionSuccessful()
            } finally {
                db.endTransaction()
            }

            if (discardedOrphanIds.isNotEmpty()) {
                val gpxDir = File(context.filesDir, "gpx")
                runBlocking {
                    for (rideId in discardedOrphanIds) {
                        dao.deleteTrackPointsForRide(rideId)
                        dao.deleteCornerEventsForRide(rideId)
                        dao.deleteRideSession(rideId)
                        deleteRideGpxFiles(gpxDir, rideId)
                        Log.i(TAG, "Discarded zero-avg-speed orphaned ride_sessions row rideId=$rideId")
                    }
                }
            }
            db.checkpointForPowerLoss()
        }.onFailure { err ->
            Log.e(TAG, "Failed finalizing orphaned ride_sessions rows", err)
        }
    }

    private fun finalizeSingleOrphan(db: SupportSQLiteDatabase, orphan: OrphanRideRow): Boolean {
        var lastPointTs = orphan.startTimeEpochMs
        var prevLat: Double? = null
        var prevLon: Double? = null
        var computedDistanceKm = 0.0
        var maxSpeed = orphan.maxSpeedKmh.takeIf { it.isFinite() } ?: 0.0
        var maxLeanLeft = orphan.maxLeanLeftDeg.takeIf { it.isFinite() } ?: 0.0
        var maxLeanRight = orphan.maxLeanRightDeg.takeIf { it.isFinite() } ?: 0.0
        var maxLatG = orphan.maxLateralG.takeIf { it.isFinite() } ?: 0.0
        var maxBrakeG = orphan.maxBrakingG.takeIf { it.isFinite() } ?: 0.0
        var maxAccG = orphan.maxAccelG.takeIf { it.isFinite() } ?: 0.0
        var pointCount = 0

        db.query(
            "SELECT timestampMs, latitude, longitude, speedKmh, leanAngleDeg, longitudinalG, lateralG " +
                "FROM telemetry_track_points WHERE rideId = ? ORDER BY timestampMs ASC",
            arrayOf(orphan.rideId)
        ).use { c ->
            while (c.moveToNext()) {
                pointCount++
                val ts = c.getLong(0)
                if (ts > lastPointTs) lastPointTs = ts
                val lat = c.getDouble(1)
                val lon = c.getDouble(2)
                if (isValidCoord(lat, lon)) {
                    val pLat = prevLat
                    val pLon = prevLon
                    if (pLat != null && pLon != null) {
                        val d = haversineKm(pLat, pLon, lat, lon)
                        if (d.isFinite() && d >= 0.0) computedDistanceKm += d
                    }
                    prevLat = lat
                    prevLon = lon
                }
                val speed = c.getDouble(3)
                if (speed.isFinite() && speed > maxSpeed) maxSpeed = speed
                val lean = c.getDouble(4)
                if (lean.isFinite()) {
                    if (lean < 0.0) maxLeanLeft = maxOf(maxLeanLeft, abs(lean))
                    else maxLeanRight = maxOf(maxLeanRight, lean)
                }
                val longG = c.getDouble(5)
                if (longG.isFinite()) {
                    if (longG < 0.0) maxBrakeG = maxOf(maxBrakeG, abs(longG))
                    if (longG > 0.0) maxAccG = maxOf(maxAccG, longG)
                }
                val latG = c.getDouble(6)
                if (latG.isFinite()) {
                    maxLatG = maxOf(maxLatG, abs(latG))
                }
            }
        }

        val resolvedEndMs = lastPointTs.coerceAtLeast(orphan.startTimeEpochMs)
        val resolvedDistKm = if (orphan.distanceKm > 0.0 && orphan.distanceKm.isFinite()) {
            orphan.distanceKm
        } else {
            computedDistanceKm
        }
        val durationMs = (resolvedEndMs - orphan.startTimeEpochMs).coerceAtLeast(0L)
        val durationHours = durationMs / 3_600_000.0
        val avgSpeed = if (durationHours > 0.0) {
            (resolvedDistKm / durationHours).takeIf { it.isFinite() } ?: 0.0
        } else {
            0.0
        }

        if (RideQualityFilter.shouldDiscardCompletedRide(avgSpeed, resolvedDistKm, durationMs)) {
            return false
        }

        db.execSQL(
            "UPDATE ride_sessions SET endTimeEpochMs = ?, distanceKm = ?, avgSpeedKmh = ?, maxSpeedKmh = ?, " +
                "maxLeanLeftDeg = ?, maxLeanRightDeg = ?, maxLateralG = ?, maxBrakingG = ?, maxAccelG = ? " +
                "WHERE rideId = ?",
            arrayOf<Any>(
                resolvedEndMs,
                resolvedDistKm,
                avgSpeed,
                maxSpeed,
                maxLeanLeft,
                maxLeanRight,
                maxLatG,
                maxBrakeG,
                maxAccG,
                orphan.rideId
            )
        )
        Log.i(
            TAG,
            "Finalized orphaned ride_sessions row rideId=${orphan.rideId} points=$pointCount endTimeEpochMs=$resolvedEndMs"
        )
        return true
    }

    private fun deleteRideGpxFiles(gpxDir: File, rideId: Long) {
        if (!gpxDir.exists() || !gpxDir.isDirectory) return
        val exactName = "ride_${rideId}.gpx"
        val prefix = "ride_${rideId}_"
        gpxDir.listFiles { file ->
            file.isFile && (file.name == exactName || (file.name.startsWith(prefix) && file.name.endsWith(".gpx")))
        }?.forEach { file ->
            runCatching { file.delete() }
        }
    }

    private fun lastOpenTagIndex(text: String, tagName: String): Int {
        val pattern = Regex("<$tagName(?:\\s|>|$)")
        return pattern.findAll(text).lastOrNull()?.range?.first ?: -1
    }

    private fun trimOpenLeafElements(sb: StringBuilder, scopeStart: Int, tags: List<String>) {
        var cutAt = -1
        val text = sb.toString()
        for (tag in tags) {
            val open = lastOpenTagIndex(text, tag)
            val close = text.lastIndexOf("</$tag>")
            if (open > scopeStart && open > close) {
                cutAt = if (cutAt < 0) open else minOf(cutAt, open)
            }
        }
        if (cutAt >= 0) {
            sb.setLength(cutAt)
            while (sb.isNotEmpty() && sb[sb.length - 1].isWhitespace()) {
                sb.setLength(sb.length - 1)
            }
        }
    }

    private fun isValidCoord(lat: Double, lon: Double): Boolean =
        lat.isFinite() && lon.isFinite() &&
            lat in -90.0..90.0 && lon in -180.0..180.0 &&
            !(abs(lat) < 0.0001 && abs(lon) < 0.0001)

    private fun haversineKm(lat1: Double, lon1: Double, lat2: Double, lon2: Double): Double {
        val rKm = 6371.0
        val dLat = Math.toRadians(lat2 - lat1)
        val dLon = Math.toRadians(lon2 - lon1)
        val a = sin(dLat / 2).pow(2) +
            cos(Math.toRadians(lat1)) * cos(Math.toRadians(lat2)) * sin(dLon / 2).pow(2)
        val c = 2 * atan2(sqrt(a), sqrt((1.0 - a).coerceAtLeast(0.0)))
        return rKm * c
    }

    private data class OrphanRideRow(
        val rideId: Long,
        val startTimeEpochMs: Long,
        val distanceKm: Double,
        val maxSpeedKmh: Double,
        val maxLeanLeftDeg: Double,
        val maxLeanRightDeg: Double,
        val maxLateralG: Double,
        val maxBrakingG: Double,
        val maxAccelG: Double
    )
}
