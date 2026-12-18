package com.motogeek.telemetry.data.local

import androidx.room.Entity
import androidx.room.PrimaryKey

/** Persisted Google Drive resumable upload session state for a local locked DVR clip. */
@Entity(tableName = "dvr_drive_upload_sessions")
data class DvrDriveUploadSessionEntity(
    @PrimaryKey
    val localPath: String,
    val sessionUri: String,
    val fileSize: Long,
    val confirmedOffset: Long,
    val createdAtMs: Long
)
