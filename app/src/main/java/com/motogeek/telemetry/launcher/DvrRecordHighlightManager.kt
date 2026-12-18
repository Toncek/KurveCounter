package com.motogeek.telemetry.launcher

import android.content.Context
import android.util.Log
import com.motogeek.telemetry.BuildConfig
import com.motogeek.telemetry.domain.dsp.LeanAngleFilterPolicy
import com.motogeek.telemetry.service.TelemetryPreferences
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import java.io.File
import java.text.SimpleDateFormat
import java.util.Locale
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.roundToInt

enum class RecordHighlightType {
    TOP_SPEED,
    LEAN_LEFT,
    LEAN_RIGHT
}

@Serializable
data class PendingRecordTag(
    val triggeredAtMs: Long,
    val type: RecordHighlightType,
    val reasonToken: String,
    val displayLabel: String,
    val matchedAtMs: Long? = null
)

/**
 * Pure policy, filename tagging, badge parsing, and clip-window matching for PR DVR highlights.
 */
object DvrRecordHighlightPolicy {
    const val MIN_TOP_SPEED_RECORD_KMH = 90.0
    const val TOP_SPEED_MARGIN_KMH = 5.0
    const val MIN_LEAN_RECORD_DEG = 28.0
    const val LEAN_MARGIN_DEG = 2.0
    const val SPEED_SUSTAIN_MS = 1_500L
    const val PER_TYPE_COOLDOWN_MS = 60_000L
    const val MIN_FINALIZED_FILE_IDLE_MS = 15_000L
    const val MAX_FILENAME_LENGTH = 96
    const val TAG_RETENTION_AFTER_MATCH_MS = 4 * 60_000L
    const val STALE_TAG_MAX_AGE_MS = 24 * 60 * 60_000L

    private val LEADING_TIMESTAMP_REGEX = Regex("^(\\d{14})(?:$|_.*|\\..*)")
    private val KNOWN_TAG_TOKEN_REGEX = Regex("(TOP_SPEED_\\d+kmh|LEAN_\\d+[LR])")
    private val SPEED_TOKEN_REGEX = Regex("^TOP_SPEED_(\\d+)kmh$")
    private val LEAN_TOKEN_REGEX = Regex("^LEAN_(\\d+)([LR])$")
    private val INVALID_FILENAME_CHAR_REGEX = Regex("[^A-Za-z0-9_.-]")
    private val MULTI_UNDERSCORE_REGEX = Regex("_+")

    fun buildReasonToken(type: RecordHighlightType, value: Double): String {
        val safeValue = if (value.isFinite() && value >= 0.0) value.roundToInt() else 0
        return when (type) {
            RecordHighlightType.TOP_SPEED -> "NEW_TOP_SPEED_${safeValue}kmh"
            RecordHighlightType.LEAN_LEFT -> "NEW_LEAN_${safeValue}L"
            RecordHighlightType.LEAN_RIGHT -> "NEW_LEAN_${safeValue}R"
        }
    }

    fun buildDisplayLabel(type: RecordHighlightType, value: Double): String {
        val safeValue = if (value.isFinite() && value >= 0.0) value.roundToInt() else 0
        return when (type) {
            RecordHighlightType.TOP_SPEED -> "NEW TOP SPEED $safeValue km/h"
            RecordHighlightType.LEAN_LEFT -> "NEW LEAN ${safeValue}°L"
            RecordHighlightType.LEAN_RIGHT -> "NEW LEAN ${safeValue}°R"
        }
    }

    private fun sanitizeToken(raw: String): String {
        val cleaned = raw.trim()
            .replace(INVALID_FILENAME_CHAR_REGEX, "_")
            .replace(MULTI_UNDERSCORE_REGEX, "_")
            .trim('_')
        return cleaned.removePrefix("NEW_").trim('_')
    }

    private fun splitStemAndExtension(filename: String): Pair<String, String> {
        val base = filename.trim().substringAfterLast('/').substringAfterLast('\\')
        val dotIdx = base.lastIndexOf('.')
        return if (dotIdx > 0) {
            base.substring(0, dotIdx) to base.substring(dotIdx)
        } else {
            base to ""
        }
    }

    private fun extractExistingCoreTokens(stem: String): List<String> {
        val markerIdx = stem.indexOf("_NEW_")
        if (markerIdx < 0) return emptyList()
        val afterMarker = stem.substring(markerIdx + 5)
        return KNOWN_TAG_TOKEN_REGEX.findAll(afterMarker).map { it.value }.toList()
    }

    fun buildTaggedFilename(originalName: String, reasonTokens: List<String>): String {
        val baseName = originalName.trim().substringAfterLast('/').substringAfterLast('\\')
        if (baseName.isEmpty()) return originalName

        val requestedCoreTokens = reasonTokens
            .map(::sanitizeToken)
            .filter { it.isNotEmpty() }
            .distinct()
        if (requestedCoreTokens.isEmpty()) return originalName

        val (rawStem, rawExt) = splitStemAndExtension(baseName)
        val safeExt = rawExt.replace(INVALID_FILENAME_CHAR_REGEX, "")
        val existingCoreTokens = extractExistingCoreTokens(rawStem)

        if (existingCoreTokens.isNotEmpty() && requestedCoreTokens.all { it in existingCoreTokens }) {
            return originalName
        }

        val combinedCoreTokens = (existingCoreTokens + requestedCoreTokens).distinct()

        // Strip any prior _NEW_<tokens> block so re-tagging inserts cleanly at the canonical spot
        val cleanStem = if (existingCoreTokens.isNotEmpty()) {
            val markerIdx = rawStem.indexOf("_NEW_")
            val beforeMarker = rawStem.substring(0, markerIdx)
            var remainder = rawStem.substring(markerIdx + 5)
            for (tok in existingCoreTokens) {
                remainder = remainder.replaceFirst(tok, "")
            }
            remainder = remainder.replace(MULTI_UNDERSCORE_REGEX, "_").trim('_')
            if (remainder.isNotEmpty()) "${beforeMarker}_$remainder" else beforeMarker
        } else {
            rawStem
        }

        val sanitizedStem = cleanStem
            .replace(INVALID_FILENAME_CHAR_REGEX, "_")
            .replace(MULTI_UNDERSCORE_REGEX, "_")
            .trim('_')

        val timestampMatch = LEADING_TIMESTAMP_REGEX.matchEntire(sanitizedStem)
        val prefix: String
        val suffix: String
        if (timestampMatch != null) {
            prefix = timestampMatch.groupValues[1]
            suffix = sanitizedStem.removePrefix(prefix).trim('_')
        } else {
            prefix = sanitizedStem
            suffix = ""
        }

        val fixedLength = prefix.length +
            (if (prefix.isNotEmpty()) 1 else 0) +
            (if (suffix.isNotEmpty()) 1 + suffix.length else 0) +
            safeExt.length
        val maxTagBudget = (MAX_FILENAME_LENGTH - fixedLength).coerceAtLeast(0)

        var tagBlock = buildTagBlock(combinedCoreTokens)
        if (tagBlock.length > maxTagBudget) {
            // Fit as many complete tokens as possible first, then hard-truncate only if needed
            val fitting = mutableListOf<String>()
            for (tok in combinedCoreTokens) {
                val candidate = buildTagBlock(fitting + tok)
                if (candidate.length <= maxTagBudget) {
                    fitting += tok
                } else {
                    break
                }
            }
            tagBlock = if (fitting.isNotEmpty()) {
                buildTagBlock(fitting)
            } else {
                tagBlock.take(maxTagBudget).trimEnd('_')
            }
        }

        if (tagBlock.isEmpty()) return originalName

        val parts = buildList {
            if (prefix.isNotEmpty()) add(prefix)
            add(tagBlock)
            if (suffix.isNotEmpty()) add(suffix)
        }
        val rebuilt = (parts.joinToString("_") + safeExt)
            .replace(INVALID_FILENAME_CHAR_REGEX, "_")
            .replace(MULTI_UNDERSCORE_REGEX, "_")
        return if (rebuilt.length <= MAX_FILENAME_LENGTH) {
            rebuilt
        } else {
            val allowedStemLen = (MAX_FILENAME_LENGTH - safeExt.length).coerceAtLeast(1)
            rebuilt.dropLast(safeExt.length).take(allowedStemLen).trimEnd('_') + safeExt
        }
    }

    private fun buildTagBlock(coreTokens: List<String>): String {
        if (coreTokens.isEmpty()) return ""
        return "NEW_" + coreTokens.joinToString("_")
    }

    fun extractHighlightBadgeFromFilename(filename: String): String? {
        val baseName = filename.trim().substringAfterLast('/').substringAfterLast('\\')
        if (!baseName.endsWith(".ts", ignoreCase = true) && !baseName.endsWith(".mp4", ignoreCase = true)) {
            return null
        }
        val (stem, _) = splitStemAndExtension(baseName)
        val coreTokens = extractExistingCoreTokens(stem)
        if (coreTokens.isEmpty()) return null

        val parts = coreTokens.mapNotNull { token ->
            SPEED_TOKEN_REGEX.matchEntire(token)?.let { m ->
                return@mapNotNull "TOP SPEED ${m.groupValues[1]} km/h"
            }
            LEAN_TOKEN_REGEX.matchEntire(token)?.let { m ->
                return@mapNotNull "LEAN ${m.groupValues[1]}°${m.groupValues[2]}"
            }
            null
        }
        if (parts.isEmpty()) return null
        return "★ NEW " + parts.joinToString(" • ")
    }

    fun parseClipStartEpochMs(filename: String): Long? {
        val baseName = filename.trim().substringAfterLast('/').substringAfterLast('\\')
        val match = LEADING_TIMESTAMP_REGEX.matchEntire(baseName) ?: return null
        val ts = match.groupValues[1]
        return runCatching {
            val fmt = SimpleDateFormat("yyyyMMddHHmmss", Locale.US).apply {
                isLenient = false
            }
            fmt.parse(ts)?.time
        }.getOrNull()
    }

    fun doesTagMatchClipWindow(
        tagTriggeredAtMs: Long,
        clipStartMs: Long?,
        clipLastModifiedMs: Long
    ): Boolean {
        if (clipStartMs != null) {
            val windowStart = clipStartMs - 15_000L
            val windowEnd = maxOf(clipLastModifiedMs, clipStartMs + 185_000L) + 20_000L
            return tagTriggeredAtMs in windowStart..windowEnd
        }
        return clipLastModifiedMs > 0L && abs(clipLastModifiedMs - tagTriggeredAtMs) <= 210_000L
    }
}

/**
 * Stateful detector tracking sustained top-speed and physics-validated peak-lean personal records
 * during an active ride.
 */
class RecordHighlightDetector {
    private var bestSpeedKmh: Double = 0.0
    private var bestLeftDeg: Double = 0.0
    private var bestRightDeg: Double = 0.0

    private var speedAboveThresholdSinceMs: Long? = null
    private var sustainedPeakSpeedKmh: Double = 0.0

    private val lastTriggerByType = mutableMapOf<RecordHighlightType, Long>()

    @Synchronized
    fun reset(
        careerTopSpeedKmh: Double = 0.0,
        careerPeakLeftDeg: Double = 0.0,
        careerPeakRightDeg: Double = 0.0,
        profileCode: String? = null
    ) {
        bestSpeedKmh = careerTopSpeedKmh.takeIf { it.isFinite() && it >= 0.0 } ?: 0.0
        bestLeftDeg = LeanAngleFilterPolicy.sanitizeHistoricalPeakDeg(careerPeakLeftDeg, profileCode) ?: 0.0
        bestRightDeg = LeanAngleFilterPolicy.sanitizeHistoricalPeakDeg(careerPeakRightDeg, profileCode) ?: 0.0
        speedAboveThresholdSinceMs = null
        sustainedPeakSpeedKmh = 0.0
        lastTriggerByType.clear()
    }

    @Synchronized
    fun evaluate(
        nowMs: Long,
        speedKmh: Double,
        sustainedPeakLeftDeg: Double,
        sustainedPeakRightDeg: Double
    ): PendingRecordTag? {
        val speedThreshold = max(
            bestSpeedKmh + DvrRecordHighlightPolicy.TOP_SPEED_MARGIN_KMH,
            DvrRecordHighlightPolicy.MIN_TOP_SPEED_RECORD_KMH
        )
        if (speedKmh.isFinite() && speedKmh >= speedThreshold) {
            val since = speedAboveThresholdSinceMs
            if (since == null) {
                speedAboveThresholdSinceMs = nowMs
                sustainedPeakSpeedKmh = speedKmh
            } else {
                sustainedPeakSpeedKmh = max(sustainedPeakSpeedKmh, speedKmh)
                if ((nowMs - since) >= DvrRecordHighlightPolicy.SPEED_SUSTAIN_MS &&
                    canTrigger(RecordHighlightType.TOP_SPEED, nowMs)
                ) {
                    val recordSpeed = sustainedPeakSpeedKmh
                    bestSpeedKmh = recordSpeed
                    lastTriggerByType[RecordHighlightType.TOP_SPEED] = nowMs
                    speedAboveThresholdSinceMs = null
                    sustainedPeakSpeedKmh = 0.0
                    return PendingRecordTag(
                        triggeredAtMs = nowMs,
                        type = RecordHighlightType.TOP_SPEED,
                        reasonToken = DvrRecordHighlightPolicy.buildReasonToken(
                            RecordHighlightType.TOP_SPEED,
                            recordSpeed
                        ),
                        displayLabel = DvrRecordHighlightPolicy.buildDisplayLabel(
                            RecordHighlightType.TOP_SPEED,
                            recordSpeed
                        )
                    )
                }
            }
        } else {
            speedAboveThresholdSinceMs = null
            sustainedPeakSpeedKmh = 0.0
        }

        val leftThreshold = max(
            bestLeftDeg + DvrRecordHighlightPolicy.LEAN_MARGIN_DEG,
            DvrRecordHighlightPolicy.MIN_LEAN_RECORD_DEG
        )
        if (sustainedPeakLeftDeg.isFinite() &&
            sustainedPeakLeftDeg >= leftThreshold &&
            canTrigger(RecordHighlightType.LEAN_LEFT, nowMs)
        ) {
            bestLeftDeg = sustainedPeakLeftDeg
            lastTriggerByType[RecordHighlightType.LEAN_LEFT] = nowMs
            return PendingRecordTag(
                triggeredAtMs = nowMs,
                type = RecordHighlightType.LEAN_LEFT,
                reasonToken = DvrRecordHighlightPolicy.buildReasonToken(
                    RecordHighlightType.LEAN_LEFT,
                    sustainedPeakLeftDeg
                ),
                displayLabel = DvrRecordHighlightPolicy.buildDisplayLabel(
                    RecordHighlightType.LEAN_LEFT,
                    sustainedPeakLeftDeg
                )
            )
        }

        val rightThreshold = max(
            bestRightDeg + DvrRecordHighlightPolicy.LEAN_MARGIN_DEG,
            DvrRecordHighlightPolicy.MIN_LEAN_RECORD_DEG
        )
        if (sustainedPeakRightDeg.isFinite() &&
            sustainedPeakRightDeg >= rightThreshold &&
            canTrigger(RecordHighlightType.LEAN_RIGHT, nowMs)
        ) {
            bestRightDeg = sustainedPeakRightDeg
            lastTriggerByType[RecordHighlightType.LEAN_RIGHT] = nowMs
            return PendingRecordTag(
                triggeredAtMs = nowMs,
                type = RecordHighlightType.LEAN_RIGHT,
                reasonToken = DvrRecordHighlightPolicy.buildReasonToken(
                    RecordHighlightType.LEAN_RIGHT,
                    sustainedPeakRightDeg
                ),
                displayLabel = DvrRecordHighlightPolicy.buildDisplayLabel(
                    RecordHighlightType.LEAN_RIGHT,
                    sustainedPeakRightDeg
                )
            )
        }

        return null
    }

    private fun canTrigger(type: RecordHighlightType, nowMs: Long): Boolean {
        val lastMs = lastTriggerByType[type] ?: return true
        return (nowMs - lastMs) >= DvrRecordHighlightPolicy.PER_TYPE_COOLDOWN_MS
    }
}

/**
 * Coordinates OEM DVR LockVideo triggers, HUD highlight banner state, and safe post-finalization
 * filename tagging on external SD storage.
 */
object DvrRecordHighlightManager {
    private const val TAG = "DvrRecordHighlightMgr"
    private const val PREFS_NAME = "dvr_record_highlights"
    private const val KEY_PENDING_TAGS = "pending_tags_json"
    private const val LOCK_VIDEO_SUBDIR = "DCIM/LockVideo"
    private const val BANNER_AUTO_CLEAR_MS = 8_000L

    private val json = Json { ignoreUnknownKeys = true; encodeDefaults = true }
    private val storeLock = Any()
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    private var scheduledRenameJob: Job? = null
    private var bannerClearJob: Job? = null

    private val _lastRecordBanner = MutableStateFlow<String?>(null)
    val lastRecordBanner: StateFlow<String?> = _lastRecordBanner.asStateFlow()

    fun onNewRecordAchieved(context: Context, tag: PendingRecordTag) {
        if (!BuildConfig.IS_DVR_LAUNCHER) return
        val appCtx = context.applicationContext
        if (!TelemetryPreferences(appCtx).dvrAutoSaveRecordVideos) return

        runCatching { OemDvrBridge.triggerLockVideo(appCtx) }

        val nowMs = System.currentTimeMillis()
        synchronized(storeLock) {
            val current = loadTagsLocked(appCtx, nowMs).toMutableList()
            current.add(tag)
            saveTagsLocked(appCtx, current)
        }

        _lastRecordBanner.value = "★ RECORD SAVED: ${tag.displayLabel}"
        bannerClearJob?.cancel()
        bannerClearJob = scope.launch {
            delay(BANNER_AUTO_CLEAR_MS)
            _lastRecordBanner.value = null
        }

        scheduleDelayedRenameChecks(appCtx)
    }

    private fun scheduleDelayedRenameChecks(appCtx: Context) {
        scheduledRenameJob?.cancel()
        scheduledRenameJob = scope.launch {
            val offsetsMs = longArrayOf(25_000L, 70_000L, 100_000L) // 25s, 95s, 195s
            for (waitMs in offsetsMs) {
                delay(waitMs)
                runCatching { applyPendingRenames(appCtx) }
                val hasPending = synchronized(storeLock) {
                    loadTagsLocked(appCtx, System.currentTimeMillis()).isNotEmpty()
                }
                if (!hasPending) break
            }
        }
    }

    fun applyPendingRenames(context: Context): Int {
        val appCtx = context.applicationContext
        val nowMs = System.currentTimeMillis()
        val pendingSnapshot = synchronized(storeLock) {
            loadTagsLocked(appCtx, nowMs)
        }
        if (pendingSnapshot.isEmpty()) return 0

        val sdRoot = OemSystemBridge.resolveExternalSdRoot(appCtx)
            ?: OemSystemBridge.resolveExternalSdRoot()
        val lockDir = sdRoot?.let { File(it, LOCK_VIDEO_SUBDIR) }
        if (lockDir == null || !lockDir.exists() || !lockDir.isDirectory) {
            return 0
        }

        synchronized(storeLock) {
            val tags = loadTagsLocked(appCtx, nowMs).toMutableList()
            if (tags.isEmpty()) return 0
            val renamed = applyPendingRenamesInDir(lockDir, tags, nowMs)
            saveTagsLocked(appCtx, pruneTags(tags, nowMs))
            return renamed
        }
    }

    internal fun applyPendingRenamesInDir(
        lockDir: File,
        tags: MutableList<PendingRecordTag>,
        nowMs: Long
    ): Int {
        if (!lockDir.exists() || !lockDir.isDirectory || tags.isEmpty()) return 0
        val files = lockDir.listFiles()
            ?.filter { file ->
                file.isFile &&
                    file.name.endsWith(".ts", ignoreCase = true) &&
                    !DvrStoragePolicy.isActiveOrPreBufferFile(file.name) &&
                    file.length() > 0L &&
                    file.lastModified() > 0L &&
                    (nowMs - file.lastModified()) >= DvrRecordHighlightPolicy.MIN_FINALIZED_FILE_IDLE_MS
            }
            ?.sortedBy { it.lastModified() }
            .orEmpty()

        var renamedCount = 0
        for (file in files) {
            val clipStartMs = DvrRecordHighlightPolicy.parseClipStartEpochMs(file.name)
            val clipLastModMs = file.lastModified()
            val matchingIndices = tags.indices.filter { idx ->
                DvrRecordHighlightPolicy.doesTagMatchClipWindow(
                    tagTriggeredAtMs = tags[idx].triggeredAtMs,
                    clipStartMs = clipStartMs,
                    clipLastModifiedMs = clipLastModMs
                )
            }
            if (matchingIndices.isEmpty()) continue

            val reasonTokens = matchingIndices.map { tags[it].reasonToken }
            val targetName = DvrRecordHighlightPolicy.buildTaggedFilename(file.name, reasonTokens)
            if (targetName == file.name) {
                for (idx in matchingIndices) {
                    if (tags[idx].matchedAtMs == null) {
                        tags[idx] = tags[idx].copy(matchedAtMs = nowMs)
                    }
                }
                continue
            }

            val targetFile = File(lockDir, targetName)
            if (targetFile.exists()) {
                runCatching { Log.w(TAG, "Skipping rename because target already exists: $targetName") }
                continue
            }

            val success = runCatching { file.renameTo(targetFile) }.getOrDefault(false)
            if (success) {
                renamedCount++
                runCatching { Log.i(TAG, "Tagged LockVideo clip: ${file.name} -> $targetName") }
                for (idx in matchingIndices) {
                    if (tags[idx].matchedAtMs == null) {
                        tags[idx] = tags[idx].copy(matchedAtMs = nowMs)
                    }
                }
            }
        }
        return renamedCount
    }

    private fun pruneTags(tags: List<PendingRecordTag>, nowMs: Long): List<PendingRecordTag> {
        return tags.filter { tag ->
            val ageMs = nowMs - tag.triggeredAtMs
            val tooOld = ageMs > DvrRecordHighlightPolicy.STALE_TAG_MAX_AGE_MS
            val matchedExpired = tag.matchedAtMs != null &&
                (nowMs - tag.matchedAtMs) >= DvrRecordHighlightPolicy.TAG_RETENTION_AFTER_MATCH_MS
            !tooOld && !matchedExpired
        }
    }

    private fun loadTagsLocked(context: Context, nowMs: Long): List<PendingRecordTag> {
        val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        val raw = prefs.getString(KEY_PENDING_TAGS, null) ?: return emptyList()
        val decoded = runCatching {
            json.decodeFromString<List<PendingRecordTag>>(raw)
        }.getOrDefault(emptyList())
        val pruned = pruneTags(decoded, nowMs)
        if (pruned.size != decoded.size) {
            saveTagsLocked(context, pruned)
        }
        return pruned
    }

    private fun saveTagsLocked(context: Context, tags: List<PendingRecordTag>) {
        val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        if (tags.isEmpty()) {
            prefs.edit().remove(KEY_PENDING_TAGS).apply()
        } else {
            prefs.edit().putString(KEY_PENDING_TAGS, json.encodeToString(tags)).apply()
        }
    }
}
