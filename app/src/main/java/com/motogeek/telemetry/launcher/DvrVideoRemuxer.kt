package com.motogeek.telemetry.launcher

import android.content.Context
import android.media.MediaCodec
import android.media.MediaExtractor
import android.media.MediaFormat
import android.media.MediaMuxer
import android.media.MediaScannerConnection
import android.os.Environment
import android.os.SystemClock
import android.util.Log
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import java.io.File
import java.io.IOException
import java.nio.ByteBuffer

/**
 * Pure policy rules for selecting locked DVR `.ts` clips and clamping PTS during `.mp4` remuxing.
 */
object DvrRemuxPolicy {
    const val MIN_REMUX_AGE_MS = 10_000L
    const val OUTPUT_DIR_RELATIVE = "Movies/MotoDVR"

    fun buildMp4FileName(tsFileName: String): String {
        val baseName = tsFileName.trim().substringAfterLast('/').substringAfterLast('\\')
        val stem = if (baseName.endsWith(".ts", ignoreCase = true)) {
            baseName.dropLast(3)
        } else {
            baseName
        }
        return "$stem.mp4"
    }

    fun clampMonotonicPtsUs(sampleTimeUs: Long, lastTrackPtsUs: Long): Long {
        return if (lastTrackPtsUs < 0L) {
            maxOf(0L, sampleTimeUs)
        } else {
            maxOf(lastTrackPtsUs + 1L, sampleTimeUs)
        }
    }

    fun isEligibleForMp4Remux(
        clip: DvrClipMeta,
        nowMs: Long,
        existingMp4Names: Set<String>
    ): Boolean {
        val baseName = clip.name.trim().substringAfterLast('/').substringAfterLast('\\')
        if (baseName.isEmpty() || baseName.startsWith(".")) return false
        if (baseName.startsWith("pre_", ignoreCase = true)) return false
        if (!baseName.endsWith(".ts", ignoreCase = true)) return false
        if (clip.sizeBytes <= 0L) return false
        if (clip.lastModifiedMs <= 0L) return false
        if ((nowMs - clip.lastModifiedMs) < MIN_REMUX_AGE_MS) return false
        val mp4Name = buildMp4FileName(baseName)
        return existingMp4Names.none { it.equals(mp4Name, ignoreCase = true) }
    }
}

/**
 * Losslessly remuxes locked MPEG-TS (`.ts`) DVR clips into standard `.mp4` containers
 * without re-encoding or deleting source `.ts` files.
 */
object DvrVideoRemuxer {
    private const val TAG = "DvrVideoRemuxer"
    private const val BUFFER_SIZE_BYTES = 1024 * 1024
    private const val LOCK_VIDEO_SUBDIR = "DCIM/LockVideo"

    fun outputDirectory(): File =
        File(Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_MOVIES), "MotoDVR")

    fun remuxTsToMp4(
        context: Context,
        sourceTs: File,
        outputDir: File = outputDirectory()
    ): Result<File> {
        val startMs = SystemClock.elapsedRealtime()
        if (!sourceTs.exists() || !sourceTs.isFile || sourceTs.length() <= 0L) {
            val err = IllegalArgumentException("Invalid source TS file: ${sourceTs.absolutePath}")
            Log.w(TAG, "Remux failure: source=${sourceTs.name} reason=invalid_source", err)
            return Result.failure(err)
        }
        if (!outputDir.exists() && !outputDir.mkdirs()) {
            val err = IOException("Unable to create output directory: ${outputDir.absolutePath}")
            Log.w(TAG, "Remux failure: source=${sourceTs.name} reason=mkdir_failed", err)
            return Result.failure(err)
        }

        val mp4Name = DvrRemuxPolicy.buildMp4FileName(sourceTs.name)
        val finalFile = File(outputDir, mp4Name)
        val tmpFile = File(outputDir, "$mp4Name.tmp")
        if (tmpFile.exists()) {
            tmpFile.delete()
        }

        val extractor = MediaExtractor()
        var muxer: MediaMuxer? = null
        var muxerStarted = false
        var succeeded = false

        try {
            extractor.setDataSource(sourceTs.absolutePath)

            val selectedTracks = mutableListOf<Pair<Int, MediaFormat>>()
            for (i in 0 until extractor.trackCount) {
                val format = extractor.getTrackFormat(i)
                val mime = format.getString(MediaFormat.KEY_MIME) ?: continue
                if (mime.startsWith("video/") || mime.startsWith("audio/")) {
                    selectedTracks += i to format
                }
            }
            if (selectedTracks.isEmpty()) {
                val err = IllegalStateException("No video or audio tracks found in ${sourceTs.name}")
                Log.w(TAG, "Remux failure: source=${sourceTs.name} reason=no_av_tracks", err)
                return Result.failure(err)
            }

            val selectedMimes = selectedTracks.joinToString(",") { (_, format) ->
                format.getString(MediaFormat.KEY_MIME).orEmpty()
            }
            Log.i(TAG, "Remux start: source=${sourceTs.name} tracks=[$selectedMimes]")

            val createdMuxer = MediaMuxer(tmpFile.absolutePath, MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4)
            muxer = createdMuxer

            val extractorToMuxerTrack = HashMap<Int, Int>(selectedTracks.size)
            val lastTrackPtsUs = HashMap<Int, Long>(selectedTracks.size)
            for ((srcTrack, format) in selectedTracks) {
                extractor.selectTrack(srcTrack)
                extractorToMuxerTrack[srcTrack] = createdMuxer.addTrack(format)
                lastTrackPtsUs[srcTrack] = -1L
            }

            createdMuxer.start()
            muxerStarted = true

            val buffer = ByteBuffer.allocate(BUFFER_SIZE_BYTES)
            val bufferInfo = MediaCodec.BufferInfo()
            var sampleCount = 0

            while (true) {
                buffer.clear()
                val sampleSize = extractor.readSampleData(buffer, 0)
                if (sampleSize < 0) break

                val srcTrack = extractor.sampleTrackIndex
                val dstTrack = extractorToMuxerTrack[srcTrack]
                if (dstTrack != null) {
                    val prevPts = lastTrackPtsUs[srcTrack] ?: -1L
                    val clampedPts = DvrRemuxPolicy.clampMonotonicPtsUs(extractor.sampleTime, prevPts)
                    lastTrackPtsUs[srcTrack] = clampedPts

                    bufferInfo.offset = 0
                    bufferInfo.size = sampleSize
                    bufferInfo.presentationTimeUs = clampedPts
                    bufferInfo.flags = mapExtractorSampleFlags(extractor.sampleFlags)

                    buffer.limit(sampleSize)
                    createdMuxer.writeSampleData(dstTrack, buffer, bufferInfo)
                }
                if (++sampleCount % 256 == 0) {
                    Thread.sleep(1L)
                }
                extractor.advance()
            }

            createdMuxer.stop()
            muxerStarted = false
            createdMuxer.release()
            muxer = null

            if (!tmpFile.renameTo(finalFile)) {
                if (!finalFile.exists() || !finalFile.delete() || !tmpFile.renameTo(finalFile)) {
                    throw IOException("Failed to rename ${tmpFile.name} to ${finalFile.name}")
                }
            }

            MediaScannerConnection.scanFile(
                context.applicationContext,
                arrayOf(finalFile.absolutePath),
                arrayOf("video/mp4"),
                null
            )
            succeeded = true
            val sidecarSrt = runCatching {
                val srtFile = File(finalFile.parentFile ?: outputDir, "${finalFile.nameWithoutExtension}.srt")
                runBlocking(Dispatchers.IO) {
                    DvrTelemetrySrtGenerator.generateSidecarForClip(
                        context = context.applicationContext,
                        videoFile = finalFile,
                        outputSrtFile = srtFile
                    )
                }
            }.onFailure { t ->
                Log.w(TAG, "Best-effort SRT sidecar generation failed for ${finalFile.name}", t)
            }.getOrNull()
            if (sidecarSrt != null) {
                MediaScannerConnection.scanFile(
                    context.applicationContext,
                    arrayOf(sidecarSrt.absolutePath),
                    arrayOf("application/x-subrip"),
                    null
                )
            }
            val elapsedMs = (SystemClock.elapsedRealtime() - startMs).coerceAtLeast(0L)
            Log.i(
                TAG,
                "Remux success: source=${sourceTs.name} output=${finalFile.name} tracks=[$selectedMimes] outputBytes=${finalFile.length()} elapsedMs=$elapsedMs"
            )
            return Result.success(finalFile)
        } catch (t: Throwable) {
            val elapsedMs = (SystemClock.elapsedRealtime() - startMs).coerceAtLeast(0L)
            Log.w(TAG, "Remux failure: source=${sourceTs.name} elapsedMs=$elapsedMs", t)
            return Result.failure(t)
        } finally {
            if (muxerStarted) {
                runCatching { muxer?.stop() }
            }
            runCatching { muxer?.release() }
            runCatching { extractor.release() }
            if (!succeeded) {
                runCatching { if (tmpFile.exists()) tmpFile.delete() }
            }
        }
    }

    fun remuxRecentLockedClips(context: Context, maxCount: Int = 5): Int {
        if (maxCount <= 0) return 0
        val sdRoot = OemSystemBridge.resolveExternalSdRoot(context)
            ?: OemSystemBridge.resolveExternalSdRoot()
            ?: return 0
        val lockDir = File(sdRoot, LOCK_VIDEO_SUBDIR)
        val clips = OemSystemBridge.listLockedClips()
        if (clips.isEmpty()) return 0

        val outDir = outputDirectory()
        val existingMp4Names = if (outDir.exists() && outDir.isDirectory) {
            outDir.listFiles()
                ?.asSequence()
                ?.filter { it.isFile && it.name.endsWith(".mp4", ignoreCase = true) }
                ?.map { it.name }
                ?.toMutableSet()
                ?: mutableSetOf()
        } else {
            mutableSetOf()
        }

        val nowMs = System.currentTimeMillis()
        val batchStartMs = SystemClock.elapsedRealtime()
        Log.i(TAG, "Batch remux start: lockedClips=${clips.size} maxCount=$maxCount outDir=${outDir.absolutePath}")
        var remuxedCount = 0
        for (clip in clips) {
            if (remuxedCount >= maxCount) break
            if (!DvrRemuxPolicy.isEligibleForMp4Remux(clip, nowMs, existingMp4Names)) continue
            val sourceTs = File(lockDir, clip.name)
            if (!sourceTs.exists() || !sourceTs.isFile) continue
            val result = remuxTsToMp4(context, sourceTs, outDir)
            if (result.isSuccess) {
                remuxedCount++
                existingMp4Names += result.getOrThrow().name
            } else {
                Log.w(TAG, "Batch remux failed for ${clip.name}", result.exceptionOrNull())
            }
        }
        val batchElapsedMs = (SystemClock.elapsedRealtime() - batchStartMs).coerceAtLeast(0L)
        Log.i(TAG, "Batch remux complete: remuxed=$remuxedCount elapsedMs=$batchElapsedMs")
        return remuxedCount
    }

    private fun mapExtractorSampleFlags(sampleFlags: Int): Int {
        var flags = 0
        if ((sampleFlags and MediaExtractor.SAMPLE_FLAG_SYNC) != 0) {
            flags = flags or MediaCodec.BUFFER_FLAG_KEY_FRAME
        }
        if ((sampleFlags and MediaExtractor.SAMPLE_FLAG_PARTIAL_FRAME) != 0) {
            flags = flags or MediaCodec.BUFFER_FLAG_PARTIAL_FRAME
        }
        return flags
    }
}
