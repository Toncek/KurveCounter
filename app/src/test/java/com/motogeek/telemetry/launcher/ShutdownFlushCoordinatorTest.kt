package com.motogeek.telemetry.launcher

import android.content.Context
import android.content.ContextWrapper
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import java.io.File
import java.nio.file.Files
import java.util.concurrent.atomic.AtomicInteger

class ShutdownFlushCoordinatorTest {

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
        ShutdownFlushCoordinator.resetForTest()
        MotoKeyAccessibilityService.lastForegroundPackage = ""
        MotoKeyAccessibilityService.lastForegroundTimestampMs = 0L
        tempDir = Files.createTempDirectory("shutdown_flush_test").toFile()
        context = FakeContext(tempDir)
    }

    @After
    fun tearDown() {
        FastResumeStateStore.resetForTest()
        ShutdownFlushCoordinator.resetForTest()
        MotoKeyAccessibilityService.lastForegroundPackage = ""
        MotoKeyAccessibilityService.lastForegroundTimestampMs = 0L
        tempDir.deleteRecursively()
    }

    @Test
    fun simultaneousUrgentFlushesExecuteOnceUnderMutexAndDebounceWithin500Ms() = runBlocking {
        val flushInvocations = AtomicInteger(0)
        val startWall = System.currentTimeMillis()
        MotoKeyAccessibilityService.lastForegroundPackage = "com.google.android.apps.maps"
        MotoKeyAccessibilityService.lastForegroundTimestampMs = startWall

        val results = (1..6).map {
            async {
                ShutdownFlushCoordinator.executeUrgentFlush(
                    context = context,
                    onFlushDatabaseAndGpx = {
                        flushInvocations.incrementAndGet()
                        delay(20L)
                        RideRecordingSnapshot(
                            activeRideId = 101L,
                            motorcycleId = "vstrom-650",
                            isRecording = true,
                            distanceKm = 32.5
                        )
                    },
                    onBeforeFinalize = {
                        MediaResumeSnapshot(
                            lastPackage = "com.spotify.music",
                            wasPlaying = true
                        )
                    }
                )
            }
        }.awaitAll()

        val totalWallElapsed = System.currentTimeMillis() - startWall
        assertEquals(1, flushInvocations.get())
        assertTrue("Expected total flush wall time < 500ms, was ${totalWallElapsed}ms", totalWallElapsed < 500L)
        assertEquals(1, results.count { it > 0L })
        assertEquals(5, results.count { it == 0L })
        assertTrue(ShutdownFlushCoordinator.lastFlushDurationMs < 500L)

        FastResumeStateStore.resetForTest()
        val persisted = FastResumeStateStore.getSnapshotSync(context)
        assertTrue(persisted.cleanShutdown)
        assertTrue(persisted.rideRecording.isRecording)
        assertTrue(persisted.rideRecording.pausedForAcc)
        assertEquals(101L, persisted.rideRecording.activeRideId)
        assertEquals("com.spotify.music", persisted.media.lastPackage)
        assertTrue(persisted.media.wasPlaying)
        assertEquals(ActiveUiSurface.GOOGLE_MAPS, persisted.activeUiSurface)
        assertEquals(ActiveNavEngine.GOOGLE_MAPS, persisted.activeNavEngine)
    }
}
