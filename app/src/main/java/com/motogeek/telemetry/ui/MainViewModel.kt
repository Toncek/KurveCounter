package com.motogeek.telemetry.ui

import android.Manifest
import android.app.Application
import android.app.NotificationManager
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.telephony.SmsManager
import androidx.core.content.ContextCompat
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.motogeek.telemetry.car.CarNavSnapshot
import com.motogeek.telemetry.car.CarNavigationBridge
import com.motogeek.telemetry.car.CarNavigationDelegate
import com.motogeek.telemetry.car.CarPoiItem
import com.motogeek.telemetry.car.CarRoutePoint
import com.motogeek.telemetry.car.CarSavedRouteItem
import com.motogeek.telemetry.data.local.*
import com.motogeek.telemetry.domain.ble.BleTelemetryManager
import com.motogeek.telemetry.domain.dsp.LeanAngleFilterPolicy
import com.motogeek.telemetry.domain.offroad.ControllerAction
import com.motogeek.telemetry.domain.offroad.ControllerContext
import com.motogeek.telemetry.domain.offroad.DispatchedControllerEvent
import com.motogeek.telemetry.domain.offroad.KeyEventMapper
import com.motogeek.telemetry.domain.maintenance.ImportExportManager
import com.motogeek.telemetry.domain.maintenance.MaintenanceEvaluator
import com.motogeek.telemetry.domain.maintenance.MaintenanceNotificationPolicy
import com.motogeek.telemetry.domain.maintenance.MaintenanceTaskDto
import com.motogeek.telemetry.domain.maintenance.MotorcycleTemplateCatalog
import com.motogeek.telemetry.domain.maintenance.ServiceTaskDeduplicator
import com.motogeek.telemetry.domain.maps.MapStyleBuilder
import com.motogeek.telemetry.domain.maps.MapVisualTheme
import com.motogeek.telemetry.domain.maps.OfflineMapManager
import com.motogeek.telemetry.domain.maps.PassiveGpxOverlay
import com.motogeek.telemetry.domain.navigation.ActiveNavigationController
import com.motogeek.telemetry.domain.navigation.ActiveNavigationUiState
import com.motogeek.telemetry.domain.poi.FoursquarePoiProvider
import com.motogeek.telemetry.domain.poi.GooglePlacesAlongRouteClient
import com.motogeek.telemetry.domain.poi.OpenTripMapPoiProvider
import com.motogeek.telemetry.domain.poi.OsmCorridorPoiFinder
import com.motogeek.telemetry.domain.poi.OsmFreeSearchClient
import com.motogeek.telemetry.domain.poi.PoiResultItem
import com.motogeek.telemetry.domain.routing.ComputedRoute
import com.motogeek.telemetry.domain.routing.GeoUtils
import com.motogeek.telemetry.domain.routing.MapRoutePreviewSession
import com.motogeek.telemetry.domain.routing.PolylineCodec
import com.motogeek.telemetry.domain.routing.PreferredRoadSegment
import com.motogeek.telemetry.domain.routing.RoundtripPlannerEngine
import com.motogeek.telemetry.domain.routing.RouteEnrichmentEngine
import com.motogeek.telemetry.domain.routing.RoutePlannerEngine
import com.motogeek.telemetry.domain.routing.RouteWaypoint
import com.motogeek.telemetry.domain.routing.RoutingProfile
import com.motogeek.telemetry.domain.routing.SavedRouteHelper
import com.motogeek.telemetry.domain.sync.DriveSyncScheduler
import com.motogeek.telemetry.domain.onboarding.BikePurchaseCondition
import com.motogeek.telemetry.domain.onboarding.MaintenanceHistoryReviewItem
import com.motogeek.telemetry.domain.onboarding.NewBikeTutorialCoordinator
import com.motogeek.telemetry.domain.onboarding.NewBikeTutorialDraft
import com.motogeek.telemetry.domain.onboarding.NewBikeTutorialDraftStore
import com.motogeek.telemetry.domain.onboarding.ServiceBookBaselineCalculator
import com.motogeek.telemetry.domain.onboarding.SharedPreferencesTutorialDraftPersistence
import com.motogeek.telemetry.domain.onboarding.TutorialStage
import com.motogeek.telemetry.service.AppForegroundTracker
import com.motogeek.telemetry.service.LiveTelemetryState
import com.motogeek.telemetry.service.RideSimulatorEngine
import com.motogeek.telemetry.service.SettingsSnapshot
import com.motogeek.telemetry.service.TelemetryForegroundService
import com.motogeek.telemetry.service.TelemetryPreferences
import com.motogeek.telemetry.ui.theme.AppLang
import com.motogeek.telemetry.worker.MaintenanceCheckWorker
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.*
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import java.time.LocalDate
import java.time.format.DateTimeFormatter
import java.util.UUID
import java.util.concurrent.atomic.AtomicLong
import kotlin.math.min

data class FuelEconomyStats(
    val avgLitersPer100Km: Double = 0.0,
    val avgKmPerLiter: Double = 0.0,
    val bestLitersPer100Km: Double = 0.0,
    val totalLiters: Double = 0.0,
    val totalFuelCost: Double = 0.0,
    val totalFuelDistanceKm: Double = 0.0,
    val totalFuelLiters: Double = totalLiters,
    val avgPricePerLiter: Double = 0.0,
    val totalFuelSpent: Double = totalFuelCost,
    val trackedSpanKm: Double = totalFuelDistanceKm,
    val fillCount: Int = 0
)

data class TcoStats(
    val purchasePrice: Double = 0.0,
    val totalFuelCost: Double = 0.0,
    val totalPartsCost: Double = 0.0,
    val totalServiceCost: Double = 0.0,
    val totalCost: Double = 0.0,
    val totalDistanceKm: Double = 0.0,
    val costPerKm: Double = 0.0,
    val currency: String = "€",
    val serviceCost: Double = totalServiceCost,
    val partsCost: Double = totalPartsCost,
    val fuelCost: Double = totalFuelCost,
    val totalOperatingCost: Double = totalFuelCost + totalPartsCost + totalServiceCost,
    val totalInvestment: Double = totalCost,
    val ownedDistanceKm: Double = totalDistanceKm,
    val costPerMonth: Double = 0.0
)

data class RiderAnalyticsSummary(
    val totalRides: Int = 0,
    val totalDistanceKm: Double = 0.0,
    val totalDurationMs: Long = 0L,
    val totalElevationGainM: Double = 0.0,
    val maxSpeedKmh: Double = 0.0,
    val avgSpeedWeightedKmh: Double = 0.0,
    val peakLeanLeftDeg: Double = 0.0,
    val peakLeanRightDeg: Double = 0.0,
    val totalCorners: Int = 0,
    val totalLeftCorners: Int = 0,
    val totalRightCorners: Int = 0,
    val avgCornerScore: Double = 0.0,
    val avgTrailBrakingPct: Double = 0.0,
    val peakLateralG: Double = 0.0,
    val peakBrakingG: Double = 0.0,
    val peakAccelG: Double = 0.0,
    val peakTurnInRateDegPerSec: Double = 0.0,
    val topLeanRide: RideSessionEntity? = null,
    val fastestRide: RideSessionEntity? = null,
    val longestRide: RideSessionEntity? = null
)

object RiderAnalyticsCalculator {
    fun computeFuelEconomyStats(logs: List<FuelLogEntity>): FuelEconomyStats {
        if (logs.isEmpty()) return FuelEconomyStats()

        val totalLiters = logs.filter { it.liters.isFinite() && it.liters > 0.0 }.sumOf { it.liters }
        val totalSpent = logs.filter { it.totalCost.isFinite() && it.totalCost > 0.0 }.sumOf { it.totalCost }
        val avgPricePerLiter = if (totalLiters > 0.0 && totalSpent > 0.0) {
            (totalSpent / totalLiters).takeIf { it.isFinite() } ?: 0.0
        } else {
            val validPrices = logs.filter { it.pricePerLiter.isFinite() && it.pricePerLiter > 0.0 }
            if (validPrices.isNotEmpty()) validPrices.map { it.pricePerLiter }.average().takeIf { it.isFinite() } ?: 0.0 else 0.0
        }

        val sorted = logs
            .filter { it.odometerKm.isFinite() && it.odometerKm > 0.0 && it.liters.isFinite() && it.liters > 0.0 }
            .sortedBy { it.odometerKm }

        if (sorted.size < 2) {
            return FuelEconomyStats(
                avgLitersPer100Km = 0.0,
                avgKmPerLiter = 0.0,
                bestLitersPer100Km = 0.0,
                totalLiters = totalLiters,
                totalFuelCost = totalSpent,
                totalFuelDistanceKm = 0.0,
                totalFuelLiters = totalLiters,
                avgPricePerLiter = avgPricePerLiter,
                totalFuelSpent = totalSpent,
                trackedSpanKm = 0.0,
                fillCount = logs.size
            )
        }

        val totalOdoSpan = (sorted.last().odometerKm - sorted.first().odometerKm).coerceAtLeast(0.0)
        val fullIndices = sorted.indices.filter { sorted[it].isFullTank }

        var avgL100 = 0.0
        val segmentEfficiencies = mutableListOf<Double>()

        if (fullIndices.size >= 2) {
            var sumSegmentDist = 0.0
            var sumSegmentLiters = 0.0

            for (k in 0 until fullIndices.size - 1) {
                val startIdx = fullIndices[k]
                val endIdx = fullIndices[k + 1]
                val segDist = sorted[endIdx].odometerKm - sorted[startIdx].odometerKm
                val segLiters = (startIdx + 1..endIdx).sumOf { sorted[it].liters }

                if (segDist > 0.0 && segLiters > 0.0) {
                    val eff = (segLiters / segDist) * 100.0
                    if (eff.isFinite() && eff > 1.0 && eff < 30.0) {
                        segmentEfficiencies.add(eff)
                    }
                    sumSegmentDist += segDist
                    sumSegmentLiters += segLiters
                }
            }

            if (sumSegmentDist > 0.0 && sumSegmentLiters > 0.0) {
                avgL100 = ((sumSegmentLiters / sumSegmentDist) * 100.0).takeIf { it.isFinite() } ?: 0.0
            }
        }

        // Fallback if < 2 full tanks or no segments could be calculated:
        if (avgL100 <= 0.0 && totalOdoSpan > 0.0) {
            val consumedLiters = sorted.drop(1).sumOf { it.liters }
            if (consumedLiters > 0.0) {
                avgL100 = ((consumedLiters / totalOdoSpan) * 100.0).takeIf { it.isFinite() } ?: 0.0
            }

            for (i in 0 until sorted.size - 1) {
                val d = sorted[i + 1].odometerKm - sorted[i].odometerKm
                val l = sorted[i + 1].liters
                if (d > 0.0 && l > 0.0) {
                    val eff = (l / d) * 100.0
                    if (eff.isFinite() && eff > 1.0 && eff < 30.0) {
                        segmentEfficiencies.add(eff)
                    }
                }
            }
        }

        val bestL100 = if (segmentEfficiencies.isNotEmpty()) {
            val minEff = segmentEfficiencies.minOrNull() ?: avgL100
            if (avgL100 > 0.0) kotlin.math.min(avgL100, minEff) else minEff
        } else avgL100

        val avgKmL = if (avgL100 > 0.0) (100.0 / avgL100).takeIf { it.isFinite() } ?: 0.0 else 0.0

        return FuelEconomyStats(
            avgLitersPer100Km = avgL100,
            avgKmPerLiter = avgKmL,
            bestLitersPer100Km = bestL100,
            totalLiters = totalLiters,
            totalFuelCost = totalSpent,
            totalFuelDistanceKm = totalOdoSpan,
            totalFuelLiters = totalLiters,
            avgPricePerLiter = avgPricePerLiter,
            totalFuelSpent = totalSpent,
            trackedSpanKm = totalOdoSpan,
            fillCount = logs.size
        )
    }

    private fun parseIsoToEpochMs(dateStr: String?): Long? {
        if (dateStr.isNullOrBlank()) return null
        val clean = dateStr.trim()
        return try {
            java.time.LocalDate.parse(clean).atStartOfDay(java.time.ZoneOffset.UTC).toInstant().toEpochMilli()
        } catch (_: Exception) {
            try {
                val fmt = java.time.format.DateTimeFormatter.ofPattern("dd/MM/yyyy")
                java.time.LocalDate.parse(clean, fmt).atStartOfDay(java.time.ZoneOffset.UTC).toInstant().toEpochMilli()
            } catch (_: Exception) {
                try {
                    val fmt = java.time.format.DateTimeFormatter.ofPattern("yyyy.MM.dd")
                    java.time.LocalDate.parse(clean, fmt).atStartOfDay(java.time.ZoneOffset.UTC).toInstant().toEpochMilli()
                } catch (_: Exception) {
                    try {
                        val fmt = java.time.format.DateTimeFormatter.ofPattern("yyyy/MM/dd")
                        java.time.LocalDate.parse(clean, fmt).atStartOfDay(java.time.ZoneOffset.UTC).toInstant().toEpochMilli()
                    } catch (_: Exception) {
                        try {
                            java.time.Instant.parse(clean).toEpochMilli()
                        } catch (_: Exception) {
                            null
                        }
                    }
                }
            }
        }
    }

    fun computeTcoStats(
        bike: MotorcycleEntity?,
        fuelLogs: List<FuelLogEntity>,
        serviceLogs: List<ServiceLogEntity>,
        partLogs: List<PartLogEntity>,
        rides: List<RideSessionEntity>,
        nowMs: Long = System.currentTimeMillis()
    ): TcoStats {
        val purchasePrice = bike?.buyingPrice?.takeIf { it.isFinite() && it >= 0.0 } ?: 0.0
        val fuelTotal = fuelLogs.filter { it.totalCost.isFinite() && it.totalCost > 0.0 }.sumOf { it.totalCost }
        val partsTotal = partLogs.filter { it.cost.isFinite() && it.cost > 0.0 }.sumOf { it.cost }
        val serviceTotal = serviceLogs.filter { it.costEur.isFinite() && it.costEur > 0.0 }.sumOf { it.costEur }
        val operatingCost = fuelTotal + partsTotal + serviceTotal
        val totalCost = purchasePrice + operatingCost

        // Calculate owner-ridden distance
        var ownerDistance = if (bike != null) {
            (bike.totalOdometerKm - bike.baseOdometerKm).coerceAtLeast(0.0)
        } else 0.0

        if (ownerDistance < 1.0 && bike != null && bike.accumulatedTrackedKm >= 1.0) {
            ownerDistance = bike.accumulatedTrackedKm
        }

        if (ownerDistance < 1.0) {
            val validFuelOdo = fuelLogs.map { it.odometerKm }.filter { it.isFinite() && it > 0.0 }
            if (validFuelOdo.size >= 2) {
                val span = (validFuelOdo.maxOrNull()!! - validFuelOdo.minOrNull()!!).coerceAtLeast(0.0)
                if (span >= 1.0) ownerDistance = span
            }
        }

        if (ownerDistance < 1.0) {
            val rideDistSum = rides.filter { it.distanceKm.isFinite() && it.distanceKm > 0.0 }.sumOf { it.distanceKm }
            if (rideDistSum >= 1.0) ownerDistance = rideDistSum
        }

        val costPerKm = if (ownerDistance >= 1.0 && operatingCost > 0.0) {
            (operatingCost / ownerDistance).takeIf { it.isFinite() } ?: 0.0
        } else 0.0

        // Find earliest timestamp
        val candidateTimestamps = mutableListOf<Long>()
        bike?.startDateIso?.let { parseIsoToEpochMs(it)?.let { ms -> if (ms in 1_000_000_000_000L..nowMs) candidateTimestamps.add(ms) } }
        fuelLogs.forEach { parseIsoToEpochMs(it.dateIso)?.let { ms -> if (ms in 1_000_000_000_000L..nowMs) candidateTimestamps.add(ms) } }
        serviceLogs.forEach { parseIsoToEpochMs(it.performedAtIsoDate)?.let { ms -> if (ms in 1_000_000_000_000L..nowMs) candidateTimestamps.add(ms) } }
        partLogs.forEach { parseIsoToEpochMs(it.dateIso)?.let { ms -> if (ms in 1_000_000_000_000L..nowMs) candidateTimestamps.add(ms) } }
        rides.forEach { if (it.startTimeEpochMs in 1_000_000_000_000L..nowMs) candidateTimestamps.add(it.startTimeEpochMs) }

        val earliestMs = candidateTimestamps.minOrNull() ?: nowMs
        val elapsedMs = (nowMs - earliestMs).coerceAtLeast(0L)
        val elapsedDays = elapsedMs / (1000L * 60 * 60 * 24)
        val elapsedMonths = (elapsedDays / 30.4375).coerceAtLeast(1.0)

        val costPerMonth = if (operatingCost > 0.0) {
            (operatingCost / elapsedMonths).takeIf { it.isFinite() } ?: 0.0
        } else 0.0

        val totalDist = bike?.totalOdometerKm?.takeIf { it.isFinite() && it > 0.0 } ?: ownerDistance

        return TcoStats(
            purchasePrice = purchasePrice,
            totalFuelCost = fuelTotal,
            totalPartsCost = partsTotal,
            totalServiceCost = serviceTotal,
            totalCost = totalCost,
            totalDistanceKm = totalDist,
            costPerKm = costPerKm,
            currency = bike?.currencySymbol?.ifBlank { "€" } ?: "€",
            serviceCost = serviceTotal,
            partsCost = partsTotal,
            fuelCost = fuelTotal,
            totalOperatingCost = operatingCost,
            totalInvestment = totalCost,
            ownedDistanceKm = ownerDistance,
            costPerMonth = costPerMonth
        )
    }

    fun computeRiderAnalytics(
        rides: List<RideSessionEntity>,
        profileCode: String? = null
    ): RiderAnalyticsSummary {
        if (rides.isEmpty()) return RiderAnalyticsSummary()

        val totalRides = rides.size
        val totalDistanceKm = rides.filter { it.distanceKm.isFinite() && it.distanceKm > 0.0 }.sumOf { it.distanceKm }
        val totalDurationMs = rides.map { (it.endTimeEpochMs - it.startTimeEpochMs).coerceAtLeast(0L) }.sum()
        val totalElevationGainM = rides.filter { it.elevationGainMeters.isFinite() && it.elevationGainMeters > 0.0 }.sumOf { it.elevationGainMeters }

        val maxSpeedKmh = rides.map { it.maxSpeedKmh }.filter { it.isFinite() && it > 0.0 }.maxOrNull() ?: 0.0

        val validSpeedRides = rides.filter { it.distanceKm.isFinite() && it.distanceKm > 0.0 && it.avgSpeedKmh.isFinite() && it.avgSpeedKmh > 0.0 }
        val totalDistForSpeed = validSpeedRides.sumOf { it.distanceKm }
        val avgSpeedWeightedKmh = if (totalDistForSpeed > 0.0) {
            (validSpeedRides.sumOf { it.distanceKm * it.avgSpeedKmh } / totalDistForSpeed).takeIf { it.isFinite() } ?: 0.0
        } else {
            val speedList = rides.filter { it.avgSpeedKmh.isFinite() && it.avgSpeedKmh > 0.0 }.map { it.avgSpeedKmh }
            if (speedList.isNotEmpty()) speedList.average().takeIf { it.isFinite() } ?: 0.0 else 0.0
        }

        val peakLeanLeftDeg = LeanAngleFilterPolicy.selectPlausibleHistoricalPeak(
            rides.map { it.maxLeanLeftDeg },
            profileCode
        )
        val peakLeanRightDeg = LeanAngleFilterPolicy.selectPlausibleHistoricalPeak(
            rides.map { it.maxLeanRightDeg },
            profileCode
        )

        val totalLeftCorners = rides.sumOf { it.leftCornersCount.coerceAtLeast(0) }
        val totalRightCorners = rides.sumOf { it.rightCornersCount.coerceAtLeast(0) }
        var totalCorners = rides.sumOf { it.totalCornersCount.coerceAtLeast(0) }
        if (totalCorners == 0 && (totalLeftCorners + totalRightCorners) > 0) {
            totalCorners = totalLeftCorners + totalRightCorners
        }

        val scoredRides = rides.filter { it.avgCornerScore.isFinite() && it.avgCornerScore > 0.0 }
        val avgCornerScore = if (scoredRides.isNotEmpty()) {
            scoredRides.map { it.avgCornerScore }.average().takeIf { it.isFinite() } ?: 0.0
        } else 0.0

        val trailRides = rides.filter { it.trailBrakingScorePct.isFinite() && it.trailBrakingScorePct > 0.0 }
        val avgTrailBrakingPct = if (trailRides.isNotEmpty()) {
            trailRides.map { it.trailBrakingScorePct }.average().takeIf { it.isFinite() } ?: 0.0
        } else 0.0

        val peakLateralG = rides.map { it.maxLateralG }.filter { it.isFinite() && it > 0.0 }.maxOrNull() ?: 0.0
        val peakBrakingG = rides.map { it.maxBrakingG }.filter { it.isFinite() && it > 0.0 }.maxOrNull() ?: 0.0
        val peakAccelG = rides.map { it.maxAccelG }.filter { it.isFinite() && it > 0.0 }.maxOrNull() ?: 0.0
        val peakTurnInRateDegPerSec = rides.map { it.maxTurnInRateDegPerSec }.filter { it.isFinite() && it > 0.0 }.maxOrNull() ?: 0.0

        val topLeanRide = rides
            .mapNotNull { ride ->
                val safeLeft = LeanAngleFilterPolicy.sanitizeHistoricalPeakDeg(ride.maxLeanLeftDeg, profileCode) ?: 0.0
                val safeRight = LeanAngleFilterPolicy.sanitizeHistoricalPeakDeg(ride.maxLeanRightDeg, profileCode) ?: 0.0
                val bestPeak = kotlin.math.max(safeLeft, safeRight)
                if (bestPeak > 0.0) ride to bestPeak else null
            }
            .maxByOrNull { it.second }
            ?.first

        val fastestRide = rides
            .filter { it.maxSpeedKmh.isFinite() && it.maxSpeedKmh > 0.0 }
            .maxByOrNull { it.maxSpeedKmh }

        val longestRide = rides
            .filter { it.distanceKm.isFinite() && it.distanceKm > 0.0 }
            .maxByOrNull { it.distanceKm }

        return RiderAnalyticsSummary(
            totalRides = totalRides,
            totalDistanceKm = totalDistanceKm,
            totalDurationMs = totalDurationMs,
            totalElevationGainM = totalElevationGainM,
            maxSpeedKmh = maxSpeedKmh,
            avgSpeedWeightedKmh = avgSpeedWeightedKmh,
            peakLeanLeftDeg = peakLeanLeftDeg,
            peakLeanRightDeg = peakLeanRightDeg,
            totalCorners = totalCorners,
            totalLeftCorners = totalLeftCorners,
            totalRightCorners = totalRightCorners,
            avgCornerScore = avgCornerScore,
            avgTrailBrakingPct = avgTrailBrakingPct,
            peakLateralG = peakLateralG,
            peakBrakingG = peakBrakingG,
            peakAccelG = peakAccelG,
            peakTurnInRateDegPerSec = peakTurnInRateDegPerSec,
            topLeanRide = topLeanRide,
            fastestRide = fastestRide,
            longestRide = longestRide
        )
    }
}

fun computeFuelEconomyStats(logs: List<FuelLogEntity>): FuelEconomyStats =
    RiderAnalyticsCalculator.computeFuelEconomyStats(logs)

fun computeTcoStats(
    bike: MotorcycleEntity?,
    fuelLogs: List<FuelLogEntity>,
    serviceLogs: List<ServiceLogEntity>,
    partLogs: List<PartLogEntity>,
    rides: List<RideSessionEntity>,
    nowMs: Long = System.currentTimeMillis()
): TcoStats = RiderAnalyticsCalculator.computeTcoStats(bike, fuelLogs, serviceLogs, partLogs, rides, nowMs)

fun computeRiderAnalytics(
    rides: List<RideSessionEntity>,
    profileCode: String? = null
): RiderAnalyticsSummary =
    RiderAnalyticsCalculator.computeRiderAnalytics(rides, profileCode)

@OptIn(ExperimentalCoroutinesApi::class)
class MainViewModel(application: Application) : AndroidViewModel(application) {
    private val coordinator = com.motogeek.telemetry.domain.navigation.KurveAppCoordinator.getInstance(application)
    val repository: MotoGeekRepository = coordinator.repository
    val evaluator = MaintenanceEvaluator()
    val importExportManager: ImportExportManager
    val googleAuthManager = com.motogeek.telemetry.domain.backup.GoogleAuthManager(application)
    val googleDriveBackupManager: com.motogeek.telemetry.domain.backup.GoogleDriveBackupManager

    private var lastLoggedServiceId: String? = null

    private val telemetryPrefs = coordinator.telemetryPrefs
    private val _appLanguage = MutableStateFlow(AppLang.fromCode(telemetryPrefs.appLanguageCode))
    val appLanguage: StateFlow<AppLang> = _appLanguage.asStateFlow()

    private val _needsInitialLanguageChoice = MutableStateFlow(!telemetryPrefs.hasChosenInitialLanguage)
    val needsInitialLanguageChoice: StateFlow<Boolean> = _needsInitialLanguageChoice.asStateFlow()

    fun confirmInitialLanguage(lang: AppLang) {
        telemetryPrefs.appLanguageCode = lang.code
        telemetryPrefs.hasChosenInitialLanguage = true
        _appLanguage.value = lang
        _needsInitialLanguageChoice.value = false
    }

    fun setAppLanguage(lang: AppLang) {
        telemetryPrefs.appLanguageCode = lang.code
        telemetryPrefs.hasChosenInitialLanguage = true
        _appLanguage.value = lang
        _needsInitialLanguageChoice.value = false
    }

    fun toggleAppLanguage() {
        setAppLanguage(_appLanguage.value.next())
    }

    private val _showOnboarding = MutableStateFlow(false)
    val showOnboarding = _showOnboarding.asStateFlow()

    private val tutorialDraftPersistence = SharedPreferencesTutorialDraftPersistence(application)
    private val tutorialDraftStore = NewBikeTutorialDraftStore(tutorialDraftPersistence)
    private val tutorialCoordinator: NewBikeTutorialCoordinator
    private val tutorialMutex = Mutex()
    private val tutorialEditVersion = AtomicLong(0L)

    private val _tutorialDraft = MutableStateFlow<NewBikeTutorialDraft?>(null)
    val tutorialDraft: StateFlow<NewBikeTutorialDraft?> = _tutorialDraft.asStateFlow()

    val hasUnfinishedTutorialDraft: StateFlow<Boolean> = _tutorialDraft.map { draft ->
        draft != null && !draft.isOpen && (draft.hasAnyUserInput() || !draft.persistedBikeId.isNullOrBlank())
    }.stateIn(viewModelScope, SharingStarted.Eagerly, false)

    private val _tutorialStatusMessage = MutableStateFlow<String?>(null)
    val tutorialStatusMessage: StateFlow<String?> = _tutorialStatusMessage.asStateFlow()

    val activeMotorcycle: StateFlow<MotorcycleEntity?>
    val allMotorcycles: StateFlow<List<MotorcycleEntity>>
    val allRides: Flow<List<RideSessionEntity>>
    val plannedRoutes: StateFlow<List<PlannedRouteEntity>>
    val savedWaypoints: StateFlow<List<SavedWaypointEntity>>
    val homeWaypoint: StateFlow<SavedWaypointEntity?>

    val settingsSnapshot: StateFlow<SettingsSnapshot> = TelemetryPreferences.settingsFlow

    val offlineMapManager = coordinator.offlineMapManager
    val routePlannerEngine = coordinator.routePlannerEngine
    val roundtripPlannerEngine: RoundtripPlannerEngine = coordinator.roundtripPlannerEngine
    val navigationController: ActiveNavigationController = coordinator.navigationController
    val bleTelemetryManager = coordinator.bleTelemetryManager
    val keyEventMapper = KeyEventMapper()
    val osmFreeSearchClient: OsmFreeSearchClient get() = coordinator.osmFreeSearchClient
    val openTripMapProvider = coordinator.openTripMapProvider
    val foursquareProvider = coordinator.foursquareProvider
    val googlePlacesClient = coordinator.googlePlacesClient

    val passiveOverlays: StateFlow<List<PassiveGpxOverlay>> = coordinator.passiveOverlays
    val activeRouteEnrichedPois: StateFlow<List<PoiResultItem>> = coordinator.activeRouteEnrichedPois

    private val _controllerEvents = MutableSharedFlow<DispatchedControllerEvent>(extraBufferCapacity = 16)
    val controllerEvents: SharedFlow<DispatchedControllerEvent> = _controllerEvents.asSharedFlow()

    private val _activeControllerContext = MutableStateFlow(ControllerContext.MAP_VIEW)
    val activeControllerContext: StateFlow<ControllerContext> = _activeControllerContext.asStateFlow()

    private val _mapRoutePreviewSession = MutableStateFlow(MapRoutePreviewSession())
    val mapRoutePreviewSession: StateFlow<MapRoutePreviewSession> = _mapRoutePreviewSession.asStateFlow()

    private val _pendingSnoozeTaskTarget = MutableStateFlow<Pair<String, String>?>(null)
    val pendingSnoozeTaskTarget: StateFlow<Pair<String, String>?> = _pendingSnoozeTaskTarget.asStateFlow()

    fun setPendingSnoozeTaskTarget(bikeId: String, taskId: String) {
        if (bikeId.isBlank() || taskId.isBlank()) return
        _pendingSnoozeTaskTarget.value = bikeId to taskId
    }

    fun consumePendingSnoozeTaskTarget() {
        _pendingSnoozeTaskTarget.value = null
    }

    fun saveMapRoutePreviewSession(session: MapRoutePreviewSession) {
        _mapRoutePreviewSession.value = session
    }

    fun clearMapRoutePreviewSession() {
        _mapRoutePreviewSession.value = MapRoutePreviewSession()
    }

    init {
        telemetryPrefs.refreshFlow()
        viewModelScope.launch {
            TelemetryPreferences.settingsFlow
                .map { AppLang.fromCode(it.appLanguageCode) }
                .distinctUntilChanged()
                .collect { lang ->
                    if (_appLanguage.value != lang) {
                        _appLanguage.value = lang
                    }
                }
        }
        keyEventMapper.setBindings(KeyEventMapper.loadFromPrefs(application))
        importExportManager = ImportExportManager(application, repository)
        googleDriveBackupManager = com.motogeek.telemetry.domain.backup.GoogleDriveBackupManager(application, importExportManager)
        tutorialCoordinator = NewBikeTutorialCoordinator(repository, tutorialDraftStore)

        activeMotorcycle = repository.getActiveMotorcycleFlow().stateIn(
            scope = viewModelScope,
            started = SharingStarted.Eagerly,
            initialValue = null
        )

        allMotorcycles = repository.getAllMotorcycles().stateIn(
            scope = viewModelScope,
            started = SharingStarted.Eagerly,
            initialValue = emptyList()
        )

        allRides = repository.getAllRideSessions()

        plannedRoutes = repository.getActivePlannedRoutesFlow().stateIn(
            scope = viewModelScope,
            started = SharingStarted.WhileSubscribed(5000),
            initialValue = emptyList()
        )

        savedWaypoints = repository.getActiveSavedWaypointsFlow().stateIn(
            scope = viewModelScope,
            started = SharingStarted.WhileSubscribed(5000),
            initialValue = emptyList()
        )

        homeWaypoint = savedWaypoints.map { list ->
            list.firstOrNull {
                it.waypointId == HOME_WAYPOINT_ID || it.category.equals("HOME", ignoreCase = true)
            }
        }.stateIn(
            scope = viewModelScope,
            started = SharingStarted.WhileSubscribed(5000),
            initialValue = null
        )

        reloadPassiveOverlays()

        viewModelScope.launch {
            tutorialMutex.withLock {
                val restored = tutorialDraftStore.loadDraft()
                if (restored != null) {
                    if (restored.isOpen || restored.hasAnyUserInput() || !restored.persistedBikeId.isNullOrBlank()) {
                        _tutorialDraft.value = restored
                    } else {
                        tutorialDraftStore.clearDraft()
                    }
                }
            }

            val bikes = repository.getAllMotorcycles().first()
            val startupPrefs = application.getSharedPreferences("garage_startup", android.content.Context.MODE_PRIVATE)
            val firstGarage = !startupPrefs.getBoolean("initialized", false)
            startupPrefs.edit().putBoolean("initialized", true).apply()
            if (bikes.isEmpty() && firstGarage && googleAuthManager.getSignedInAccount() == null) {
                _showOnboarding.value = true
                applyTemplate(MotorcycleTemplateCatalog.universal)
            } else {
                _showOnboarding.value = false
                bikes.forEach {
                    repository.deduplicateMaintenanceTasksForBike(it.id)
                }
            }
            navigationController.restoreFromDatabaseIfActive()
            if (telemetryPrefs.simulationModeEnabled && !isDemoMode.value) {
                startDemoMode()
            }
        }
    }

    fun dismissOnboarding() {
        _showOnboarding.value = false
    }

    // --- New Motorcycle Onboarding Tutorial ---
    fun buildTutorialAiPrompt(draft: NewBikeTutorialDraft, langCode: String): String {
        return importExportManager.buildAiServiceManualPrompt(
            make = draft.make,
            model = draft.model,
            year = draft.yearText.trim().toIntOrNull(),
            engineDisplacementCc = draft.engineDisplacementCcText.trim().toIntOrNull(),
            type = draft.bikeType,
            langCode = langCode
        )
    }

    fun clearTutorialStatusMessage() {
        _tutorialStatusMessage.value = null
    }

    fun startNewBikeTutorial() {
        viewModelScope.launch {
            tutorialMutex.withLock {
                tutorialEditVersion.incrementAndGet()
                _tutorialStatusMessage.value = null
                val started = tutorialCoordinator.startOrResume()
                _tutorialDraft.value = started
            }
        }
    }

    fun resumeNewBikeTutorial() {
        viewModelScope.launch {
            tutorialMutex.withLock {
                tutorialEditVersion.incrementAndGet()
                _tutorialStatusMessage.value = null
                val existing = _tutorialDraft.value ?: tutorialDraftStore.loadDraft()
                if (existing != null) {
                    val reopened = tutorialCoordinator.updateDraft(existing.copy(isOpen = true))
                    _tutorialDraft.value = reopened
                } else {
                    _tutorialDraft.value = tutorialCoordinator.startOrResume()
                }
            }
        }
    }

    fun minimizeNewBikeTutorial() {
        viewModelScope.launch {
            tutorialMutex.withLock {
                val current = _tutorialDraft.value ?: return@withLock
                tutorialEditVersion.incrementAndGet()
                if (!current.hasAnyUserInput() && current.persistedBikeId.isNullOrBlank()) {
                    tutorialDraftStore.clearDraft()
                    _tutorialDraft.value = null
                } else {
                    val minimized = tutorialCoordinator.updateDraft(current.copy(isOpen = false))
                    _tutorialDraft.value = minimized
                }
            }
        }
    }

    fun updateTutorialDraft(updated: NewBikeTutorialDraft) {
        val version = tutorialEditVersion.incrementAndGet()
        _tutorialDraft.value = updated
        viewModelScope.launch {
            tutorialMutex.withLock {
                val latest = _tutorialDraft.value ?: updated
                val saved = tutorialCoordinator.updateDraft(latest)
                if (tutorialEditVersion.get() == version) {
                    _tutorialDraft.value = saved
                } else {
                    _tutorialDraft.update { current ->
                        current?.copy(lastAutosavedEpochMs = saved.lastAutosavedEpochMs)
                    }
                }
            }
        }
    }

    fun applyTutorialLlmJson(rawJson: String) {
        viewModelScope.launch {
            tutorialMutex.withLock {
                val current = _tutorialDraft.value ?: return@withLock
                val result = tutorialCoordinator.applyLlmJsonToDraft(current, rawJson)
                if (result.isSuccess) {
                    val updated = result.getOrThrow()
                    tutorialEditVersion.incrementAndGet()
                    val persisted = tutorialCoordinator.updateDraft(updated)
                    _tutorialDraft.value = persisted
                    val lang = _appLanguage.value
                    _tutorialStatusMessage.value = lang.pick(
                        "Parsed JSON: ${persisted.maintenanceTasks.size} maintenance tasks applied.",
                        "JSON spracovaný: použitých ${persisted.maintenanceTasks.size} úloh údržby.",
                        "วิเคราะห์ JSON สำเร็จ: นำเข้ารายการบำรุงรักษา ${persisted.maintenanceTasks.size} รายการแล้ว"
                    )
                } else {
                    val err = result.exceptionOrNull()?.message ?: "Invalid JSON"
                    val lang = _appLanguage.value
                    _tutorialStatusMessage.value = lang.pick(
                        "JSON parse failed: $err",
                        "Spracovanie JSON zlyhalo: $err",
                        "วิเคราะห์ JSON ไม่สำเร็จ: $err"
                    )
                }
            }
        }
    }

    fun saveTutorialBikeOnly() {
        viewModelScope.launch {
            tutorialMutex.withLock {
                val current = _tutorialDraft.value ?: return@withLock
                tutorialEditVersion.incrementAndGet()
                tutorialCoordinator.saveBikeOnly(current)
                _tutorialStatusMessage.value = null
                _tutorialDraft.value = null
            }
        }
    }

    fun proceedToMaintenanceReview() {
        viewModelScope.launch {
            tutorialMutex.withLock {
                val current = _tutorialDraft.value ?: return@withLock
                tutorialEditVersion.incrementAndGet()
                _tutorialStatusMessage.value = null
                val updated = tutorialCoordinator.saveBikeAndOpenMaintenanceReview(current)
                _tutorialDraft.value = updated
            }
        }
    }

    fun updateTutorialMaintenanceReviewItem(updatedItem: MaintenanceHistoryReviewItem) {
        val current = _tutorialDraft.value ?: return
        val modified = updatedItem.copy(isUserModified = true)
        val optimisticItems = if (current.maintenanceReviewItems.any { it.taskId == modified.taskId }) {
            current.maintenanceReviewItems.map { if (it.taskId == modified.taskId) modified else it }
        } else {
            current.maintenanceReviewItems + modified
        }
        val version = tutorialEditVersion.incrementAndGet()
        _tutorialDraft.value = current.copy(maintenanceReviewItems = optimisticItems)
        viewModelScope.launch {
            tutorialMutex.withLock {
                val latestDraft = _tutorialDraft.value ?: current
                val latestItem = latestDraft.maintenanceReviewItems.firstOrNull { it.taskId == modified.taskId } ?: modified
                val saved = tutorialCoordinator.updateMaintenanceReviewItem(latestDraft, latestItem)
                if (tutorialEditVersion.get() == version) {
                    _tutorialDraft.value = saved
                } else {
                    _tutorialDraft.update { draft ->
                        draft?.copy(lastAutosavedEpochMs = saved.lastAutosavedEpochMs)
                    }
                }
            }
        }
    }

    fun addTutorialMaintenanceTask(
        task: MaintenanceTaskDto,
        lastPerformedKmText: String = "",
        lastPerformedDateIso: String = "",
        wasNeverDone: Boolean = false
    ) {
        viewModelScope.launch {
            tutorialMutex.withLock {
                val current = _tutorialDraft.value ?: return@withLock
                tutorialEditVersion.incrementAndGet()
                val saved = tutorialCoordinator.addMaintenanceReviewTask(
                    draft = current,
                    task = task,
                    lastPerformedKmText = lastPerformedKmText,
                    lastPerformedDateIso = lastPerformedDateIso,
                    wasNeverDone = wasNeverDone
                )
                _tutorialDraft.value = saved
            }
        }
    }

    fun resetTutorialMaintenanceItemToExpected(taskId: String) {
        viewModelScope.launch {
            tutorialMutex.withLock {
                val current = _tutorialDraft.value ?: return@withLock
                val existingItem = current.maintenanceReviewItems.firstOrNull { it.taskId == taskId } ?: return@withLock
                val sourceTask = current.maintenanceTasks.firstOrNull { it.taskId == taskId }
                    ?: MaintenanceTaskDto(
                        taskId = existingItem.taskId,
                        category = existingItem.category,
                        taskName = existingItem.taskName,
                        actionType = existingItem.actionType,
                        firstBreakInAtKm = existingItem.firstBreakInAtKm,
                        intervalKm = existingItem.intervalKm,
                        intervalMonths = existingItem.intervalMonths,
                        warningThresholdKm = existingItem.warningThresholdKm,
                        warningThresholdDays = existingItem.warningThresholdDays,
                        oemPartNumbers = existingItem.oemPartNumbers,
                        notes = existingItem.notes
                    )
                val today = LocalDate.now()
                val currentOdo = current.currentOdometerKmText.trim().replace(',', '.').toDoubleOrNull()
                    ?.takeIf { it.isFinite() && it >= 0.0 } ?: 0.0
                val condition = current.purchaseCondition ?: if (currentOdo > 0.0) {
                    BikePurchaseCondition.USED
                } else {
                    BikePurchaseCondition.NEW
                }
                val bikeYear = current.yearText.trim().toIntOrNull()?.takeIf { it > 0 }
                val purchaseDate = current.purchaseDateIso.trim().ifBlank { today.toString() }
                val expectedItem = ServiceBookBaselineCalculator.buildExpectedHistory(
                    condition = condition,
                    currentOdometerKm = currentOdo,
                    bikeYear = bikeYear,
                    purchaseDateIso = purchaseDate,
                    tasks = listOf(sourceTask),
                    today = today
                ).first()

                val bikeId = current.persistedBikeId?.takeIf { it.isNotBlank() }
                if (bikeId != null) {
                    val log = ServiceBookBaselineCalculator.buildBaselineServiceLog(
                        motorcycleId = bikeId,
                        item = expectedItem,
                        condition = condition,
                        defaultDateIso = purchaseDate
                    )
                    if (log != null) {
                        repository.insertServiceLog(log)
                    } else {
                        repository.deleteServiceLog(ServiceBookBaselineCalculator.baselineLogId(bikeId, expectedItem.taskId))
                    }
                }

                tutorialEditVersion.incrementAndGet()
                val updatedItems = current.maintenanceReviewItems.map {
                    if (it.taskId == taskId) expectedItem else it
                }
                val saved = tutorialDraftStore.saveDraft(current.copy(maintenanceReviewItems = updatedItems))
                _tutorialDraft.value = saved
            }
        }
    }

    fun saveTutorialAndFinish() {
        viewModelScope.launch {
            tutorialMutex.withLock {
                val current = _tutorialDraft.value ?: return@withLock
                tutorialEditVersion.incrementAndGet()
                tutorialCoordinator.saveFinal(current)
                DriveSyncScheduler.syncNow(getApplication())
                _tutorialStatusMessage.value = null
                _tutorialDraft.value = null
            }
        }
    }

    fun discardTutorial(deletePersistedBike: Boolean) {
        viewModelScope.launch {
            tutorialMutex.withLock {
                val current = _tutorialDraft.value ?: tutorialDraftStore.loadDraft()
                tutorialEditVersion.incrementAndGet()
                if (current != null) {
                    tutorialCoordinator.discardDraft(current, deletePersistedBike = deletePersistedBike)
                } else {
                    tutorialDraftStore.clearDraft()
                }
                _tutorialStatusMessage.value = null
                _tutorialDraft.value = null
            }
        }
    }

    // --- Active Bike Reactive Streams ---
    val currentFuelLogs: StateFlow<List<FuelLogEntity>> = activeMotorcycle.flatMapLatest { bike ->
        if (bike != null) repository.getFuelLogsForMotorcycle(bike.id)
        else flowOf(emptyList())
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

    val currentPartLogs: StateFlow<List<PartLogEntity>> = activeMotorcycle.flatMapLatest { bike ->
        if (bike != null) repository.getPartLogsForMotorcycle(bike.id)
        else flowOf(emptyList())
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

    val currentServiceLogs: StateFlow<List<ServiceLogEntity>> = activeMotorcycle.flatMapLatest { bike ->
        if (bike != null) repository.getServiceLogsForMotorcycleFlow(bike.id)
        else flowOf(emptyList())
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

    val currentReminders: StateFlow<List<ReminderEntity>> = activeMotorcycle.flatMapLatest { bike ->
        if (bike != null) repository.getRemindersForMotorcycle(bike.id)
        else flowOf(emptyList())
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

    val currentAppLogs: StateFlow<List<AppLogEntity>> = activeMotorcycle.flatMapLatest { bike ->
        if (bike != null) repository.getAppLogsForMotorcycle(bike.id)
        else flowOf(emptyList())
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

    val currentRideSessions: StateFlow<List<RideSessionEntity>> = activeMotorcycle.flatMapLatest { bike ->
        if (bike != null) repository.getRideSessionsForMotorcycle(bike.id)
        else flowOf(emptyList())
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

    // --- Fuel Economy Stats Flow ---
    val fuelEconomyStats: StateFlow<FuelEconomyStats> = currentFuelLogs.map { logs ->
        RiderAnalyticsCalculator.computeFuelEconomyStats(logs)
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), FuelEconomyStats())

    // --- TCO Stats Flow ---
    val tcoStats: StateFlow<TcoStats> = combine(
        activeMotorcycle,
        currentFuelLogs,
        currentPartLogs,
        currentServiceLogs,
        currentRideSessions
    ) { bike, fuelLogs, partLogs, serviceLogs, rides ->
        RiderAnalyticsCalculator.computeTcoStats(bike, fuelLogs, serviceLogs, partLogs, rides)
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), TcoStats())

    // --- Rider Analytics Flow ---
    val riderAnalytics: StateFlow<RiderAnalyticsSummary> = combine(
        currentRideSessions,
        activeMotorcycle
    ) { rides, bike ->
        RiderAnalyticsCalculator.computeRiderAnalytics(rides, bike?.vehicleProfileType)
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), RiderAnalyticsSummary())

    // --- Bike Management ---
    fun selectActiveMotorcycle(id: String) {
        viewModelScope.launch {
            repository.selectActiveMotorcycle(id)
            repository.logActivity(id, "SYSTEM", "Motorcycle Selected", "Switched active bike")
            DriveSyncScheduler.syncNow(getApplication())
        }
    }

    fun addNewMotorcycle(
        name: String,
        make: String,
        model: String,
        year: Int,
        displacementCc: Int,
        startOdoKm: Double,
        price: Double,
        type: String,
        currencySymbol: String = "€",
        vehicleProfileType: String? = null,
        tankCapacityLiters: Double? = null
    ) {
        viewModelScope.launch {
            val id = UUID.randomUUID().toString()
            val cleanMake = make.trim()
            val cleanModel = model.trim()
            val resolvedProfile = VehicleProfileType.fromCode(vehicleProfileType, type)
            val newBike = MotorcycleEntity(
                id = id,
                name = name.trim().ifBlank { "$cleanMake $cleanModel".trim() },
                make = cleanMake,
                model = cleanModel,
                year = if (year > 0) year else 0,
                engineDisplacementCc = if (displacementCc > 0) displacementCc else 0,
                baseOdometerKm = startOdoKm.takeIf { it.isFinite() && it >= 0.0 } ?: 0.0,
                accumulatedTrackedKm = 0.0,
                manualAdjustmentOffsetKm = 0.0,
                technicalSpecsJson = "{}",
                buyingPrice = price.takeIf { it.isFinite() && it >= 0.0 } ?: 0.0,
                type = type.trim(),
                startDateIso = LocalDate.now().format(DateTimeFormatter.ISO_DATE),
                currencySymbol = currencySymbol.ifBlank { "€" },
                vehicleProfileType = resolvedProfile.code,
                tankCapacityLiters = tankCapacityLiters?.takeIf { it.isFinite() && it > 0.0 },
                isActive = true
            )
            repository.clearActiveMotorcycles()
            repository.insertMotorcycle(newBike)
            val json = Json { ignoreUnknownKeys = true; encodeDefaults = true }
            val defaultTasks = if (resolvedProfile == VehicleProfileType.CAR) {
                MotorcycleTemplateCatalog.buildStandardCarMaintenanceTasks(null, _appLanguage.value.code)
            } else {
                MotorcycleTemplateCatalog.buildStandardMaintenanceTasks(null, _appLanguage.value.code)
            }
            repository.insertMaintenanceTasks(toMaintenanceTaskEntities(defaultTasks, id, json))
            repository.logActivity(id, "SYSTEM", "Vehicle Created", "Added ${newBike.displayName} (${resolvedProfile.code})")
            DriveSyncScheduler.syncNow(getApplication())
        }
    }

    private fun toMaintenanceTaskEntities(
        tasks: List<MaintenanceTaskDto>,
        motorcycleId: String,
        json: Json
    ): List<MaintenanceTaskEntity> {
        return tasks.map { task ->
            MaintenanceTaskEntity(
                taskId = task.taskId,
                motorcycleId = motorcycleId,
                category = task.category,
                taskName = task.taskName,
                actionType = task.actionType,
                firstBreakInAtKm = task.firstBreakInAtKm,
                intervalKm = task.intervalKm,
                intervalMonths = task.intervalMonths,
                warningThresholdKm = task.warningThresholdKm,
                warningThresholdDays = task.warningThresholdDays,
                oemPartNumbersJson = json.encodeToString(task.oemPartNumbers),
                notes = task.notes
            )
        }
    }

    fun deleteMotorcycle(id: String) {
        viewModelScope.launch {
            repository.deleteMotorcycle(id)
            val remaining = repository.getAllMotorcycles().first()
            if (remaining.isNotEmpty()) {
                repository.selectActiveMotorcycle(remaining.first().id)
            }
            DriveSyncScheduler.syncNow(getApplication())
        }
    }

    fun updateActiveBikeOdometer(newKm: Double) {
        viewModelScope.launch {
            activeMotorcycle.value?.let { bike ->
                repository.updateOdometerManualOffset(
                    bike.id,
                    newKm,
                    bike.baseOdometerKm,
                    bike.accumulatedTrackedKm
                )
                repository.logActivity(
                    bike.id,
                    "SYSTEM",
                    "Odometer Calibrated",
                    "Adjusted odometer to ${newKm.toInt()} km"
                )
                DriveSyncScheduler.syncNow(getApplication())
            }
        }
    }

    private suspend fun syncOdometerMonotonicallyIfNeeded(motorcycleId: String, loggedOdoKm: Double) {
        if (!loggedOdoKm.isFinite() || loggedOdoKm <= 0.0) return
        val bike = repository.getMotorcycleById(motorcycleId) ?: activeMotorcycle.value
        if (bike != null && bike.id == motorcycleId && loggedOdoKm > bike.totalOdometerKm) {
            repository.updateOdometerManualOffset(
                bike.id,
                loggedOdoKm,
                bike.baseOdometerKm,
                bike.accumulatedTrackedKm
            )
        }
    }

    // --- CRUD Actions for Garage Data ---
    fun addFuelLog(fuelLog: FuelLogEntity) {
        viewModelScope.launch {
            repository.insertFuelLog(fuelLog)
            syncOdometerMonotonicallyIfNeeded(fuelLog.motorcycleId, fuelLog.odometerKm)
            repository.logActivity(
                fuelLog.motorcycleId,
                "FUEL",
                "Fuel Added",
                "${fuelLog.liters} L for ${fuelLog.totalCost} at ${fuelLog.odometerKm.toInt()} km"
            )
            DriveSyncScheduler.syncNow(getApplication())
        }
    }

    fun updateFuelLog(fuelLog: FuelLogEntity) {
        viewModelScope.launch {
            repository.updateFuelLog(fuelLog)
            syncOdometerMonotonicallyIfNeeded(fuelLog.motorcycleId, fuelLog.odometerKm)
            DriveSyncScheduler.syncNow(getApplication())
        }
    }

    fun deleteFuelLog(fuelId: Long) {
        viewModelScope.launch {
            repository.deleteFuelLog(fuelId)
        }
    }

    fun addPartLog(partLog: PartLogEntity) {
        viewModelScope.launch {
            repository.insertPartLog(partLog)
            syncOdometerMonotonicallyIfNeeded(partLog.motorcycleId, partLog.odometerKm)
            repository.logActivity(
                partLog.motorcycleId,
                "PARTS",
                "Part Installed",
                "${partLog.partName} (${partLog.brand}) at ${partLog.odometerKm.toInt()} km"
            )
            DriveSyncScheduler.syncNow(getApplication())
        }
    }

    fun updatePartLog(partLog: PartLogEntity) {
        viewModelScope.launch {
            repository.updatePartLog(partLog)
            syncOdometerMonotonicallyIfNeeded(partLog.motorcycleId, partLog.odometerKm)
            DriveSyncScheduler.syncNow(getApplication())
        }
    }

    fun deletePartLog(partId: Long) {
        viewModelScope.launch {
            repository.deletePartLog(partId)
        }
    }

    fun addServiceLog(serviceLog: ServiceLogEntity) {
        viewModelScope.launch {
            val existingTasks = repository.getMaintenanceTasksForMotorcycle(serviceLog.motorcycleId)
            val remappedLog = ServiceTaskDeduplicator.remapServiceLog(serviceLog, existingTasks)
            repository.insertServiceLog(remappedLog)
            repository.deduplicateMaintenanceTasksForBike(serviceLog.motorcycleId)
            syncOdometerMonotonicallyIfNeeded(remappedLog.motorcycleId, remappedLog.odometerAtServiceKm)
            repository.logActivity(
                remappedLog.motorcycleId,
                "SERVICE",
                remappedLog.serviceTitle,
                "Serviced at ${remappedLog.odometerAtServiceKm.toInt()} km"
            )
            DriveSyncScheduler.syncNow(getApplication())
        }
    }

    fun updateServiceLog(serviceLog: ServiceLogEntity) {
        viewModelScope.launch {
            val existingTasks = repository.getMaintenanceTasksForMotorcycle(serviceLog.motorcycleId)
            val remappedLog = ServiceTaskDeduplicator.remapServiceLog(serviceLog, existingTasks)
            repository.updateServiceLog(remappedLog)
            repository.deduplicateMaintenanceTasksForBike(serviceLog.motorcycleId)
            syncOdometerMonotonicallyIfNeeded(remappedLog.motorcycleId, remappedLog.odometerAtServiceKm)
            DriveSyncScheduler.syncNow(getApplication())
        }
    }

    fun deleteServiceLog(logId: String) {
        viewModelScope.launch { repository.deleteServiceLog(logId) }
    }

    fun upsertMaintenanceTask(task: MaintenanceTaskEntity) {
        viewModelScope.launch {
            repository.insertMaintenanceTask(task)
            repository.deduplicateMaintenanceTasksForBike(task.motorcycleId)
        }
    }

    fun deleteMaintenanceTask(taskId: String, motorcycleId: String) {
        viewModelScope.launch {
            repository.deleteMaintenanceTask(taskId, motorcycleId)
        }
    }

    fun snoozeMaintenanceTask(motorcycleId: String, taskId: String, days: Int) {
        if (motorcycleId.isBlank() || taskId.isBlank()) return
        val nowMs = System.currentTimeMillis()
        val key = MaintenanceNotificationPolicy.taskKey(motorcycleId, taskId)
        val currentMap = MaintenanceNotificationPolicy.parseSnoozeMap(telemetryPrefs.maintenanceTaskSnoozeUntilJson)
        val updatedMap = MaintenanceNotificationPolicy.snoozeForDays(currentMap, key, days, nowMs)
        updateSettings {
            it.maintenanceTaskSnoozeUntilJson = MaintenanceNotificationPolicy.serializeSnoozeMap(updatedMap, nowMs)
        }
        val nm = getApplication<Application>().getSystemService(NotificationManager::class.java)
        nm?.cancel((motorcycleId + "::" + taskId).hashCode())
        DriveSyncScheduler.syncNow(getApplication())
    }

    fun wakeMaintenanceTask(motorcycleId: String, taskId: String) {
        if (motorcycleId.isBlank() || taskId.isBlank()) return
        val nowMs = System.currentTimeMillis()
        val key = MaintenanceNotificationPolicy.taskKey(motorcycleId, taskId)
        val currentMap = MaintenanceNotificationPolicy.parseSnoozeMap(telemetryPrefs.maintenanceTaskSnoozeUntilJson)
        if (!currentMap.containsKey(key)) return
        val updatedMap = MaintenanceNotificationPolicy.clearSnooze(currentMap, key)
        updateSettings {
            it.maintenanceTaskSnoozeUntilJson = MaintenanceNotificationPolicy.serializeSnoozeMap(updatedMap, nowMs)
        }
        DriveSyncScheduler.syncNow(getApplication())
    }

    fun wakeAllMaintenanceTasks() {
        val currentMap = MaintenanceNotificationPolicy.parseSnoozeMap(telemetryPrefs.maintenanceTaskSnoozeUntilJson)
        if (currentMap.isEmpty() && telemetryPrefs.maintenanceTaskSnoozeUntilJson == "{}") return
        updateSettings {
            it.maintenanceTaskSnoozeUntilJson = "{}"
        }
        DriveSyncScheduler.syncNow(getApplication())
    }

    fun setMaintenanceNotificationsEnabled(enabled: Boolean) {
        updateSettings {
            it.maintenanceNotificationsEnabled = enabled
        }
        if (!enabled) {
            MaintenanceCheckWorker.cancelAllMaintenanceNotifications(getApplication())
        }
        DriveSyncScheduler.syncNow(getApplication())
    }

    fun setNotificationsOnlyWhenAppOpen(enabled: Boolean) {
        updateSettings {
            it.notificationsOnlyWhenAppOpen = enabled
        }
        if (enabled && !AppForegroundTracker.isAppInForeground) {
            MaintenanceCheckWorker.cancelAllMaintenanceNotifications(getApplication())
        }
        DriveSyncScheduler.syncNow(getApplication())
    }

    fun addReminder(reminder: ReminderEntity) {
        viewModelScope.launch { repository.insertReminder(reminder) }
    }

    fun updateReminder(reminder: ReminderEntity) {
        viewModelScope.launch { repository.updateReminder(reminder) }
    }

    fun deleteReminder(reminderId: Long) {
        viewModelScope.launch { repository.deleteReminder(reminderId) }
    }

    fun deleteAppLog(logId: String) {
        viewModelScope.launch { repository.deleteAppLog(logId) }
    }

    fun clearAppLogs() {
        viewModelScope.launch {
            activeMotorcycle.value?.let { repository.clearAppLogs(it.id) }
        }
    }

    fun applyTemplate(
        template: com.motogeek.telemetry.domain.maintenance.MotorcycleBackupDto,
        applyToActiveBike: Boolean = false
    ) {
        viewModelScope.launch {
            val json = Json { ignoreUnknownKeys = true; prettyPrint = true; encodeDefaults = true }
            val currentActive = activeMotorcycle.value
            val targetBikeId: String

            if (applyToActiveBike && currentActive != null) {
                targetBikeId = currentActive.id
                val updatedSpecsJson = template.technicalSpecs?.let { json.encodeToString(it) } ?: currentActive.technicalSpecsJson
                repository.updateMotorcycle(
                    currentActive.copy(
                        technicalSpecsJson = updatedSpecsJson,
                        vehicleProfileType = template.motorcycle.vehicleProfileType,
                        tankCapacityLiters = template.motorcycle.tankCapacityLiters ?: currentActive.tankCapacityLiters
                    )
                )
                repository.logActivity(
                    targetBikeId,
                    "SYSTEM",
                    "Template Specs Applied",
                    "Applied ${template.motorcycle.make} ${template.motorcycle.model} specs & schedule"
                )
            } else {
                targetBikeId = UUID.randomUUID().toString()
                repository.clearActiveMotorcycles()
                val bikeEntity = MotorcycleEntity(
                    id = targetBikeId,
                    name = template.motorcycle.name.ifBlank { "${template.motorcycle.make} ${template.motorcycle.model}".trim() },
                    make = template.motorcycle.make,
                    model = template.motorcycle.model,
                    year = template.motorcycle.year,
                    engineDisplacementCc = template.motorcycle.engineDisplacementCc,
                    baseOdometerKm = template.motorcycle.baseOdometerKm,
                    accumulatedTrackedKm = template.motorcycle.accumulatedTrackedKm,
                    manualAdjustmentOffsetKm = template.motorcycle.manualAdjustmentOffsetKm,
                    technicalSpecsJson = template.technicalSpecs?.let { json.encodeToString(it) } ?: "{}",
                    startDateIso = LocalDate.now().format(DateTimeFormatter.ISO_DATE),
                    type = template.motorcycle.type,
                    vehicleProfileType = template.motorcycle.vehicleProfileType,
                    tankCapacityLiters = template.motorcycle.tankCapacityLiters,
                    isActive = true
                )
                repository.insertMotorcycle(bikeEntity)
                repository.logActivity(
                    targetBikeId,
                    "SYSTEM",
                    "Template Bike Added",
                    "Added ${bikeEntity.displayName} from factory catalog"
                )
            }

            val standardTasks = if (template.motorcycle.vehicleProfileType.equals("CAR", ignoreCase = true)) {
                MotorcycleTemplateCatalog.buildStandardCarMaintenanceTasks(
                    template.technicalSpecs,
                    _appLanguage.value.code
                )
            } else {
                MotorcycleTemplateCatalog.buildStandardMaintenanceTasks(
                    template.technicalSpecs,
                    _appLanguage.value.code
                )
            }
            val taskEntities = toMaintenanceTaskEntities(standardTasks, targetBikeId, json)
            repository.insertMaintenanceTasks(taskEntities)
            repository.deduplicateMaintenanceTasksForBike(targetBikeId)
            DriveSyncScheduler.syncNow(getApplication())
        }
    }

    // --- Simulator & Demo Mode ---
    val isDemoMode: StateFlow<Boolean> = coordinator.isDemoMode
    val liveTelemetryState: StateFlow<LiveTelemetryState> = coordinator.liveTelemetryState

    fun startDemoMode() = coordinator.startDemoMode()

    fun stopDemoMode() = coordinator.stopDemoMode()

    fun pauseRide() {
        val intent = android.content.Intent(getApplication(), TelemetryForegroundService::class.java).apply {
            action = TelemetryForegroundService.ACTION_PAUSE_RIDE
        }
        try {
            getApplication<Application>().startService(intent)
        } catch (_: Exception) {}
    }

    fun resumeRide() {
        val intent = android.content.Intent(getApplication(), TelemetryForegroundService::class.java).apply {
            action = TelemetryForegroundService.ACTION_RESUME_RIDE
        }
        try {
            getApplication<Application>().startService(intent)
        } catch (_: Exception) {}
    }

    fun resetPeaks() {
        TelemetryForegroundService.resetPeaks()
        val intent = android.content.Intent(getApplication(), TelemetryForegroundService::class.java).apply {
            action = TelemetryForegroundService.ACTION_RESET_PEAKS
        }
        try {
            getApplication<Application>().startService(intent)
        } catch (_: Exception) {}
    }

    fun deleteRideSession(rideId: Long) {
        viewModelScope.launch {
            repository.deleteRideSession(rideId)
        }
    }

    fun updateRideSessionDetails(rideId: Long, name: String?, notes: String?) {
        viewModelScope.launch {
            repository.updateRideSessionDetails(rideId, name, notes)
        }
    }

    fun getCornerEventsForRide(rideId: Long) = repository.getCornerEventsForRide(rideId)
    fun getTelemetryTrackPointsForRide(rideId: Long) = repository.getTelemetryTrackPointsForRide(rideId)

    fun getMaintenanceTasks(motorcycleId: String) = repository.getMaintenanceTasksForMotorcycleFlow(motorcycleId)
    fun getServiceLogs(motorcycleId: String) = repository.getServiceLogsForMotorcycleFlow(motorcycleId)

    fun logQuickServiceByCategory(motorcycle: MotorcycleEntity, categoryKeyword: String, notes: String) {
        viewModelScope.launch {
            val tasks = repository.getMaintenanceTasksForMotorcycle(motorcycle.id)
            val matchedTask = tasks.firstOrNull {
                it.taskName.contains(categoryKeyword, ignoreCase = true) ||
                it.category.contains(categoryKeyword, ignoreCase = true)
            }

            val taskId = matchedTask?.taskId ?: when {
                categoryKeyword.contains("oil", ignoreCase = true) -> "STD_ENGINE_OIL"
                categoryKeyword.contains("chain", ignoreCase = true) -> "STD_CHAIN_LUBE"
                categoryKeyword.contains("brake", ignoreCase = true) -> "STD_BRAKE_FLUID"
                categoryKeyword.contains("tire", ignoreCase = true) -> "STD_TIRES_AXLES"
                categoryKeyword.contains("cool", ignoreCase = true) -> "STD_COOLANT"
                categoryKeyword.contains("valve", ignoreCase = true) -> "STD_VALVE_CLEARANCE"
                categoryKeyword.contains("spark", ignoreCase = true) -> "STD_SPARK_PLUGS"
                categoryKeyword.contains("air", ignoreCase = true) -> "STD_AIR_FILTER"
                else -> "GENERAL_SERVICE"
            }
            val logId = UUID.randomUUID().toString()
            val serviceLog = ServiceLogEntity(
                logId = logId,
                motorcycleId = motorcycle.id,
                taskId = taskId,
                serviceTitle = notes,
                performedAtIsoDate = LocalDate.now().format(DateTimeFormatter.ISO_DATE),
                odometerAtServiceKm = motorcycle.totalOdometerKm,
                servicedAtKm = motorcycle.totalOdometerKm,
                costEur = 0.0,
                performedBy = "Self",
                notes = notes
            )
            repository.insertServiceLog(serviceLog)
            lastLoggedServiceId = logId
            repository.logActivity(motorcycle.id, "SERVICE", "Quick Service", notes)
            DriveSyncScheduler.syncNow(getApplication())
        }
    }

    fun undoLastQuickService() {
        viewModelScope.launch {
            lastLoggedServiceId?.let { logId ->
                repository.deleteServiceLog(logId)
                lastLoggedServiceId = null
                DriveSyncScheduler.syncNow(getApplication())
            }
        }
    }

    // --- Settings, Offline Maps, Route Planning, Live Navigation, Offroad & Android Auto ---
    fun updateSettings(block: (TelemetryPreferences) -> Unit) {
        block(telemetryPrefs)
        telemetryPrefs.refreshFlow()
        _appLanguage.value = AppLang.fromCode(telemetryPrefs.appLanguageCode)
        val serviceState = TelemetryForegroundService.state.value
        if (serviceState.isRiding || serviceState.isMonitoringStandby) {
            val intent = Intent(getApplication(), TelemetryForegroundService::class.java).apply {
                action = TelemetryForegroundService.ACTION_SYNC_PREFS
            }
            try {
                getApplication<Application>().startService(intent)
            } catch (_: Exception) {
            }
        }
    }

    fun setAvoidBorderCrossings(enabled: Boolean) {
        updateSettings { it.avoidBorderCrossings = enabled }
    }

    fun addPreferredRoad(road: PreferredRoadSegment) {
        updateSettings { prefs ->
            val existing = prefs.preferredRoads().filterNot { prev ->
                prev.id == road.id ||
                    GeoUtils.distanceMeters(prev.midLat, prev.midLon, road.midLat, road.midLon) < 120.0
            }
            val updated = (listOf(road) + existing).take(50)
            prefs.setPreferredRoads(updated)
        }
    }

    fun togglePreferredRoad(roadId: String, enabled: Boolean) {
        updateSettings { prefs ->
            val updated = prefs.preferredRoads().map { road ->
                if (road.id == roadId) road.copy(enabled = enabled) else road
            }
            prefs.setPreferredRoads(updated)
        }
    }

    fun removePreferredRoad(roadId: String) {
        updateSettings { prefs ->
            val updated = prefs.preferredRoads().filterNot { it.id == roadId }
            prefs.setPreferredRoads(updated)
        }
    }

    fun clearPreferredRoads() {
        updateSettings { prefs ->
            prefs.setPreferredRoads(emptyList())
        }
    }

    fun saveLastKnownGps(lat: Double, lon: Double) = telemetryPrefs.saveLastKnownGps(lat, lon)

    fun reloadPassiveOverlays() = coordinator.reloadPassiveOverlays()

    fun togglePassiveOverlayVisibility(overlayId: String) = coordinator.togglePassiveOverlayVisibility(overlayId)

    fun savePlannedRoute(route: ComputedRoute, vehicleProfile: String, note: String = "") {
        viewModelScope.launch {
            val jsonCodec = Json { ignoreUnknownKeys = true; encodeDefaults = true }
            val entity = PlannedRouteEntity(
                routeId = route.routeId,
                name = route.name.ifBlank { "Route" },
                targetVehicleProfile = vehicleProfile,
                routingProfile = route.profileCode,
                waypointsJson = jsonCodec.encodeToString(route.waypoints),
                shapingPointsJson = jsonCodec.encodeToString(route.waypoints.filter { it.isShapingPoint }),
                legsJson = jsonCodec.encodeToString(route.legs),
                encodedPolyline = route.encodedPolyline,
                distanceMeters = route.distanceMeters,
                durationSeconds = route.durationSeconds,
                elevationGainMeters = route.elevationGainMeters,
                note = note,
                updatedAtEpochMs = System.currentTimeMillis(),
                isDeleted = false
            )
            repository.upsertPlannedRoute(entity)
            DriveSyncScheduler.syncNow(getApplication())
        }
    }

    fun deletePlannedRoute(routeId: String) {
        viewModelScope.launch {
            repository.softDeletePlannedRoute(routeId, System.currentTimeMillis())
            DriveSyncScheduler.syncNow(getApplication())
        }
    }

    fun updatePlannedRouteMeta(routeId: String, newName: String, newNote: String) {
        viewModelScope.launch {
            val existing = plannedRoutes.value.firstOrNull { it.routeId == routeId }
                ?: repository.getPlannedRouteById(routeId)
                ?: return@launch
            val updated = existing.copy(
                name = newName.trim().ifBlank { existing.name },
                note = newNote.trim(),
                updatedAtEpochMs = System.currentTimeMillis()
            )
            repository.upsertPlannedRoute(updated)
            DriveSyncScheduler.syncNow(getApplication())
        }
    }

    fun duplicatePlannedRoute(entity: PlannedRouteEntity, copySuffix: String = "Copy") {
        val copied = SavedRouteHelper.duplicateRouteCopy(entity, copySuffix = copySuffix)
        savePlannedRoute(
            route = copied,
            vehicleProfile = entity.targetVehicleProfile,
            note = entity.note
        )
    }

    fun saveWaypoint(name: String, lat: Double, lon: Double, category: String = "WAYPOINT", note: String = "") {
        viewModelScope.launch {
            repository.upsertSavedWaypoint(
                SavedWaypointEntity(
                    waypointId = UUID.randomUUID().toString(),
                    name = name.ifBlank { "Waypoint" },
                    latitude = lat,
                    longitude = lon,
                    category = category,
                    note = note,
                    updatedAtEpochMs = System.currentTimeMillis(),
                    isDeleted = false
                )
            )
            DriveSyncScheduler.syncNow(getApplication())
        }
    }

    fun saveHomeLocation(lat: Double, lon: Double, name: String = "Home", note: String = "") {
        viewModelScope.launch {
            repository.upsertSavedWaypoint(
                SavedWaypointEntity(
                    waypointId = HOME_WAYPOINT_ID,
                    name = name.ifBlank { "Home" },
                    latitude = lat,
                    longitude = lon,
                    category = "HOME",
                    note = note,
                    updatedAtEpochMs = System.currentTimeMillis(),
                    isDeleted = false
                )
            )
            DriveSyncScheduler.syncNow(getApplication())
        }
    }

    fun deleteSavedWaypoint(waypointId: String) {
        viewModelScope.launch {
            repository.softDeleteSavedWaypoint(waypointId)
            DriveSyncScheduler.syncNow(getApplication())
        }
    }

    fun triggerImmediateDriveSync() {
        DriveSyncScheduler.syncNow(getApplication())
    }

    fun cacheEnrichedRoutePois(routeId: String?, pois: List<PoiResultItem>) {
        viewModelScope.launch(Dispatchers.IO) {
            coordinator.setActiveRouteEnrichedPois(routeId, pois)
        }
    }

    fun startNavigation(route: ComputedRoute, enrichedPois: List<PoiResultItem> = emptyList()) {
        val bikeId = activeMotorcycle.value?.id.orEmpty()
        viewModelScope.launch {
            navigationController.startNavigation(route, bikeId)
        }
        viewModelScope.launch(Dispatchers.IO) {
            val merged = (enrichedPois + RouteEnrichmentEngine.loadCachedCorridorPois(route, osmFreeSearchClient).map { it.toMapPoiResultItem() })
                .filter { it.canPlotOnOsmMap }
                .distinctBy { it.id }
                .take(40)
            coordinator.setActiveRouteEnrichedPois(route.routeId, merged)
        }
    }

    fun stopNavigation() {
        viewModelScope.launch {
            navigationController.stopNavigation(stopTelemetryRecording = true)
        }
        viewModelScope.launch(Dispatchers.IO) {
            coordinator.clearActiveRouteEnrichedPois()
        }
    }

    fun setControllerContext(ctx: ControllerContext) {
        _activeControllerContext.value = ctx
    }

    fun dispatchHardwareKeyEvent(keyCode: Int, action: Int, repeatCount: Int, eventTimeMs: Long): Boolean {
        val evt = keyEventMapper.handleKeyEvent(
            keyCode = keyCode,
            action = action,
            repeatCount = repeatCount,
            eventTimeMs = eventTimeMs,
            activeContext = _activeControllerContext.value
        ) ?: return false

        when (evt.action) {
            ControllerAction.RAIN_LOCK_TOGGLE -> navigationController.toggleRainLock()
            ControllerAction.TRIP1_RESET -> navigationController.resetTrip1()
            ControllerAction.TRIP2_PLUS -> navigationController.adjustTrip2(0.1)
            ControllerAction.TRIP2_MINUS -> navigationController.adjustTrip2(-0.1)
            else -> {}
        }
        _controllerEvents.tryEmit(evt)
        return true
    }

    fun dismissCrashAlert() {
        val intent = Intent(getApplication(), TelemetryForegroundService::class.java).apply {
            action = TelemetryForegroundService.ACTION_DISMISS_CRASH
        }
        try {
            getApplication<Application>().startService(intent)
        } catch (_: Exception) {
        }
    }

    fun sendCrashSosSms(lat: Double, lon: Double) {
        val phone = telemetryPrefs.sosContactNumber.trim()
        if (phone.isBlank()) {
            dismissCrashAlert()
            return
        }
        val app = getApplication<Application>()
        val msg = "SOS KurveCounter! Crash detected at https://maps.google.com/?q=$lat,$lon"
        val hasSms = ContextCompat.checkSelfPermission(app, Manifest.permission.SEND_SMS) ==
            PackageManager.PERMISSION_GRANTED
        if (hasSms) {
            try {
                val smsManager: SmsManager? = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                    app.getSystemService(SmsManager::class.java)
                } else {
                    @Suppress("DEPRECATION")
                    SmsManager.getDefault()
                }
                if (smsManager != null) {
                    smsManager.sendTextMessage(phone, null, msg, null, null)
                    dismissCrashAlert()
                    return
                }
            } catch (_: Exception) {
            }
        }
        try {
            val intent = Intent(Intent.ACTION_SENDTO, Uri.parse("smsto:$phone")).apply {
                putExtra("sms_body", msg)
                flags = Intent.FLAG_ACTIVITY_NEW_TASK
            }
            app.startActivity(intent)
        } catch (_: Exception) {
        }
        dismissCrashAlert()
    }

    companion object {
        const val HOME_WAYPOINT_ID = "kurve_home_waypoint"
    }
}
