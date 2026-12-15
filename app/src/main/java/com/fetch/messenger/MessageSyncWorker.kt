package com.fetch.messenger

import android.content.Context
import androidx.work.CoroutineWorker
import androidx.work.WorkerParameters
import kotlinx.coroutines.CancellationException

class MessageSyncWorker(
    appContext: Context,
    params: WorkerParameters
) : CoroutineWorker(appContext, params) {
    override suspend fun doWork(): Result {
        if (MessageSyncRuntime.isForeground) return Result.success()
        val identityRepository = IdentityRepository(applicationContext)
        val contactStore = ContactStore(applicationContext)
        val messageStore = MessageStore(applicationContext, identityRepository)
        val relayService = NostrRelayService(
            applicationContext,
            identityRepository,
            contactStore,
            messageStore
        )
        return try {
            relayService.syncOnce()
            Result.success()
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            Result.retry()
        } finally {
            relayService.close()
        }
    }
}
