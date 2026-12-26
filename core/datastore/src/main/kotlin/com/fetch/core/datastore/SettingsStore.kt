package com.fetch.core.datastore

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.MutablePreferences
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.intPreferencesKey
import androidx.datastore.preferences.core.longPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import com.fetch.core.model.AppSettings
import com.fetch.core.model.BubbleStyle
import com.fetch.core.model.ConnectionMode
import com.fetch.core.model.Density
import com.fetch.core.model.IntroLength
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import javax.inject.Inject
import javax.inject.Singleton

private val Context.store: DataStore<Preferences> by preferencesDataStore(name = "fetch_settings")

@Singleton
class SettingsStore @Inject constructor(@ApplicationContext private val context: Context) {

    val settings: Flow<AppSettings> = context.store.data.map(::read)

    suspend fun current(): AppSettings = settings.first()

    suspend fun update(transform: (AppSettings) -> AppSettings) {
        context.store.edit { prefs -> write(prefs, transform(read(prefs))) }
    }

    val lastSync: Flow<Long> = context.store.data.map { it[LAST_SYNC] ?: 0L }

    suspend fun setLastSync(at: Long) {
        context.store.edit { if ((it[LAST_SYNC] ?: 0L) < at) it[LAST_SYNC] = at }
    }

    suspend fun clear() {
        context.store.edit { it.clear() }
    }

    private fun read(p: Preferences): AppSettings {
        val d = AppSettings()
        return AppSettings(
            accent = p[ACCENT] ?: d.accent,
            accent2 = p[ACCENT2] ?: d.accent2,
            tone = p[TONE].enumOr(d.tone),
            textScale = (p[TEXT_SCALE] ?: d.textScale).coerceIn(AppSettings.TEXT_SCALES),
            motion = p[MOTION] ?: d.motion,
            reactionScenes = p[REACTION_SCENES] ?: d.reactionScenes,
            serverLooks = p[SERVER_LOOKS] ?: d.serverLooks,
            bubbleStyle = p[BUBBLE].enumOr(d.bubbleStyle),
            density = p[DENSITY].enumOr(d.density),
            crtEffect = p[CRT] ?: d.crtEffect,
            grain = p[GRAIN] ?: d.grain,
            introLength = p[INTRO].enumOr(d.introLength),
            introSound = p[INTRO_SOUND] ?: d.introSound,
            introVibration = p[INTRO_VIBRATION] ?: d.introVibration,
            sendReadReceipts = p[READ_RECEIPTS] ?: d.sendReadReceipts,
            sendTyping = p[TYPING] ?: d.sendTyping,
            shareOnline = p[ONLINE] ?: d.shareOnline,
            shareLastSeen = p[LAST_SEEN] ?: d.shareLastSeen,
            screenshotNotice = p[SCREENSHOT] ?: d.screenshotNotice,
            defaultDisappearingSeconds = p[DISAPPEARING] ?: d.defaultDisappearingSeconds,
            appLockEnabled = p[LOCK] ?: d.appLockEnabled,
            appLockBiometric = p[LOCK_BIO] ?: d.appLockBiometric,
            appLockDelaySeconds = p[LOCK_DELAY] ?: d.appLockDelaySeconds,
            panicPinEnabled = p[PANIC] ?: d.panicPinEnabled,
            connectionMode = p[CONNECTION].enumOr(d.connectionMode),
            notificationsEnabled = p[NOTIFY] ?: d.notificationsEnabled,
            notificationPreview = p[NOTIFY_PREVIEW] ?: d.notificationPreview,
            relays = p[RELAYS]?.split('\n')?.filter { it.isNotBlank() } ?: d.relays,
            blossomServer = p[BLOSSOM] ?: d.blossomServer,
            globalChatBackground = p[BACKGROUND],
            callQuality = p[CALL_QUALITY].enumOr(d.callQuality),
            callSide = p[CALL_SIDE].enumOr(d.callSide),
            callUnfold = p[CALL_UNFOLD].enumOr(d.callUnfold),
            callFold = p[CALL_FOLD] ?: d.callFold,
            callOpen = p[CALL_OPEN],
            scene = p[SCENE] ?: d.scene,
            sceneStrength = (p[SCENE_STRENGTH] ?: d.sceneStrength).coerceIn(AppSettings.SCENE_STRENGTHS),
            sceneSpeed = (p[SCENE_SPEED] ?: d.sceneSpeed).coerceIn(AppSettings.SCENE_SPEEDS),
            sceneTinted = p[SCENE_TINTED] ?: d.sceneTinted,
            plate = (p[PLATE] ?: d.plate).coerceIn(AppSettings.PLATES),
            stunServers = p[STUN]?.split('\n')?.filter { it.isNotBlank() } ?: d.stunServers,
            turnUrl = p[TURN_URL] ?: d.turnUrl,
            turnUser = p[TURN_USER] ?: d.turnUser,
            hideAddress = p[HIDE_ADDRESS] ?: d.hideAddress,
            shareOnWifi = p[SHARE_ON_WIFI] ?: d.shareOnWifi,
            linkPreviews = p[LINK_PREVIEWS] ?: d.linkPreviews,
            checkUpdates = p[CHECK_UPDATES] ?: d.checkUpdates,
            updateAgain = p[UPDATE_AGAIN] ?: d.updateAgain,
            entrance = p[ENTRANCE] ?: d.entrance,
            hearEntrances = p[HEAR_ENTRANCES] ?: d.hearEntrances,
            hearBoard = p[HEAR_BOARD] ?: d.hearBoard,
        )
    }

    private fun write(p: MutablePreferences, s: AppSettings) {
        p[ACCENT] = s.accent
        p[ACCENT2] = s.accent2
        p[TONE] = s.tone.name
        p[TEXT_SCALE] = s.textScale
        p[MOTION] = s.motion
        p[REACTION_SCENES] = s.reactionScenes
        p[SERVER_LOOKS] = s.serverLooks
        p[BUBBLE] = s.bubbleStyle.name
        p[DENSITY] = s.density.name
        p[CRT] = s.crtEffect
        p[GRAIN] = s.grain
        p[INTRO] = s.introLength.name
        p[INTRO_SOUND] = s.introSound
        p[INTRO_VIBRATION] = s.introVibration
        p[READ_RECEIPTS] = s.sendReadReceipts
        p[TYPING] = s.sendTyping
        p[ONLINE] = s.shareOnline
        p[LAST_SEEN] = s.shareLastSeen
        p[SCREENSHOT] = s.screenshotNotice
        p[DISAPPEARING] = s.defaultDisappearingSeconds
        p[LOCK] = s.appLockEnabled
        p[LOCK_BIO] = s.appLockBiometric
        p[LOCK_DELAY] = s.appLockDelaySeconds
        p[PANIC] = s.panicPinEnabled
        p[CONNECTION] = s.connectionMode.name
        p[NOTIFY] = s.notificationsEnabled
        p[NOTIFY_PREVIEW] = s.notificationPreview
        p[RELAYS] = s.relays.joinToString("\n")
        p[BLOSSOM] = s.blossomServer
        p[CALL_QUALITY] = s.callQuality.name
        p[CALL_SIDE] = s.callSide.name
        p[CALL_UNFOLD] = s.callUnfold.name
        p[CALL_FOLD] = s.callFold
        s.callOpen?.let { p[CALL_OPEN] = it } ?: p.remove(CALL_OPEN)
        p[SCENE] = s.scene
        p[SCENE_STRENGTH] = s.sceneStrength
        p[SCENE_SPEED] = s.sceneSpeed
        p[SCENE_TINTED] = s.sceneTinted
        p[PLATE] = s.plate
        p[STUN] = s.stunServers.joinToString("\n")
        p[TURN_URL] = s.turnUrl
        p[TURN_USER] = s.turnUser
        p[HIDE_ADDRESS] = s.hideAddress
        p[SHARE_ON_WIFI] = s.shareOnWifi
        p[LINK_PREVIEWS] = s.linkPreviews
        p[CHECK_UPDATES] = s.checkUpdates
        p[UPDATE_AGAIN] = s.updateAgain
        p[ENTRANCE] = s.entrance
        p[HEAR_ENTRANCES] = s.hearEntrances
        p[HEAR_BOARD] = s.hearBoard
        val bg = s.globalChatBackground
        if (bg != null) p[BACKGROUND] = bg else p.remove(BACKGROUND)
    }

    private inline fun <reified T : Enum<T>> String?.enumOr(default: T): T =
        this?.let { v -> enumValues<T>().firstOrNull { it.name == v } } ?: default

    private companion object {
        val ACCENT = longPreferencesKey("accent")
        val ACCENT2 = longPreferencesKey("accent2")
        val TONE = stringPreferencesKey("tone")
        val TEXT_SCALE = intPreferencesKey("text_scale")
        val MOTION = booleanPreferencesKey("motion")
        val REACTION_SCENES = booleanPreferencesKey("reaction_scenes")
        val SERVER_LOOKS = booleanPreferencesKey("server_looks")
        val BUBBLE = stringPreferencesKey("bubble")
        val DENSITY = stringPreferencesKey("density")
        val CRT = booleanPreferencesKey("crt")
        val GRAIN = booleanPreferencesKey("grain")
        val INTRO = stringPreferencesKey("intro")
        val INTRO_SOUND = booleanPreferencesKey("intro_sound")
        val INTRO_VIBRATION = booleanPreferencesKey("intro_vibration")
        val READ_RECEIPTS = booleanPreferencesKey("read_receipts")
        val TYPING = booleanPreferencesKey("typing")
        val ONLINE = booleanPreferencesKey("online")
        val LAST_SEEN = booleanPreferencesKey("last_seen")
        val SCREENSHOT = booleanPreferencesKey("screenshot")
        val DISAPPEARING = longPreferencesKey("disappearing")
        val LOCK = booleanPreferencesKey("lock")
        val LOCK_BIO = booleanPreferencesKey("lock_bio")
        val LOCK_DELAY = longPreferencesKey("lock_delay")
        val PANIC = booleanPreferencesKey("panic")
        val CONNECTION = stringPreferencesKey("connection")
        val NOTIFY = booleanPreferencesKey("notify")
        val NOTIFY_PREVIEW = booleanPreferencesKey("notify_preview")
        val RELAYS = stringPreferencesKey("relays")
        val BLOSSOM = stringPreferencesKey("blossom")
        val BACKGROUND = stringPreferencesKey("background")
        val CALL_QUALITY = stringPreferencesKey("call_quality")
        val CALL_SIDE = stringPreferencesKey("call_side")
        val CALL_UNFOLD = stringPreferencesKey("call_unfold")
        val CALL_FOLD = booleanPreferencesKey("call_fold")
        val CALL_OPEN = booleanPreferencesKey("call_open")
        val SCENE = stringPreferencesKey("scene")
        val SCENE_STRENGTH = intPreferencesKey("scene_strength")
        val SCENE_SPEED = intPreferencesKey("scene_speed")
        val SCENE_TINTED = booleanPreferencesKey("scene_tinted")
        val PLATE = intPreferencesKey("plate")
        val STUN = stringPreferencesKey("stun")
        val TURN_URL = stringPreferencesKey("turn_url")
        val TURN_USER = stringPreferencesKey("turn_user")
        val HIDE_ADDRESS = booleanPreferencesKey("hide_address")
        val SHARE_ON_WIFI = booleanPreferencesKey("share_on_wifi")
        val LINK_PREVIEWS = booleanPreferencesKey("link_previews")
        val CHECK_UPDATES = booleanPreferencesKey("check_updates")
        val UPDATE_AGAIN = intPreferencesKey("update_again")
        val ENTRANCE = stringPreferencesKey("entrance")
        val HEAR_ENTRANCES = booleanPreferencesKey("hear_entrances")
        val HEAR_BOARD = booleanPreferencesKey("hear_board")
        val LAST_SYNC = longPreferencesKey("last_sync")
    }
}
