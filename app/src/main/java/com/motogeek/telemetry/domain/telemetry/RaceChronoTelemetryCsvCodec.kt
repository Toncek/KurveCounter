package com.motogeek.telemetry.domain.telemetry

import com.motogeek.telemetry.data.local.RideSessionEntity
import com.motogeek.telemetry.data.local.TelemetryTrackPointEntity
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.time.Instant
import java.time.ZoneOffset
import java.time.format.DateTimeFormatter
import java.util.Locale
import kotlin.math.hypot

/**
 * RaceChrono v3 compatible CSV telemetry codec for exporting rides with GPS, IMU, and OBD-II data
 * to RaceRender 3, Telemetry Overlay, DashWare, RaceChrono, QGIS, Excel, and Python/pandas.
 */
object RaceChronoTelemetryCsvCodec {

    private const val HEADER_TITLE = "This file is created using KurveCounter (RaceChrono v3 compatible CSV)"
    private const val HEADER_FORMAT = "Format,3"
    private const val HEADER_SESSION_TYPE = "Session type,Ride"
    private const val HEADER_NOTE = "Note,GPS + IMU lean/braking + OBD-II telemetry"

    const val COLUMN_HEADER =
        "timestamp,fragment_id,lap_number,elapsed_time,distance_traveled,accuracy,altitude,bearing," +
            "device_battery_level,device_update_rate,fix_type,latitude,longitude,satellites," +
            "speed,speed_kmh,combined_acc,device_update_rate_imu,lateral_acc,lean_angle," +
            "longitudinal_acc,braking_g,accel_g,rpm,throttle_pos,engine_load,gear," +
            "obd_speed,coolant_temp,intake_temp,battery_voltage"

    const val UNITS_HEADER =
        "unix_time,,number,s,m,m,m,deg,%,Hz,,deg,deg,sats,m/s,km/h,G,Hz,G,deg,G,G,G," +
            "rpm,%,%,gear,km/h,C,C,V"

    private val UTC_FILENAME_FORMATTER: DateTimeFormatter =
        DateTimeFormatter.ofPattern("yyyyMMdd_HHmmss", Locale.US).withZone(ZoneOffset.UTC)

    fun encodeRideToCsv(
        ride: RideSessionEntity,
        trackPoints: List<TelemetryTrackPointEntity>,
        bikeName: String? = null
    ): String {
        val validPoints = GpxTelemetryCodec.filterValidTrackPoints(trackPoints)
            .sortedBy { it.timestampMs }

        val sessionTitle = sanitizeHeaderValue(
            ride.name?.takeIf { it.isNotBlank() } ?: "Ride #${ride.rideId}"
        )
        val trackName = sanitizeHeaderValue(
            bikeName?.takeIf { it.isNotBlank() }
                ?: ride.motorcycleId.takeIf { it.isNotBlank() }
                ?: "Motorcycle"
        )
        val createdIso = formatIsoTimestamp(ride.startTimeEpochMs)

        val sb = StringBuilder(256 + validPoints.size * 160)
        sb.append(HEADER_TITLE).append('\n')
        sb.append(HEADER_FORMAT).append('\n')
        sb.append("Session title,").append(csvEscape(sessionTitle)).append('\n')
        sb.append(HEADER_SESSION_TYPE).append('\n')
        sb.append("Track name,").append(csvEscape(trackName)).append('\n')
        sb.append("Created,").append(createdIso).append('\n')
        sb.append(HEADER_NOTE).append('\n')
        sb.append('\n')
        sb.append(COLUMN_HEADER).append('\n')
        sb.append(UNITS_HEADER).append('\n')

        if (validPoints.isEmpty()) {
            return sb.toString()
        }

        val startTimestampMs = validPoints.first().timestampMs
        var cumulativeDistanceM = 0.0

        for (i in validPoints.indices) {
            val pt = validPoints[i]
            if (i > 0) {
                val prev = validPoints[i - 1]
                val segDist = GpxTelemetryCodec.haversineDistanceMeters(
                    prev.latitude,
                    prev.longitude,
                    pt.latitude,
                    pt.longitude
                )
                if (segDist.isFinite() && segDist > 0.0) {
                    cumulativeDistanceM += segDist
                }
            }

            val elapsedSec = ((pt.timestampMs - startTimestampMs).coerceAtLeast(0L)) / 1000.0
            val unixTimeSec = pt.timestampMs / 1000.0
            val altitudeStr = formatFinite(pt.altitudeMeters, "%.2f")
            val bearingStr = resolveBearingString(validPoints, i)

            val safeSpeedKmh = pt.speedKmh.takeIf { it.isFinite() }?.coerceAtLeast(0.0) ?: 0.0
            val speedMs = safeSpeedKmh / 3.6
            val safeLatG = pt.lateralG.takeIf { it.isFinite() } ?: 0.0
            val safeLongG = pt.longitudinalG.takeIf { it.isFinite() } ?: 0.0
            val safeLeanDeg = pt.leanAngleDeg.takeIf { it.isFinite() } ?: 0.0
            val combinedAcc = hypot(safeLatG, safeLongG)
            val brakingG = normalizeZero((-safeLongG).coerceAtLeast(0.0))
            val accelG = normalizeZero(safeLongG.coerceAtLeast(0.0))

            // 1. timestamp
            sb.append(formatFinite(unixTimeSec, "%.3f", "0.000")).append(',')
            // 2. fragment_id
            sb.append(',')
            // 3. lap_number
            sb.append("1,")
            // 4. elapsed_time
            sb.append(formatFinite(elapsedSec, "%.3f", "0.000")).append(',')
            // 5. distance_traveled
            sb.append(formatFinite(cumulativeDistanceM, "%.2f", "0.00")).append(',')
            // 6. accuracy
            sb.append(',')
            // 7. altitude
            sb.append(altitudeStr).append(',')
            // 8. bearing
            sb.append(bearingStr).append(',')
            // 9. device_battery_level
            sb.append(',')
            // 10. device_update_rate
            sb.append(',')
            // 11. fix_type
            sb.append(',')
            // 12. latitude
            sb.append(formatFinite(pt.latitude, "%.7f")).append(',')
            // 13. longitude
            sb.append(formatFinite(pt.longitude, "%.7f")).append(',')
            // 14. satellites
            sb.append(',')
            // 15. speed (m/s)
            sb.append(formatFinite(speedMs, "%.3f", "0.000")).append(',')
            // 16. speed_kmh
            sb.append(formatFinite(safeSpeedKmh, "%.2f", "0.00")).append(',')
            // 17. combined_acc
            sb.append(formatFinite(combinedAcc, "%.3f", "0.000")).append(',')
            // 18. device_update_rate_imu
            sb.append(',')
            // 19. lateral_acc
            sb.append(formatFinite(normalizeZero(safeLatG), "%.3f", "0.000")).append(',')
            // 20. lean_angle
            sb.append(formatFinite(normalizeZero(safeLeanDeg), "%.2f", "0.00")).append(',')
            // 21. longitudinal_acc
            sb.append(formatFinite(normalizeZero(safeLongG), "%.3f", "0.000")).append(',')
            // 22. braking_g
            sb.append(formatFinite(brakingG, "%.3f", "0.000")).append(',')
            // 23. accel_g
            sb.append(formatFinite(accelG, "%.3f", "0.000")).append(',')
            // 24. rpm
            sb.append(pt.engineRpm?.toString() ?: "").append(',')
            // 25. throttle_pos
            sb.append(formatNullableFinite(pt.throttlePct, "%.1f")).append(',')
            // 26. engine_load
            sb.append(formatNullableFinite(pt.engineLoadPct, "%.1f")).append(',')
            // 27. gear
            sb.append(pt.estimatedGear?.trim()?.takeIf { it.isNotEmpty() }?.let { csvEscape(it) } ?: "").append(',')
            // 28. obd_speed
            sb.append(pt.ecuSpeedKmh?.toString() ?: "").append(',')
            // 29. coolant_temp
            sb.append(formatNullableFinite(pt.coolantTempC, "%.1f")).append(',')
            // 30. intake_temp
            sb.append(formatNullableFinite(pt.intakeAirTempC, "%.1f")).append(',')
            // 31. battery_voltage
            sb.append(formatNullableFinite(pt.batteryVoltageV, "%.2f"))
            sb.append('\n')
        }

        return sb.toString()
    }

    fun buildExportFileName(
        ride: RideSessionEntity,
        bikeName: String? = null,
        extension: String = "csv"
    ): String {
        val utcStamp = try {
            UTC_FILENAME_FORMATTER.format(Instant.ofEpochMilli(ride.startTimeEpochMs))
        } catch (_: Exception) {
            UTC_FILENAME_FORMATTER.format(Instant.now())
        }

        val sanitizedBike = sanitizeFileToken(bikeName, maxLength = 32)
        val sanitizedRide = sanitizeFileToken(ride.name, maxLength = 40)
            ?: "ride_${ride.rideId}"

        val baseParts = buildList {
            add("kurvecounter")
            if (sanitizedBike != null) add(sanitizedBike)
            if (sanitizedRide != sanitizedBike) add(sanitizedRide)
            add(utcStamp)
        }

        val safeExt = extension.trim()
            .trimStart('.')
            .lowercase(Locale.US)
            .replace(Regex("[^a-z0-9]"), "")
            .ifBlank { "csv" }

        return "${baseParts.joinToString("_")}.$safeExt"
    }

    fun writeRideCsvAtomically(dir: File, fileName: String, csvContent: String): File {
        val cleanName = fileName.trim()
        require(cleanName.isNotEmpty() && !cleanName.contains('/') && !cleanName.contains('\\') && cleanName != "." && cleanName != "..") {
            "Invalid export file name: '$fileName'"
        }

        if (!dir.exists() && !dir.mkdirs() && !dir.exists()) {
            throw IOException("Unable to create export directory: ${dir.absolutePath}")
        }

        val targetFile = File(dir, cleanName)
        val tmpFile = File(dir, "$cleanName.tmp")
        try {
            if (tmpFile.exists()) {
                tmpFile.delete()
            }
            FileOutputStream(tmpFile).use { fos ->
                fos.write(csvContent.toByteArray(Charsets.UTF_8))
                fos.flush()
                fos.fd.sync()
            }
            if (!tmpFile.renameTo(targetFile)) {
                if (targetFile.exists()) {
                    targetFile.delete()
                }
                if (!tmpFile.renameTo(targetFile)) {
                    throw IOException("Failed to rename ${tmpFile.absolutePath} to ${targetFile.absolutePath}")
                }
            }
            return targetFile
        } finally {
            if (tmpFile.exists()) {
                runCatching { tmpFile.delete() }
            }
        }
    }

    private fun resolveBearingString(points: List<TelemetryTrackPointEntity>, index: Int): String {
        val pt = points[index]
        val explicit = pt.headingDeg?.takeIf { it.isFinite() }
        if (explicit != null) {
            val normalized = normalizeZero(((explicit % 360.0) + 360.0) % 360.0)
            return formatFinite(normalized, "%.2f")
        }

        if (index > 0) {
            val prev = points[index - 1]
            val dist = GpxTelemetryCodec.haversineDistanceMeters(
                prev.latitude,
                prev.longitude,
                pt.latitude,
                pt.longitude
            )
            if (dist.isFinite() && dist >= 0.5) {
                val bearing = GpxTelemetryCodec.initialBearing(
                    prev.latitude,
                    prev.longitude,
                    pt.latitude,
                    pt.longitude
                )
                if (bearing.isFinite()) {
                    return formatFinite(normalizeZero(bearing), "%.2f")
                }
            }
        } else if (points.size > 1) {
            val next = points[1]
            val dist = GpxTelemetryCodec.haversineDistanceMeters(
                pt.latitude,
                pt.longitude,
                next.latitude,
                next.longitude
            )
            if (dist.isFinite() && dist >= 0.5) {
                val bearing = GpxTelemetryCodec.initialBearing(
                    pt.latitude,
                    pt.longitude,
                    next.latitude,
                    next.longitude
                )
                if (bearing.isFinite()) {
                    return formatFinite(normalizeZero(bearing), "%.2f")
                }
            }
        }
        return ""
    }

    private fun formatIsoTimestamp(epochMs: Long): String {
        return try {
            Instant.ofEpochMilli(epochMs).toString()
        } catch (_: Exception) {
            Instant.now().toString()
        }
    }

    private fun formatFinite(value: Double, pattern: String, fallback: String = ""): String {
        if (!value.isFinite()) return fallback
        return String.format(Locale.US, pattern, normalizeZero(value))
    }

    private fun formatNullableFinite(value: Double?, pattern: String): String {
        val safe = value?.takeIf { it.isFinite() } ?: return ""
        return String.format(Locale.US, pattern, normalizeZero(safe))
    }

    private fun normalizeZero(value: Double): Double = if (value == 0.0) 0.0 else value

    private fun sanitizeHeaderValue(value: String): String {
        return value.replace('\r', ' ').replace('\n', ' ').trim()
    }

    private fun csvEscape(value: String): String {
        val clean = value.replace('\r', ' ').replace('\n', ' ')
        return if (clean.contains(',') || clean.contains('"')) {
            "\"${clean.replace("\"", "\"\"")}\""
        } else {
            clean
        }
    }

    private fun sanitizeFileToken(raw: String?, maxLength: Int): String? {
        if (raw.isNullOrBlank()) return null
        val sanitized = raw.trim()
            .replace(Regex("[^A-Za-z0-9._-]"), "_")
            .replace(Regex("_+"), "_")
            .trim('_', '.', '-')
            .take(maxLength)
            .trim('_', '.', '-')
        return sanitized.ifBlank { null }
    }
}
