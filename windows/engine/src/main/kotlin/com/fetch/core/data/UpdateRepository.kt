package com.fetch.core.data

import com.fetch.core.datastore.SettingsStore
import com.fetch.core.model.UpdateState
import com.fetch.core.protocol.Releases
import com.fetch.windows.Updates
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.map
import javax.inject.Inject
import javax.inject.Singleton

/** New versions as one account sees them. There is one Fetch on the computer, so all of this is shared; only whether to look is up to the account. */
@Singleton
class UpdateRepository @Inject constructor(private val settings: SettingsStore) {
    val state: StateFlow<UpdateState> = Updates.state
    val shown: Flow<UpdateState?> = Updates.shown(settings.settings.map { it.updateAgain })
    val installed: String get() = Updates.installed

    fun askLater() = Updates.askLater()
    /** Whether a card in the corner should ask now. */
    suspend fun due(): Boolean = Updates.due(settings.current().updateAgain)
    fun told() = Updates.told()
    /** Windows has no question of its own. */
    fun ask() = Unit

    suspend fun check(now: Boolean, atLeast: Long = Releases.IN_BACKGROUND) { if (now || settings.current().checkUpdates) Updates.check(now, atLeast) }
    fun install() = Updates.install()
}
