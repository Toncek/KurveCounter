package com.motogeek.telemetry.worker

import android.content.Context
import android.util.Log
import androidx.work.CoroutineWorker
import androidx.work.WorkerParameters
import com.google.api.client.googleapis.extensions.android.gms.auth.GoogleAuthIOException
import com.google.api.client.googleapis.extensions.android.gms.auth.UserRecoverableAuthIOException
import com.google.api.client.http.HttpResponseException
import com.motogeek.telemetry.domain.backup.GoogleAuthManager
import com.motogeek.telemetry.domain.sync.*
import com.motogeek.telemetry.service.TelemetryForegroundService
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import java.io.IOException

class GarageSyncWorker(context: Context, params: WorkerParameters) : CoroutineWorker(context, params) {
    override suspend fun doWork(): Result {
        val email = inputData.getString("account") ?: run {
            Log.w(TAG, "Skipping sync: missing account input")
            return Result.failure()
        }
        if (TelemetryForegroundService.state.value.isRiding) {
            Log.i(TAG, "Deferring Google Drive sync while ride recording is active")
            return Result.retry()
        }
        if (GoogleAuthManager(applicationContext).getSignedInAccount()?.email != email) {
            Log.i(TAG, "Skipping sync: signed-in account does not match worker input")
            return Result.success()
        }
        val mode = inputData.getString(DriveSyncScheduler.KEY_SYNC_MODE)
            ?.let { raw -> runCatching { SyncMode.valueOf(raw) }.getOrNull() }
            ?: SyncMode.QUICK
        Log.i(TAG, "Starting Google Drive sync (mode=$mode, attempt=$runAttemptCount)")
        DriveSyncScheduler.report(DriveSyncStatus(email, DriveSyncPhase.SYNCING))
        return try {
            DriveSyncManager(applicationContext).sync(email, mode)
            DriveSyncScheduler.report(DriveSyncStatus(email, DriveSyncPhase.SYNCED))
            Log.i(TAG, "Google Drive sync completed")
            Result.success()
        } catch (e: CancellationException) {
            Log.w(TAG, "Google Drive sync cancelled")
            throw e
        } catch (e: SyncAccountChangedException) {
            Log.w(TAG, "Google Drive sync stopped: account changed")
            Result.success()
        } catch (e: SyncAccountMismatchException) {
            Log.w(TAG, "Google Drive sync failed: account mismatch")
            if (GoogleAuthManager(applicationContext).getSignedInAccount()?.email == email) {
                DriveSyncScheduler.report(DriveSyncStatus(email, DriveSyncPhase.ACCOUNT_MISMATCH, e.message))
            }
            Result.failure()
        } catch (e: UserRecoverableAuthIOException) {
            Log.w(TAG, "Google Drive sync requires user authorization")
            currentCoroutineContext().ensureActive()
            if (GoogleAuthManager(applicationContext).getSignedInAccount()?.email != email) return Result.success()
            DriveSyncScheduler.report(DriveSyncStatus(email, DriveSyncPhase.NEEDS_PERMISSION,
                "Allow Google Drive access to sync your devices.", e.intent))
            Result.failure()
        } catch (e: GoogleAuthIOException) {
            Log.w(TAG, "Google Drive sync OAuth error (${e.cause?.javaClass?.simpleName ?: "unknown"})")
            currentCoroutineContext().ensureActive()
            if (GoogleAuthManager(applicationContext).getSignedInAccount()?.email != email) return Result.success()
            DriveSyncScheduler.report(
                DriveSyncStatus(
                    email,
                    DriveSyncPhase.ERROR,
                    "Google Drive OAuth rejected for this build's signing key (${e.cause?.message ?: "UNKNOWN"}). Register this build's SHA-1 in Google Cloud Console or install the release build."
                )
            )
            Result.failure()
        } catch (e: Exception) {
            val statusCode = (e as? HttpResponseException)?.statusCode
            val retryable = when (e) {
                is HttpResponseException -> e.statusCode == 408 || e.statusCode == 429 || e.statusCode >= 500
                is IOException -> true
                else -> false
            }
            Log.w(
                TAG,
                "Google Drive sync error (${e.javaClass.simpleName}${if (statusCode != null) ", http=$statusCode" else ""}, retryable=$retryable)"
            )
            currentCoroutineContext().ensureActive()
            if (GoogleAuthManager(applicationContext).getSignedInAccount()?.email != email) return Result.success()
            DriveSyncScheduler.report(DriveSyncStatus(email,
                if (retryable) DriveSyncPhase.WAITING else DriveSyncPhase.ERROR,
                if (e is SyncRideInProgressException) e.message
                else if (retryable) "Sync will retry when Google Drive is reachable." else e.message ?: "Google Drive sync failed."))
            if (retryable) Result.retry() else Result.failure()
        }
    }

    companion object {
        private const val TAG = "GarageSyncWorker"
    }
}
