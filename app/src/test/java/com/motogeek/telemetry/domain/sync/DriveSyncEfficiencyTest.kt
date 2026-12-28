package com.motogeek.telemetry.domain.sync

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class DriveSyncEfficiencyTest {
    @Test
    fun skipsDownloadWhenMd5MatchesAndCacheExists() {
        assertFalse(
            DriveSyncManager.shouldDownloadRemoteFile(
                remoteMd5 = "abc123",
                cachedMd5 = "abc123",
                cacheExists = true
            )
        )
    }

    @Test
    fun downloadsWhenMd5Mismatches() {
        assertTrue(
            DriveSyncManager.shouldDownloadRemoteFile(
                remoteMd5 = "abc123",
                cachedMd5 = "def456",
                cacheExists = true
            )
        )
        assertTrue(
            DriveSyncManager.shouldDownloadRemoteFile(
                remoteMd5 = "abc123",
                cachedMd5 = null,
                cacheExists = true
            )
        )
    }

    @Test
    fun downloadsWhenCacheFileMissing() {
        assertTrue(
            DriveSyncManager.shouldDownloadRemoteFile(
                remoteMd5 = "abc123",
                cachedMd5 = "abc123",
                cacheExists = false
            )
        )
    }

    @Test
    fun downloadsWhenRemoteMd5IsNullOrBlank() {
        assertTrue(
            DriveSyncManager.shouldDownloadRemoteFile(
                remoteMd5 = null,
                cachedMd5 = "abc123",
                cacheExists = true
            )
        )
        assertTrue(
            DriveSyncManager.shouldDownloadRemoteFile(
                remoteMd5 = "",
                cachedMd5 = "",
                cacheExists = true
            )
        )
        assertTrue(
            DriveSyncManager.shouldDownloadRemoteFile(
                remoteMd5 = "   ",
                cachedMd5 = "   ",
                cacheExists = true
            )
        )
    }

    @Test
    fun resolveEffectiveSyncMode_returnsFullWifiOnlyOnWifiWhenRequested() {
        assertEquals(
            SyncMode.FULL_WIFI,
            RideTelemetryArchiveSync.resolveEffectiveSyncMode(
                requested = SyncMode.FULL_WIFI,
                isOnWifi = true
            )
        )
        assertEquals(
            SyncMode.QUICK,
            RideTelemetryArchiveSync.resolveEffectiveSyncMode(
                requested = SyncMode.FULL_WIFI,
                isOnWifi = false
            )
        )
        assertEquals(
            SyncMode.QUICK,
            RideTelemetryArchiveSync.resolveEffectiveSyncMode(
                requested = SyncMode.QUICK,
                isOnWifi = true
            )
        )
        assertEquals(
            SyncMode.QUICK,
            RideTelemetryArchiveSync.resolveEffectiveSyncMode(
                requested = SyncMode.QUICK,
                isOnWifi = false
            )
        )
    }
}
