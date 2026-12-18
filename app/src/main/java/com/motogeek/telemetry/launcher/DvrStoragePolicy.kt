package com.motogeek.telemetry.launcher

import java.io.File
import java.util.Locale

enum class SdHealthLevel {
    OK,
    LOW,
    CRITICAL
}

data class DvrClipMeta(
    val name: String,
    val sizeBytes: Long,
    val lastModifiedMs: Long
)

data class DvrLockVideoSummary(
    val count: Int = 0,
    val totalGb: Float = 0f
)

/**
 * Pure storage retention, SD health, and offload eligibility rules for DVR clip management.
 */
object DvrStoragePolicy {
    const val MIN_CLIP_AGE_MS = 240_000L
    const val DEFAULT_LOCK_VIDEO_QUOTA_BYTES = 8L * 1024L * 1024L * 1024L

    private const val CRITICAL_FREE_GB = 2.0f
    private const val LOW_FREE_GB = 4.0f
    private const val BYTES_PER_GB = 1024f * 1024f * 1024f
    private const val MEGABITS_PER_GIB = (BYTES_PER_GB * 8f) / 1_000_000f

    private val tempExtensions = listOf(
        ".tmp",
        ".part",
        ".partial",
        ".writing",
        ".lock",
        ".lck",
        ".pre",
        ".buf"
    )

    fun isActiveOrPreBufferFile(name: String): Boolean {
        val trimmed = name.trim()
        if (trimmed.isEmpty()) return true
        val lower = trimmed.lowercase(Locale.ROOT)
        if (lower.startsWith(".")) return true
        if (lower.startsWith("pre_") || lower.startsWith("pre-") || lower.startsWith("prebuf") || lower.startsWith("tmp")) {
            return true
        }
        if (lower.contains("prebuffer") || lower.contains("pre_buffer") || lower.contains("pre-buffer")) {
            return true
        }
        if (lower.contains(".tmp") || lower.contains("_tmp")) {
            return true
        }
        return tempExtensions.any { lower.endsWith(it) }
    }

    fun filterEligibleOffloadClips(clips: List<DvrClipMeta>, nowMs: Long): List<DvrClipMeta> {
        return clips
            .filter { clip ->
                !isActiveOrPreBufferFile(clip.name) &&
                    clip.sizeBytes > 0L &&
                    clip.lastModifiedMs > 0L &&
                    (nowMs - clip.lastModifiedMs) >= MIN_CLIP_AGE_MS
            }
            .sortedBy { it.lastModifiedMs }
    }

    /**
     * Returns the oldest eligible clips whose removal brings total LockVideo size <= [quotaBytes].
     */
    fun selectClipsOverQuota(
        clips: List<DvrClipCandidate>,
        quotaBytes: Long = DEFAULT_LOCK_VIDEO_QUOTA_BYTES,
        nowMs: Long
    ): List<DvrClipCandidate> {
        if (quotaBytes < 0L || clips.isEmpty()) return emptyList()
        var remainingBytes = clips.sumOf { it.sizeBytes.coerceAtLeast(0L) }
        if (remainingBytes <= quotaBytes) return emptyList()

        val selected = mutableListOf<DvrClipCandidate>()
        for (clip in filterEligibleOffloadClips(clips, nowMs)) {
            selected += clip
            remainingBytes -= clip.sizeBytes
            if (remainingBytes <= quotaBytes) break
        }
        return selected
    }

    fun classifySdHealth(freeGb: Float?): SdHealthLevel {
        if (freeGb == null || !freeGb.isFinite()) return SdHealthLevel.OK
        return when {
            freeGb < CRITICAL_FREE_GB -> SdHealthLevel.CRITICAL
            freeGb < LOW_FREE_GB -> SdHealthLevel.LOW
            else -> SdHealthLevel.OK
        }
    }

    fun estimateLoopRetentionHours(
        freeGb: Float,
        bitrateMbpsPerCam: Float = 8f,
        activeCameras: Int = 2
    ): Float {
        if (!freeGb.isFinite() || freeGb <= 0f) return 0f
        if (!bitrateMbpsPerCam.isFinite() || bitrateMbpsPerCam <= 0f) return 0f
        if (activeCameras <= 0) return 0f
        val totalMbps = bitrateMbpsPerCam * activeCameras
        val totalMb = freeGb * MEGABITS_PER_GIB
        val seconds = totalMb / totalMbps
        val hours = seconds / 3600f
        return if (hours.isFinite() && hours > 0f) hours else 0f
    }
}

/**
 * Inspects OEM DVR locked-video directories on external SD storage.
 */
object DvrStorageInspector {
    private val lockFolderNames = setOf("lockvideo", "lock_video", "lock-video", "lock")
    private val parentContainerNames = setOf("dcim", "dvr", "record", "video")
    private const val BYTES_PER_GB = 1024f * 1024f * 1024f

    fun scanLockVideoFolder(sdRoot: File?): DvrLockVideoSummary {
        if (sdRoot == null || !sdRoot.exists() || !sdRoot.isDirectory) {
            return DvrLockVideoSummary()
        }

        val lockDirs = linkedSetOf<File>()
        val topChildren = sdRoot.listFiles().orEmpty()
        for (child in topChildren) {
            if (!child.isDirectory) continue
            val lower = child.name.lowercase(Locale.ROOT)
            if (lower in lockFolderNames) {
                lockDirs += child
            } else if (lower in parentContainerNames) {
                child.listFiles().orEmpty()
                    .filter { it.isDirectory && it.name.lowercase(Locale.ROOT) in lockFolderNames }
                    .forEach { lockDirs += it }
            }
        }

        if (lockDirs.isEmpty()) return DvrLockVideoSummary()

        var count = 0
        var totalBytes = 0L
        for (dir in lockDirs) {
            val files = dir.walkTopDown()
                .filter { it.isFile && !it.name.startsWith(".") }
            for (file in files) {
                count++
                totalBytes += file.length().coerceAtLeast(0L)
            }
        }

        return DvrLockVideoSummary(
            count = count,
            totalGb = totalBytes / BYTES_PER_GB
        )
    }
}
