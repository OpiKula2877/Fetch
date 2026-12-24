package com.fetch.core.link

import com.fetch.core.model.AppSettings
import com.fetch.core.protocol.PrefsW

/** The settings that belong to the account. How Fetch looks, sounds and locks is up to each device. */
fun AppSettings.shared(turnPassword: String) = PrefsW(
    sendReadReceipts, sendTyping, shareOnline, shareLastSeen, screenshotNotice, defaultDisappearingSeconds,
    relays, blossomServer, stunServers, turnUrl, turnUser, turnPassword, hideAddress, entrance,
)

fun AppSettings.with(p: PrefsW) = copy(
    sendReadReceipts = p.receipts, sendTyping = p.typing, shareOnline = p.online, shareLastSeen = p.lastSeen, screenshotNotice = p.screenshots,
    defaultDisappearingSeconds = p.disappearing, relays = p.relays.ifEmpty { relays }, blossomServer = p.media, stunServers = p.stun,
    turnUrl = p.turn, turnUser = p.turnUser, hideAddress = p.hide && p.turn.isNotEmpty(), entrance = p.entrance,
)
