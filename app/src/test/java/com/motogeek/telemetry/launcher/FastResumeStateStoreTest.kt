package com.motogeek.telemetry.launcher

import android.content.Context
import android.content.ContextWrapper
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import java.io.File
import java.nio.file.Files

class FastResumeStateStoreTest {

    private class FakeContext(private val rootDir: File) : ContextWrapper(null) {
        override fun getApplicationContext(): Context = this
        override fun getFilesDir(): File = rootDir
        override fun getCacheDir(): File = rootDir
    }

    private lateinit var tempDir: File
    private lateinit var context: FakeContext

    @Before
    fun setUp() {
        FastResumeStateStore.resetForTest()
        tempDir = Files.createTempDirectory("fast_resume_store_test").toFile()
        context = FakeContext(tempDir)
    }

    @After
    fun tearDown() {
        FastResumeStateStore.resetForTest()
        tempDir.deleteRecursively()
    }

    @Test
    fun jsonRoundTripPreservesAllSnapshotFields() {
        val original = FastResumeSnapshot(
            schemaVersion = 1,
            savedWallMs = 1_766_000_000_000L,
            cleanShutdown = true,
            activeNavEngine = ActiveNavEngine.KURVE_BROUTER,
            activeUiSurface = ActiveUiSurface.FULL_MAP,
            lastLat = 48.1486,
            lastLon = 17.1077,
            lastZoom = 15.5f,
            lastBearing = 142.5,
            mapExpanded = true,
            kurveNav = KurveNavSnapshot(
                destLat = 49.0123,
                destLon = 19.4567,
                destLabel = "Tatra Pass",
                waypoints = listOf(
                    CompactLatLon(48.1486, 17.1077),
                    CompactLatLon(49.0123, 19.4567)
                ),
                brouterProfile = "MOTO_TWISTY",
                cachedPolyline = listOf(
                    CompactLatLon(48.1486, 17.1077),
                    CompactLatLon(48.5500, 18.2500),
                    CompactLatLon(49.0123, 19.4567)
                ),
                lastRouteProgressIndex = 42,
                savedAtMs = 1_766_000_000_000L
            ),
            googleMapsNav = GoogleMapsNavSnapshot(
                destLat = 49.0123,
                destLon = 19.4567,
                destQuery = "Tatra Pass",
                travelMode = "l",
                lastObservedMs = 1_765_999_000_000L
            ),
            rideRecording = RideRecordingSnapshot(
                activeRideId = 77L,
                motorcycleId = "vstrom-650",
                activeGpxPath = "/data/user/0/com.motogeek.telemetry/files/gpx/ride_77.gpx",
                isRecording = true,
                pausedForAcc = true,
                lastTrackPointMs = 1_765_999_995_000L,
                startTimeMs = 1_765_990_000_000L,
                distanceKm = 84.3,
                maxSpeedKmh = 128.4,
                maxLeanLeftDeg = 37.2,
                maxLeanRightDeg = 39.8,
                maxLateralG = 0.78,
                maxBrakingG = 0.65,
                maxAccelG = 0.52,
                elevationGainMeters = 1240.0,
                timePausedMs = 120_000L
            ),
            media = MediaResumeSnapshot(
                lastPackage = "com.spotify.music",
                wasPlaying = true
            )
        )

        FastResumeStateStore.saveSync(context, original)
        FastResumeStateStore.resetForTest()

        val restored = FastResumeStateStore.getSnapshotSync(context)
        assertEquals(original, restored)
    }

    @Test
    fun corruptOrTruncatedJsonFallsBackToSafeDefault() {
        val snapshotFile = File(tempDir, "fast_resume_snapshot.json")
        snapshotFile.writeText("""{"schemaVersion":1,"activeNavEngine":"KURVE_BROUTER","kurveNav":{"destLat":48.1""", Charsets.UTF_8)

        FastResumeStateStore.resetForTest()
        val restored = FastResumeStateStore.getSnapshotSync(context)

        assertEquals(FastResumeSnapshot(), restored)
        assertEquals(ActiveNavEngine.NONE, restored.activeNavEngine)
        assertFalse(restored.rideRecording.isRecording)
        assertFalse(restored.cleanShutdown)
    }

    @Test
    fun downsampled500PointPolylineStaysUnder8192Bytes() {
        val polyline500 = (0 until 500).map { i ->
            CompactLatLon(
                lat = 48.100000 + (i * 0.001234),
                lon = 17.100000 + (i * 0.001567)
            )
        }
        val snapshot = FastResumeSnapshot(
            savedWallMs = 1_766_000_000_000L,
            cleanShutdown = true,
            activeNavEngine = ActiveNavEngine.KURVE_BROUTER,
            activeUiSurface = ActiveUiSurface.COCKPIT,
            lastLat = 48.5,
            lastLon = 17.5,
            kurveNav = KurveNavSnapshot(
                destLat = polyline500.last().lat,
                destLon = polyline500.last().lon,
                destLabel = "Alpine Twisties 500pt Route",
                waypoints = listOf(polyline500.first(), polyline500[250], polyline500.last()),
                brouterProfile = "MOTO_TWISTY",
                cachedPolyline = polyline500,
                lastRouteProgressIndex = 123,
                savedAtMs = 1_766_000_000_000L
            ),
            rideRecording = RideRecordingSnapshot(
                activeRideId = 99L,
                motorcycleId = "bike-1",
                isRecording = true,
                pausedForAcc = true,
                distanceKm = 45.2
            )
        )

        FastResumeStateStore.saveSync(context, snapshot)
        FastResumeStateStore.resetForTest()
        val persisted = FastResumeStateStore.getSnapshotSync(context)

        assertNotNull(persisted.kurveNav)
        assertEquals(FastResumeStateStore.MAX_POLYLINE_POINTS, persisted.kurveNav!!.cachedPolyline.size)
        assertEquals(polyline500.first(), persisted.kurveNav!!.cachedPolyline.first())
        assertEquals(polyline500.last(), persisted.kurveNav!!.cachedPolyline.last())

        val snapshotFile = File(tempDir, "fast_resume_snapshot.json")
        assertTrue(snapshotFile.exists())
        assertTrue("Expected < 8192 bytes on disk, got ${snapshotFile.length()}", snapshotFile.length() < 8192L)

        val encodedBytes = Json { encodeDefaults = true }.encodeToString(persisted).toByteArray(Charsets.UTF_8)
        assertTrue("Expected < 8192 encoded bytes, got ${encodedBytes.size}", encodedBytes.size < 8192)
    }
}
