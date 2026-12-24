package com.fetch.core.data

import com.fetch.core.datastore.SettingsStore
import com.fetch.core.model.Release
import com.fetch.core.model.UpdateState
import com.fetch.core.protocol.Releases
import com.fetch.windows.Updates
import kotlinx.coroutines.flow.StateFlow
import javax.inject.Inject
import javax.inject.Singleton

/** New versions as one account sees them. There is one Fetch on the computer, so all of this is shared; only whether to look is up to the account. */
@Singleton
class UpdateRepository @Inject constructor(private val settings: SettingsStore) {
    val state: StateFlow<UpdateState> = Updates.state
    val later: StateFlow<String?> = Updates.later
    val installed: String get() = Updates.installed

    fun leaveForLater(version: String) = Updates.leaveForLater(version)
    fun unannounced(): Release? = Updates.unannounced()
    fun announced(version: String) = Updates.announced(version)
    /** Windows has no question of its own. */
    fun ask() = Unit

    suspend fun check(now: Boolean, atLeast: Long = Releases.IN_BACKGROUND) { if (now || settings.current().checkUpdates) Updates.check(now, atLeast) }
    suspend fun install(r: Release) = Updates.install(r)
}
