package com.fetch.core.model

enum class IntroLength { FULL, SHORT, OFF }
enum class BubbleStyle { ROUNDED, SHARP, MINIMAL }
enum class Density { COMPACT, COMFORTABLE }
/** How sharp our camera and screen are sent. AUTO follows what the connection can carry. */
enum class CallQuality(val label: String, val height: Int) { AUTO("Auto", 1080), LOW("360p", 360), MEDIUM("720p", 720), HIGH("1080p", 1080) }
enum class ConnectionMode { ALWAYS_ON, ECONOMY }

/** Where the one button of a call sits. Its menu opens towards the free side. */
enum class CallSide(val label: String) { LEFT("Left"), MIDDLE("Middle"), RIGHT("Right") }

/** How that button turns into the menu. */
enum class Unfold(val label: String) { GLITCH("Glitch"), SHATTER("Shatter"), DROP("Drop"), FAN("Fan"), CRT("CRT") }

/** How dark the dark is. */
enum class Tone { BLACK, GRAPHITE, MIDNIGHT }

data class AppSettings(
    val accent: Long = 0xFFEDEDEDL,
    /** Second colour: our own bubbles run from [accent] to it. 0 for a plain one. */
    val accent2: Long = 0,
    val tone: Tone = Tone.BLACK,
    /** Percent of the normal text size. */
    val textScale: Int = 100,
    /** Moving pictures, frames and effects on profiles. Off means they stand still. */
    val motion: Boolean = true,
    /** What reactions do to a message in the open chat. Only for those who want it. */
    val reactionScenes: Boolean = false,
    /** Rooms use their server's colours and background unless we picked our own. */
    val serverLooks: Boolean = true,
    /** What moves behind the whole app, by its key. Percent of its usual strength and speed; no speed means it stands still. */
    val scene: String = "space",
    val sceneStrength: Int = 100,
    val sceneSpeed: Int = 100,
    /** In our accent instead of the scene's own colours. */
    val sceneTinted: Boolean = false,
    /** How dark the frames under text are while a scene moves behind them, in percent. */
    val plate: Int = 85,
    val bubbleStyle: BubbleStyle = BubbleStyle.ROUNDED,
    val density: Density = Density.COMFORTABLE,
    val crtEffect: Boolean = false,
    val grain: Boolean = true,
    val introLength: IntroLength = IntroLength.FULL,
    val introSound: Boolean = true,
    /** A buzz each time the skull laughs. */
    val introVibration: Boolean = true,
    val sendReadReceipts: Boolean = true,
    val sendTyping: Boolean = true,
    val shareOnline: Boolean = true,
    val shareLastSeen: Boolean = true,
    val screenshotNotice: Boolean = true,
    /** Look up the page behind a link we send and put what it says into the message. */
    val linkPreviews: Boolean = true,
    val defaultDisappearingSeconds: Long = 0,
    val appLockEnabled: Boolean = false,
    val appLockBiometric: Boolean = false,
    val appLockDelaySeconds: Long = 0,
    val panicPinEnabled: Boolean = false,
    val connectionMode: ConnectionMode = ConnectionMode.ALWAYS_ON,
    val notificationsEnabled: Boolean = true,
    val notificationPreview: Boolean = false,
    val relays: List<String> = DEFAULT_RELAYS,
    val blossomServer: String = "https://nostr.download",
    val globalChatBackground: String? = null,
    val callQuality: CallQuality = CallQuality.AUTO,
    val callSide: CallSide = CallSide.MIDDLE,
    val callUnfold: Unfold = Unfold.GLITCH,
    /** One button that bursts into the others. Off means that all of them stand there from the start. */
    val callFold: Boolean = false,
    /** Calls start with the menu open. Null leaves it to the device: a computer has room for it, a phone doesn't. */
    val callOpen: Boolean? = null,
    /** Tells phones their public address so they can find each other. */
    val stunServers: List<String> = DEFAULT_STUN,
    /** Our own relay for calls, for networks where phones can't reach each other. The password lives in the key vault. */
    val turnUrl: String = "",
    val turnUser: String = "",
    /** Send calls only through the TURN server, so the other side never sees our address. */
    val hideAddress: Boolean = false,
    /** Hand files on to other people in a chat only over Wi-Fi. */
    val shareOnWifi: Boolean = true,
    /** Ask GitHub now and then whether there is a newer version, and load it. */
    val checkUpdates: Boolean = true,
    /** Minutes from "Next time" until Fetch asks about a new version again. */
    val updateAgain: Int = 30,
    /** Sound others hear when we walk into a voice room: a clip's id, or empty for none. */
    val entrance: String = "",
    /** Hear other people's entrance sounds and soundboard. */
    val hearEntrances: Boolean = true,
    val hearBoard: Boolean = true,
) {
    companion object {
        val TEXT_SCALES = 90..130
        val SCENE_STRENGTHS = 20..160
        val SCENE_SPEEDS = 0..200
        val PLATES = 50..100
        val DEFAULT_STUN = listOf("stun:stun.cloudflare.com:3478", "stun:stun.l.google.com:19302")
        val DEFAULT_RELAYS = listOf(
            "wss://relay.damus.io",
            "wss://nos.lol",
            "wss://relay.primal.net",
            "wss://relay.nostr.band",
            "wss://offchain.pub",
            "wss://nostr.mom",
        )
        val DISAPPEARING_OPTIONS = listOf(0L, 30L, 300L, 3600L, 8 * 3600L, 86400L, 7 * 86400L)
    }
}
