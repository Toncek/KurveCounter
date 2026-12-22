package com.motogeek.telemetry.launcher

import android.content.Context
import android.content.ContextWrapper
import android.content.SharedPreferences
import com.motogeek.telemetry.data.local.RideSessionEntity
import com.motogeek.telemetry.data.local.TelemetryTrackPointEntity
import com.motogeek.telemetry.domain.telemetry.GpxTelemetryCodec
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import java.io.File
import java.nio.file.Files

class BootResumeOrchestratorTest {

    private class InMemorySharedPreferences : SharedPreferences {
        private val map = linkedMapOf<String, Any?>()

        override fun getAll(): MutableMap<String, *> = map.toMutableMap()
        override fun getString(key: String?, defValue: String?): String? =
            (map[key] as? String) ?: defValue

        @Suppress("UNCHECKED_CAST")
        override fun getStringSet(key: String?, defValues: MutableSet<String>?): MutableSet<String>? =
            (map[key] as? MutableSet<String>) ?: defValues

        override fun getInt(key: String?, defValue: Int): Int = (map[key] as? Int) ?: defValue
        override fun getLong(key: String?, defValue: Long): Long = (map[key] as? Long) ?: defValue
        override fun getFloat(key: String?, defValue: Float): Float = (map[key] as? Float) ?: defValue
        override fun getBoolean(key: String?, defValue: Boolean): Boolean = (map[key] as? Boolean) ?: defValue
        override fun contains(key: String?): Boolean = map.containsKey(key)
        override fun edit(): SharedPreferences.Editor = EditorImpl()
        override fun registerOnSharedPreferenceChangeListener(listener: SharedPreferences.OnSharedPreferenceChangeListener?) {}
        override fun unregisterOnSharedPreferenceChangeListener(listener: SharedPreferences.OnSharedPreferenceChangeListener?) {}

        private inner class EditorImpl : SharedPreferences.Editor {
            private val pending = linkedMapOf<String, Any?>()
            private var clearAll = false

            override fun putString(key: String?, value: String?): SharedPreferences.Editor = apply {
                if (key != null) pending[key] = value
            }

            override fun putStringSet(key: String?, values: MutableSet<String>?): SharedPreferences.Editor = apply {
                if (key != null) pending[key] = values
            }

            override fun putInt(key: String?, value: Int): SharedPreferences.Editor = apply {
                if (key != null) pending[key] = value
            }

            override fun putLong(key: String?, value: Long): SharedPreferences.Editor = apply {
                if (key != null) pending[key] = value
            }

            override fun putFloat(key: String?, value: Float): SharedPreferences.Editor = apply {
                if (key != null) pending[key] = value
            }

            override fun putBoolean(key: String?, value: Boolean): SharedPreferences.Editor = apply {
                if (key != null) pending[key] = value
            }

            override fun remove(key: String?): SharedPreferences.Editor = apply {
                if (key != null) pending[key] = REMOVE_SENTINEL
            }

            override fun clear(): SharedPreferences.Editor = apply { clearAll = true }

            override fun commit(): Boolean {
                apply()
                return true
            }

            override fun apply() {
                if (clearAll) map.clear()
                pending.forEach { (k, v) ->
                    if (v === REMOVE_SENTINEL) map.remove(k) else map[k] = v
                }
            }
        }

        private companion object {
            val REMOVE_SENTINEL = Any()
        }
    }

    private class FakeContext(private val rootDir: File) : ContextWrapper(null) {
        private val prefsByName = mutableMapOf<String, InMemorySharedPreferences>()

        override fun getApplicationContext(): Context = this
        override fun getFilesDir(): File = rootDir
        override fun getSharedPreferences(name: String?, mode: Int): SharedPreferences =
            prefsByName.getOrPut(name ?: "default") { InMemorySharedPreferences() }
    }

    private lateinit var tempDir: File
    private lateinit var context: FakeContext

    @Before
    fun setUp() {
        FastResumeStateStore.resetForTest()
        tempDir = Files.createTempDirectory("boot_resume_test").toFile()
        context = FakeContext(tempDir)
    }

    @After
    fun tearDown() {
        FastResumeStateStore.resetForTest()
        tempDir.deleteRecursively()
    }

    @Test
    fun rideStitchWithin120MinVsFinalizeBeyond120Min() {
        val savedAt = 1_766_000_000_000L
        val snapshot = FastResumeSnapshot(
            savedWallMs = savedAt,
            rideRecording = RideRecordingSnapshot(
                activeRideId = 42L,
                isRecording = true
            ),
            media = MediaResumeSnapshot(lastPackage = "com.spotify.music", wasPlaying = true)
        )

        val withinWindow = BootResumeOrchestrator.decideBootResume(
            snapshot = snapshot,
            nowMs = savedAt + 119L * 60_000L,
            autoStitchWindowMin = 120
        )
        assertEquals(BootRideAction.STITCH_EXISTING, withinWindow.rideAction)
        assertEquals(42L, withinWindow.stitchRideId)
        assertNull(withinWindow.finalizeRideId)
        assertTrue(withinWindow.shouldResumeMedia)

        val expiredWindow = BootResumeOrchestrator.decideBootResume(
            snapshot = snapshot,
            nowMs = savedAt + 121L * 60_000L,
            autoStitchWindowMin = 120
        )
        assertEquals(BootRideAction.FINALIZE_AND_STANDBY, expiredWindow.rideAction)
        assertEquals(0L, expiredWindow.stitchRideId)
        assertEquals(42L, expiredWindow.finalizeRideId)

        val noRide = BootResumeOrchestrator.decideBootResume(
            snapshot = FastResumeSnapshot(savedWallMs = savedAt),
            nowMs = savedAt + 60_000L
        )
        assertEquals(BootRideAction.STANDBY_AUTO_START, noRide.rideAction)
    }

    @Test
    fun kurveBrouterResumesWithin12hWhenOver150mAndSkipsWhenArrivedOrExpired() {
        val savedAt = 1_766_000_000_000L
        val destLat = 48.1486
        val destLon = 17.1077
        val snapshot = FastResumeSnapshot(
            savedWallMs = savedAt,
            activeNavEngine = ActiveNavEngine.KURVE_BROUTER,
            kurveNav = KurveNavSnapshot(
                destLat = destLat,
                destLon = destLon,
                destLabel = "Bratislava",
                savedAtMs = savedAt
            )
        )

        // ~1.1 km away, 2 hours old -> RESUME_KURVE_BROUTER
        val resumeDecision = BootResumeOrchestrator.decideBootResume(
            snapshot = snapshot,
            nowMs = savedAt + 2L * 3_600_000L,
            currentLat = destLat + 0.01,
            currentLon = destLon
        )
        assertEquals(BootNavAction.RESUME_KURVE_BROUTER, resumeDecision.navAction)
        assertEquals("Bratislava", resumeDecision.kurveNav?.destLabel)

        // ~11 meters away (< 150m) -> arrived -> NONE
        val arrivedDecision = BootResumeOrchestrator.decideBootResume(
            snapshot = snapshot,
            nowMs = savedAt + 10L * 60_000L,
            currentLat = destLat + 0.0001,
            currentLon = destLon
        )
        assertEquals(BootNavAction.NONE, arrivedDecision.navAction)

        // Missing coordinates assumes > 150m -> RESUME_KURVE_BROUTER
        val missingCoordsDecision = BootResumeOrchestrator.decideBootResume(
            snapshot = snapshot,
            nowMs = savedAt + 11L * 3_600_000L,
            currentLat = null,
            currentLon = null
        )
        assertEquals(BootNavAction.RESUME_KURVE_BROUTER, missingCoordsDecision.navAction)

        // > 12h old -> NONE
        val expiredDecision = BootResumeOrchestrator.decideBootResume(
            snapshot = snapshot,
            nowMs = savedAt + 12L * 3_600_000L + 1L,
            currentLat = destLat + 0.02,
            currentLon = destLon
        )
        assertEquals(BootNavAction.NONE, expiredDecision.navAction)
    }

    @Test
    fun googleMapsNavigationUriBuilderHandlesCoordsQueryAndTravelModes() {
        assertEquals(
            "google.navigation:q=48.1486,17.1077&mode=l",
            GoogleMapsNavLauncher.buildNavigationUriString(48.1486, 17.1077, "Ignored", "l")
        )
        assertEquals(
            "google.navigation:q=48.1486,17.1077&mode=d",
            GoogleMapsNavLauncher.buildNavigationUriString(48.1486, 17.1077, null, "d")
        )
        assertEquals(
            "google.navigation:q=Grossglockner%20Pass&mode=l",
            GoogleMapsNavLauncher.buildNavigationUriString(null, null, "Grossglockner Pass", "l")
        )
        assertEquals(
            "google.navigation:q=Grossglockner%20Pass&mode=d",
            GoogleMapsNavLauncher.buildNavigationUriString(Double.NaN, 17.1, "  Grossglockner Pass  ", "D")
        )
        assertEquals(
            "google.navigation:q=48.1486,17.1077&mode=l",
            GoogleMapsNavLauncher.buildNavigationUriString(48.1486, 17.1077, "", "invalid")
        )
        assertNull(
            GoogleMapsNavLauncher.buildNavigationUriString(null, null, "   ", "l")
        )
    }

    @Test
    fun crashLoopGuardBlocksGoogleMapsPromptAfterTwoAttemptsIn45Seconds() {
        val baseTime = 1_766_000_000_000L
        val snapshot = FastResumeSnapshot(
            savedWallMs = baseTime,
            activeNavEngine = ActiveNavEngine.GOOGLE_MAPS,
            googleMapsNav = GoogleMapsNavSnapshot(
                destQuery = "Stelvio Pass",
                travelMode = "l",
                lastObservedMs = baseTime
            )
        )

        FastResumeStateStore.recordAutoResumeAttempt(context, baseTime + 5_000L)
        assertFalse(FastResumeStateStore.isCrashLoopBlocked(context, baseTime + 10_000L))

        val allowed = BootResumeOrchestrator.decideBootResume(
            snapshot = snapshot,
            nowMs = baseTime + 10_000L,
            crashLoopBlocked = FastResumeStateStore.isCrashLoopBlocked(context, baseTime + 10_000L)
        )
        assertEquals(BootNavAction.PROMPT_RESUME_GOOGLE_MAPS, allowed.navAction)

        FastResumeStateStore.recordAutoResumeAttempt(context, baseTime + 20_000L)
        assertTrue(FastResumeStateStore.isCrashLoopBlocked(context, baseTime + 30_000L))

        val blocked = BootResumeOrchestrator.decideBootResume(
            snapshot = snapshot,
            nowMs = baseTime + 30_000L,
            crashLoopBlocked = FastResumeStateStore.isCrashLoopBlocked(context, baseTime + 30_000L)
        )
        assertEquals(BootNavAction.NONE, blocked.navAction)

        // After 45s window passes, guard unblocks
        assertFalse(FastResumeStateStore.isCrashLoopBlocked(context, baseTime + 70_000L))
    }

    @Test
    fun gpxEncoderSplitsTrksegWhenGapExceeds60Seconds() {
        val t0 = 1_766_000_000_000L
        val ride = RideSessionEntity(
            rideId = 15L,
            motorcycleId = "vstrom",
            startTimeEpochMs = t0,
            endTimeEpochMs = t0 + 90_000L,
            distanceKm = 1.5,
            avgSpeedKmh = 60.0,
            maxSpeedKmh = 80.0,
            maxLeanLeftDeg = 20.0,
            maxLeanRightDeg = 22.0,
            maxLateralG = 0.4,
            maxBrakingG = 0.3,
            maxAccelG = 0.3,
            totalCornersCount = 0,
            leftCornersCount = 0,
            rightCornersCount = 0,
            maxTurnInRateDegPerSec = 0.0,
            trailBrakingScorePct = 0.0,
            avgCornerScore = 0.0,
            elevationGainMeters = 10.0,
            ridingStyleBadge = "TOURER",
            name = "Stitched Day Ride"
        )
        val points = listOf(
            TelemetryTrackPointEntity(1L, 15L, t0, 48.100, 17.100, 60.0, 0.0, 0.0, 0.0, 200.0),
            TelemetryTrackPointEntity(2L, 15L, t0 + 10_000L, 48.102, 17.102, 65.0, 5.0, 0.1, 0.1, 202.0),
            // 70s ACC stop gap (> 60_000L)
            TelemetryTrackPointEntity(3L, 15L, t0 + 80_000L, 48.120, 17.120, 55.0, -4.0, 0.0, -0.1, 205.0),
            TelemetryTrackPointEntity(4L, 15L, t0 + 90_000L, 48.122, 17.122, 70.0, 0.0, 0.1, 0.0, 206.0)
        )

        val gpx = GpxTelemetryCodec.encodeRideToGpx(ride, points)
        assertTrue(gpx.contains("    </trkseg>\n    <trkseg>\n"))
        assertEquals(2, Regex("<trkseg>").findAll(gpx).count())
        assertEquals(2, Regex("</trkseg>").findAll(gpx).count())
        assertEquals(1, Regex("<trk>").findAll(gpx).count())

        val parsed = GpxTelemetryCodec.parseGpxToRide(gpx, "vstrom")
        assertEquals(4, parsed.trackPoints.size)
    }
}
