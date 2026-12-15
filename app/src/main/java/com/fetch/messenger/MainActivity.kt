package com.fetch.messenger

import android.content.Intent
import android.net.Uri
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent

class MainActivity : ComponentActivity() {
    private val identityRepository by lazy { IdentityRepository(applicationContext) }
    private val contactStore by lazy { ContactStore(applicationContext) }
    private val messageStore by lazy { MessageStore(applicationContext, identityRepository) }
    private val relayService by lazy {
        NostrRelayService(applicationContext, identityRepository, contactStore, messageStore)
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        MessageSyncScheduler.ensurePeriodic(applicationContext)
        setContent {
            FetchTheme {
                FetchApp(
                    repository = identityRepository,
                    contactStore = contactStore,
                    messageStore = messageStore,
                    relayService = relayService,
                    onTakePhotoPermission = { uri ->
                        runCatching {
                            contentResolver.takePersistableUriPermission(
                                uri,
                                Intent.FLAG_GRANT_READ_URI_PERMISSION
                            )
                        }
                    }
                )
            }
        }
    }

    override fun onResume() {
        super.onResume()
        MessageSyncRuntime.setForeground(true)
        MessageSyncScheduler.enqueueImmediate(applicationContext)
        relayService.start()
    }

    override fun onPause() {
        MessageSyncRuntime.setForeground(false)
        relayService.stop()
        super.onPause()
    }

    override fun onDestroy() {
        relayService.close()
        super.onDestroy()
    }
}
