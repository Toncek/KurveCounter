package com.motogeek.telemetry.launcher.ui

import android.app.Activity
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.provider.Settings
import android.widget.Toast
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.FileProvider
import com.motogeek.telemetry.launcher.DvrClipMeta
import com.motogeek.telemetry.launcher.DvrDriveVideoOffloader
import com.motogeek.telemetry.launcher.DvrRecordHighlightManager
import com.motogeek.telemetry.launcher.DvrRecordHighlightPolicy
import com.motogeek.telemetry.launcher.DvrRemuxPolicy
import com.motogeek.telemetry.launcher.DvrStoragePolicy
import com.motogeek.telemetry.launcher.DvrVideoRemuxer
import com.motogeek.telemetry.launcher.OemDvrBridge
import com.motogeek.telemetry.launcher.OemSystemBridge
import com.motogeek.telemetry.launcher.OemTelemetryState
import com.motogeek.telemetry.launcher.SdHealthLevel
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.util.Locale

/**
 * Full-screen glove-friendly DVR storage & LockVideo clip manager overlay for `dvrLauncher`.
 */
@Composable
fun DvrClipManagerDialog(
    oemState: OemTelemetryState,
    @Suppress("UNUSED_PARAMETER") oemSystemBridge: OemSystemBridge? = null,
    onDismiss: () -> Unit
) {
    val context = LocalContext.current
    val mm = rememberMmScaler()
    val coroutineScope = rememberCoroutineScope()
    val driveStatus by DvrDriveVideoOffloader.status.collectAsState()

    var clips by remember { mutableStateOf<List<DvrClipMeta>>(emptyList()) }
    var existingMp4Names by remember { mutableStateOf<Set<String>>(emptySet()) }
    var isLoading by remember { mutableStateOf(true) }
    var refreshKey by remember { mutableIntStateOf(0) }
    var pendingConfirmClip by remember { mutableStateOf<String?>(null) }
    var deletingClip by remember { mutableStateOf<String?>(null) }
    var exportingClip by remember { mutableStateOf<String?>(null) }
    var nowMs by remember { mutableLongStateOf(System.currentTimeMillis()) }
    var needsAllFilesAccess by remember {
        mutableStateOf(
            Build.VERSION.SDK_INT >= Build.VERSION_CODES.R &&
                !Environment.isExternalStorageManager()
        )
    }

    val allFilesAccessLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.StartActivityForResult()
    ) {
        val stillMissing = Build.VERSION.SDK_INT >= Build.VERSION_CODES.R &&
            !Environment.isExternalStorageManager()
        needsAllFilesAccess = stillMissing
        if (!stillMissing) {
            refreshKey++
        }
    }

    val driveConsentLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.StartActivityForResult()
    ) { result ->
        if (result.resultCode == Activity.RESULT_OK) {
            coroutineScope.launch {
                val offloadResult = withContext(Dispatchers.IO) {
                    DvrDriveVideoOffloader.offloadLockedVideosToDrive(
                        context,
                        maxClips = 4,
                        force = true
                    )
                }
                if (offloadResult.uploadedCount > 0) {
                    refreshKey++
                }
            }
        }
    }

    LaunchedEffect(refreshKey) {
        needsAllFilesAccess = Build.VERSION.SDK_INT >= Build.VERSION_CODES.R &&
            !Environment.isExternalStorageManager()
        isLoading = true
        pendingConfirmClip = null
        val (loaded, mp4Names) = withContext(Dispatchers.IO) {
            runCatching { DvrRecordHighlightManager.applyPendingRenames(context) }
            val loadedClips = runCatching { OemSystemBridge.listLockedClips() }.getOrDefault(emptyList())
            val exportedNames = runCatching {
                DvrVideoRemuxer.outputDirectory().list()?.toSet().orEmpty()
            }.getOrDefault(emptySet())
            loadedClips to exportedNames
        }
        nowMs = System.currentTimeMillis()
        clips = loaded
        existingMp4Names = mp4Names
        isLoading = false
    }

    BackHandler(enabled = true) {
        onDismiss()
    }

    val bg = Color(0xFF090B0E)
    val cardBg = Color(0xFF13171E)
    val cyan = Color(0xFF12B5CB)
    val amber = Color(0xFFFCC934)
    val crimson = Color(0xFFD93025)

    val sdFreeGb = oemState.sdFreeGb
    val sdTotalGb = oemState.sdTotalGb
    val sdHealth = DvrStoragePolicy.classifySdHealth(sdFreeGb)
    val sdAccent = when (sdHealth) {
        SdHealthLevel.CRITICAL -> crimson
        SdHealthLevel.LOW -> Color(0xFFF59E0B)
        SdHealthLevel.OK -> cyan
    }
    val sdSummaryText = when {
        sdFreeGb != null && sdTotalGb != null ->
            String.format(Locale.US, "microSD: %.1f / %.1f GB free", sdFreeGb, sdTotalGb)
        sdFreeGb != null ->
            String.format(Locale.US, "microSD: %.1f GB free", sdFreeGb)
        else -> "microSD: Not mounted"
    }
    val loopHours = sdFreeGb?.let { DvrStoragePolicy.estimateLoopRetentionHours(it) } ?: 0f
    val loopText = if (sdFreeGb != null) {
        String.format(Locale.US, "Loop est: %.1f h", loopHours)
    } else {
        "Loop est: --"
    }
    val lockSummaryText = String.format(
        Locale.US,
        "LockVideo: %d clips (%.2f GB)",
        oemState.lockVideoCount,
        oemState.lockVideoGb
    )

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(bg)
            .padding(horizontal = mm.h(2.0f), vertical = mm.v(1.5f)),
        verticalArrangement = Arrangement.spacedBy(mm.v(1.2f))
    ) {
        // Top action bar: Title + [OEM VIDEO] + [OEM CAM] + [CLOSE]
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(mm.h(1.2f)),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = "DVR LOCKED CLIPS",
                    color = Color.White,
                    fontSize = 18.sp,
                    fontWeight = FontWeight.Black,
                    maxLines = 1
                )
                Text(
                    text = "$sdSummaryText  •  $loopText  •  $lockSummaryText",
                    color = sdAccent,
                    fontSize = 12.sp,
                    fontWeight = FontWeight.SemiBold,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }

            ClipDialogActionButton(
                label = "OEM VIDEO",
                container = Color(0xFF1A73E8),
                modifier = Modifier.height(mm.v(11.0f)),
                onClick = {
                    if (!OemDvrBridge.openVideoBrowser(context)) {
                        Toast.makeText(context, "OEM video browser unavailable", Toast.LENGTH_SHORT).show()
                    }
                }
            )

            ClipDialogActionButton(
                label = "OEM CAM",
                container = Color(0xFF2B3442),
                modifier = Modifier.height(mm.v(11.0f)),
                onClick = {
                    if (!OemDvrBridge.openDvrApp(context)) {
                        Toast.makeText(context, "OEM DVR app unavailable", Toast.LENGTH_SHORT).show()
                    }
                }
            )

            ClipDialogActionButton(
                label = "CLOSE",
                container = crimson,
                modifier = Modifier.height(mm.v(11.0f)),
                onClick = onDismiss
            )
        }

        // Storage summary metrics strip
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(mm.h(1.2f))
        ) {
            StorageStatTile(
                label = "MICROSD FREE",
                value = if (sdFreeGb != null && sdTotalGb != null) {
                    String.format(Locale.US, "%.1f / %.1f GB", sdFreeGb, sdTotalGb)
                } else if (sdFreeGb != null) {
                    String.format(Locale.US, "%.1f GB", sdFreeGb)
                } else {
                    "--"
                },
                accent = sdAccent,
                cardBg = cardBg,
                modifier = Modifier.weight(1f)
            )
            StorageStatTile(
                label = "EST. LOOP RETENTION",
                value = if (sdFreeGb != null) String.format(Locale.US, "%.1f hrs", loopHours) else "--",
                accent = amber,
                cardBg = cardBg,
                modifier = Modifier.weight(1f)
            )
            StorageStatTile(
                label = "LOCKVIDEO",
                value = String.format(Locale.US, "%d • %.2f GB", oemState.lockVideoCount, oemState.lockVideoGb),
                accent = Color.White,
                cardBg = cardBg,
                modifier = Modifier.weight(1f)
            )
        }

        // All-files storage access banner on Android 11+ when MANAGE_EXTERNAL_STORAGE is missing
        if (needsAllFilesAccess) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(mm.v(1.4f)))
                    .background(Color(0xFF292107))
                    .border(1.5.dp, Color(0xFFFFD100), RoundedCornerShape(mm.v(1.4f)))
                    .padding(horizontal = mm.h(1.6f), vertical = mm.v(1.0f)),
                horizontalArrangement = Arrangement.spacedBy(mm.h(1.0f)),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = "ALL-FILES STORAGE ACCESS REQUIRED",
                        color = Color(0xFFFFD100),
                        fontSize = 11.sp,
                        fontWeight = FontWeight.ExtraBold,
                        maxLines = 1
                    )
                    Spacer(modifier = Modifier.height(2.dp))
                    Text(
                        text = "Allow all-files access to list, remux, offload, or delete SD LockVideo clips.",
                        color = Color(0xFFFFF3C4),
                        fontSize = 12.sp,
                        fontWeight = FontWeight.SemiBold,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }

                Button(
                    onClick = {
                        val intent = Intent(Settings.ACTION_MANAGE_APP_ALL_FILES_ACCESS_PERMISSION).apply {
                            data = Uri.parse("package:${context.packageName}")
                        }
                        runCatching {
                            allFilesAccessLauncher.launch(intent)
                        }.onFailure {
                            runCatching {
                                allFilesAccessLauncher.launch(
                                    Intent(Settings.ACTION_MANAGE_ALL_FILES_ACCESS_PERMISSION)
                                )
                            }.onFailure {
                                Toast.makeText(context, "Storage settings unavailable", Toast.LENGTH_SHORT).show()
                            }
                        }
                    },
                    modifier = Modifier.height(mm.v(9.5f)),
                    shape = RoundedCornerShape(mm.v(1.5f)),
                    colors = ButtonDefaults.buttonColors(
                        containerColor = Color(0xFFFFD100),
                        contentColor = Color.Black
                    ),
                    contentPadding = PaddingValues(horizontal = mm.h(1.8f), vertical = 0.dp)
                ) {
                    Text(
                        text = "GRANT STORAGE ACCESS",
                        fontSize = 12.sp,
                        fontWeight = FontWeight.ExtraBold,
                        maxLines = 1
                    )
                }
            }
        }

        // Fatal Google Drive storage quota alert banner
        val storageQuotaAlert = driveStatus.storageQuotaAlert
        if (driveStatus.storageQuotaExceeded || !storageQuotaAlert.isNullOrBlank()) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(mm.v(1.4f)))
                    .background(Color(0xFF2B0E0E))
                    .border(1.5.dp, crimson, RoundedCornerShape(mm.v(1.4f)))
                    .padding(horizontal = mm.h(1.6f), vertical = mm.v(1.0f))
            ) {
                Text(
                    text = "GOOGLE DRIVE QUOTA FULL — LOCAL CLIPS PRESERVED",
                    color = Color(0xFFFF8A80),
                    fontSize = 11.sp,
                    fontWeight = FontWeight.ExtraBold,
                    maxLines = 1
                )
                Spacer(modifier = Modifier.height(2.dp))
                Text(
                    text = storageQuotaAlert ?: "Google Drive storage quota exceeded. Local SD clips preserved.",
                    color = Color.White,
                    fontSize = 12.sp,
                    fontWeight = FontWeight.SemiBold,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis
                )
            }
        }

        // Wi-Fi Google Drive offload status strip
        val consentIntent = driveStatus.needsConsentIntent
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(mm.v(1.4f)))
                .background(cardBg)
                .border(
                    1.dp,
                    when {
                        driveStatus.storageQuotaExceeded -> crimson
                        consentIntent != null -> amber
                        else -> Color(0xFF2B3442)
                    },
                    RoundedCornerShape(mm.v(1.4f))
                )
                .padding(horizontal = mm.h(1.6f), vertical = mm.v(1.0f)),
            horizontalArrangement = Arrangement.spacedBy(mm.h(1.0f)),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = "GOOGLE DRIVE OFFLOAD (WI-FI ONLY)",
                    color = when {
                        driveStatus.storageQuotaExceeded -> Color(0xFFFF8A80)
                        driveStatus.running -> cyan
                        else -> Color(0xFF8C96A6)
                    },
                    fontSize = 10.sp,
                    fontWeight = FontWeight.Bold,
                    maxLines = 1
                )
                Spacer(modifier = Modifier.height(2.dp))
                val statusDetail = if (!driveStatus.currentFileName.isNullOrBlank()) {
                    "MotoDVR/LockVideo • ${driveStatus.lastMessage} (${driveStatus.currentFileName})"
                } else {
                    "MotoDVR/LockVideo • ${driveStatus.lastMessage}"
                }
                Text(
                    text = statusDetail,
                    color = when {
                        driveStatus.storageQuotaExceeded -> Color(0xFFFF8A80)
                        consentIntent != null -> amber
                        driveStatus.running -> cyan
                        else -> Color.White
                    },
                    fontSize = 12.sp,
                    fontWeight = FontWeight.SemiBold,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }

            if (consentIntent != null) {
                Button(
                    onClick = { driveConsentLauncher.launch(consentIntent) },
                    modifier = Modifier.height(mm.v(9.5f)),
                    shape = RoundedCornerShape(mm.v(1.5f)),
                    colors = ButtonDefaults.buttonColors(
                        containerColor = Color(0xFFFFD100),
                        contentColor = Color.Black
                    ),
                    contentPadding = PaddingValues(horizontal = mm.h(1.8f), vertical = 0.dp)
                ) {
                    Text(
                        text = "AUTHORIZE DRIVE",
                        fontSize = 12.sp,
                        fontWeight = FontWeight.ExtraBold,
                        maxLines = 1
                    )
                }
            }

            Button(
                onClick = {
                    coroutineScope.launch {
                        val result = withContext(Dispatchers.IO) {
                            DvrDriveVideoOffloader.offloadLockedVideosToDrive(
                                context,
                                maxClips = 4,
                                force = true
                            )
                        }
                        if (result.storageQuotaExceeded) {
                            Toast.makeText(
                                context,
                                result.storageQuotaAlert ?: result.message,
                                Toast.LENGTH_LONG
                            ).show()
                        } else if (result.uploadedCount > 0) {
                            refreshKey++
                            Toast.makeText(
                                context,
                                "Uploaded ${result.uploadedCount} clip(s) to MotoDVR/LockVideo",
                                Toast.LENGTH_SHORT
                            ).show()
                        } else if (result.needsConsentIntent == null && result.message.isNotBlank()) {
                            Toast.makeText(context, result.message, Toast.LENGTH_SHORT).show()
                        }
                    }
                },
                enabled = !driveStatus.running && exportingClip == null && deletingClip == null,
                modifier = Modifier.height(mm.v(9.5f)),
                shape = RoundedCornerShape(mm.v(1.5f)),
                colors = ButtonDefaults.buttonColors(
                    containerColor = cyan,
                    disabledContainerColor = Color(0xFF1E242D),
                    contentColor = Color.White,
                    disabledContentColor = Color(0xFF5F6B7A)
                ),
                contentPadding = PaddingValues(horizontal = mm.h(1.8f), vertical = 0.dp)
            ) {
                Text(
                    text = if (driveStatus.running) "UPLOADING..." else "MOVE TO DRIVE",
                    fontSize = 12.sp,
                    fontWeight = FontWeight.ExtraBold,
                    maxLines = 1
                )
            }
        }

        // Locked clips list
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .weight(1f)
        ) {
            when {
                isLoading -> {
                    Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                        Text(
                            text = "Scanning LockVideo clips…",
                            color = Color(0xFF9AA4B2),
                            fontSize = 15.sp,
                            fontWeight = FontWeight.SemiBold
                        )
                    }
                }
                clips.isEmpty() -> {
                    Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                        Text(
                            text = "No locked clips found in LockVideo",
                            color = Color(0xFF9AA4B2),
                            fontSize = 15.sp,
                            fontWeight = FontWeight.SemiBold
                        )
                    }
                }
                else -> {
                    LazyColumn(
                        modifier = Modifier.fillMaxSize(),
                        verticalArrangement = Arrangement.spacedBy(mm.v(1.0f)),
                        contentPadding = PaddingValues(vertical = mm.v(0.4f))
                    ) {
                        items(clips, key = { it.name }) { clip ->
                            val isEligibleForDelete = DvrStoragePolicy
                                .filterEligibleOffloadClips(listOf(clip), nowMs)
                                .isNotEmpty()
                            val isConfirming = pendingConfirmClip == clip.name
                            val isDeleting = deletingClip == clip.name
                            val isExporting = exportingClip == clip.name
                            val isExported = DvrRemuxPolicy.buildMp4FileName(clip.name) in existingMp4Names
                            val highlightBadge = DvrRecordHighlightPolicy.extractHighlightBadgeFromFilename(clip.name)
                            val sizeMb = clip.sizeBytes / (1024f * 1024f)
                            val ageLabel = formatClipAge(clip.lastModifiedMs, nowMs)

                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clip(RoundedCornerShape(mm.v(1.6f)))
                                    .background(cardBg)
                                    .border(
                                        1.dp,
                                        if (isConfirming) crimson else Color(0xFF2B3442),
                                        RoundedCornerShape(mm.v(1.6f))
                                    )
                                    .padding(horizontal = mm.h(1.8f), vertical = mm.v(1.2f)),
                                horizontalArrangement = Arrangement.spacedBy(mm.h(1.2f)),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Column(modifier = Modifier.weight(1f)) {
                                    if (highlightBadge != null) {
                                        Box(
                                            modifier = Modifier
                                                .padding(bottom = 4.dp)
                                                .clip(RoundedCornerShape(4.dp))
                                                .background(Color(0xFFFFD100))
                                                .padding(horizontal = 6.dp, vertical = 2.dp)
                                        ) {
                                            Text(
                                                text = highlightBadge,
                                                color = Color.Black,
                                                fontSize = 10.sp,
                                                fontWeight = FontWeight.ExtraBold,
                                                maxLines = 1,
                                                overflow = TextOverflow.Ellipsis
                                            )
                                        }
                                    }
                                    Text(
                                        text = clip.name,
                                        color = Color.White,
                                        fontSize = 14.sp,
                                        fontWeight = FontWeight.Bold,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                    Spacer(modifier = Modifier.height(2.dp))
                                    Text(
                                        text = if (isEligibleForDelete) {
                                            String.format(Locale.US, "%.1f MB  •  %s", sizeMb, ageLabel)
                                        } else {
                                            String.format(Locale.US, "%.1f MB  •  %s  •  Active/Protected", sizeMb, ageLabel)
                                        },
                                        color = if (isEligibleForDelete) Color(0xFF9AA4B2) else amber,
                                        fontSize = 12.sp,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                }

                                ClipDialogActionButton(
                                    label = "PLAY",
                                    container = Color(0xFFFFD100),
                                    modifier = Modifier.height(mm.v(10.0f)),
                                    onClick = { openLockedClip(context, clip) }
                                )

                                Button(
                                    onClick = {
                                        exportingClip = clip.name
                                        coroutineScope.launch {
                                            val remuxResult = withContext(Dispatchers.IO) {
                                                val sourceTs = resolveLockedClipFile(context, clip.name)
                                                    ?: return@withContext Result.failure<File>(
                                                        IllegalStateException("Source clip not found on SD card")
                                                    )
                                                DvrVideoRemuxer.remuxTsToMp4(context, sourceTs)
                                            }
                                            exportingClip = null
                                            remuxResult.onSuccess {
                                                Toast.makeText(
                                                    context,
                                                    "Saved MP4 -> Movies/MotoDVR ✓",
                                                    Toast.LENGTH_SHORT
                                                ).show()
                                                refreshKey++
                                            }.onFailure { err ->
                                                val reason = err.message?.takeIf { it.isNotBlank() } ?: "Export failed"
                                                Toast.makeText(
                                                    context,
                                                    "MP4 export failed: $reason",
                                                    Toast.LENGTH_LONG
                                                ).show()
                                            }
                                        }
                                    },
                                    enabled = isEligibleForDelete && exportingClip == null && !isDeleting,
                                    modifier = Modifier.height(mm.v(10.0f)),
                                    shape = RoundedCornerShape(mm.v(1.5f)),
                                    colors = ButtonDefaults.buttonColors(
                                        containerColor = if (isExported) Color(0xFF1E8E3E) else Color(0xFF2B3442),
                                        disabledContainerColor = Color(0xFF1E242D),
                                        contentColor = Color.White,
                                        disabledContentColor = Color(0xFF5F6B7A)
                                    ),
                                    contentPadding = PaddingValues(horizontal = mm.h(1.6f), vertical = 0.dp)
                                ) {
                                    Text(
                                        text = when {
                                            isExporting -> "..."
                                            isExported -> "MP4 ✓"
                                            else -> "MP4"
                                        },
                                        fontSize = 13.sp,
                                        fontWeight = FontWeight.ExtraBold,
                                        maxLines = 1
                                    )
                                }

                                Button(
                                    onClick = {
                                        if (!isConfirming) {
                                            pendingConfirmClip = clip.name
                                        } else {
                                            deletingClip = clip.name
                                            coroutineScope.launch {
                                                val deleted = withContext(Dispatchers.IO) {
                                                    runCatching {
                                                        OemSystemBridge.deleteLockedClip(clip.name, System.currentTimeMillis())
                                                    }.getOrDefault(false)
                                                }
                                                deletingClip = null
                                                pendingConfirmClip = null
                                                if (deleted) {
                                                    refreshKey++
                                                } else {
                                                    Toast.makeText(
                                                        context,
                                                        "Could not delete ${clip.name}",
                                                        Toast.LENGTH_SHORT
                                                    ).show()
                                                }
                                            }
                                        }
                                    },
                                    enabled = isEligibleForDelete && !isDeleting,
                                    modifier = Modifier.height(mm.v(10.0f)),
                                    shape = RoundedCornerShape(mm.v(1.5f)),
                                    colors = ButtonDefaults.buttonColors(
                                        containerColor = if (isConfirming) crimson else Color(0xFF2B3442),
                                        disabledContainerColor = Color(0xFF1E242D),
                                        contentColor = Color.White,
                                        disabledContentColor = Color(0xFF5F6B7A)
                                    ),
                                    contentPadding = PaddingValues(horizontal = mm.h(2.0f), vertical = 0.dp)
                                ) {
                                    Text(
                                        text = when {
                                            isDeleting -> "..."
                                            isConfirming -> "CONFIRM"
                                            else -> "DEL"
                                        },
                                        fontSize = 13.sp,
                                        fontWeight = FontWeight.ExtraBold,
                                        maxLines = 1
                                    )
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun StorageStatTile(
    label: String,
    value: String,
    accent: Color,
    cardBg: Color,
    modifier: Modifier = Modifier
) {
    val mm = rememberMmScaler()
    Column(
        modifier = modifier
            .clip(RoundedCornerShape(mm.v(1.4f)))
            .background(cardBg)
            .border(1.dp, Color(0xFF2B3442), RoundedCornerShape(mm.v(1.4f)))
            .padding(horizontal = mm.h(1.6f), vertical = mm.v(1.0f))
    ) {
        Text(
            text = label,
            color = Color(0xFF8C96A6),
            fontSize = 10.sp,
            fontWeight = FontWeight.Bold,
            maxLines = 1
        )
        Spacer(modifier = Modifier.height(2.dp))
        Text(
            text = value,
            color = accent,
            fontSize = 14.sp,
            fontWeight = FontWeight.ExtraBold,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis
        )
    }
}

@Composable
private fun ClipDialogActionButton(
    label: String,
    container: Color,
    modifier: Modifier = Modifier,
    onClick: () -> Unit
) {
    val mm = rememberMmScaler()
    Button(
        onClick = onClick,
        modifier = modifier,
        shape = RoundedCornerShape(mm.v(1.5f)),
        colors = ButtonDefaults.buttonColors(containerColor = container),
        contentPadding = PaddingValues(horizontal = mm.h(2.0f), vertical = 0.dp)
    ) {
        Text(
            text = label,
            color = if (container == Color(0xFFFFD100)) Color.Black else Color.White,
            fontSize = 13.sp,
            fontWeight = FontWeight.ExtraBold,
            maxLines = 1
        )
    }
}

private fun resolveLockedClipFile(context: Context, clipName: String): File? {
    val sdRoot = OemSystemBridge.resolveExternalSdRoot(context) ?: return null
    val clipFile = File(File(File(sdRoot, "DCIM"), "LockVideo"), clipName)
    return clipFile.takeIf { it.exists() && it.isFile }
}

private fun openLockedClip(
    context: Context,
    clip: DvrClipMeta
) {
    val openedWithProvider = runCatching {
        val clipFile = resolveLockedClipFile(context, clip.name) ?: return@runCatching false
        val uri = FileProvider.getUriForFile(
            context,
            "${context.packageName}.fileprovider",
            clipFile
        )
        val intent = Intent(Intent.ACTION_VIEW).apply {
            setDataAndType(uri, "video/*")
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        context.startActivity(intent)
        true
    }.getOrDefault(false)

    if (!openedWithProvider && !OemDvrBridge.openVideoBrowser(context)) {
        Toast.makeText(context, "No video player available", Toast.LENGTH_SHORT).show()
    }
}

private fun formatClipAge(lastModifiedMs: Long, nowMs: Long): String {
    if (lastModifiedMs <= 0L) return "Unknown age"
    val diffSec = ((nowMs - lastModifiedMs) / 1000L).coerceAtLeast(0L)
    return when {
        diffSec < 60L -> "${diffSec}s ago"
        diffSec < 3600L -> "${diffSec / 60L}m ago"
        diffSec < 86_400L -> "${diffSec / 3600L}h ago"
        else -> "${diffSec / 86_400L}d ago"
    }
}
