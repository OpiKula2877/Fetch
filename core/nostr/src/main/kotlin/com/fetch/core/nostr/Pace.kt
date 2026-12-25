package com.fetch.core.nostr

/**
 * How many relays a device stays connected to. Every open connection wakes a sleeping phone about once a minute,
 * because relays ask whether we are still there.
 *
 * Whoever has a lot to send reaches three of the relays that work, not all of them. So a phone that keeps all but two
 * is always reached. With few relays two such phones could miss each other, unless one of them keeps three.
 */
enum class Pace {
    /** Somebody looks at the app, or talks. */
    ALL,
    /** Others depend on this phone: it hosts a server, or a computer works through it. */
    BUSY,
    /** In a pocket. */
    QUIET;

    /** How many of [up] working relays are kept. */
    fun keeps(up: Int): Int = when (this) {
        ALL -> up
        BUSY -> minOf(up, maxOf(3, up - 2))
        QUIET -> minOf(up, maxOf(2, up - 2))
    }
}

data class PoolTiming(
    /** How often every connection is asked for a sign of life. */
    val probe: Long = 45_000,
    val quietProbe: Long = 4 * 60_000L,
    /** Silence after such a question means that the line is dead. */
    val answer: Long = 15_000,
    /** The least time that resting relays stay connected when they are visited, and the most to wait for slow ones. */
    val visit: Long = 4_000,
    val visitMost: Long = 20_000,
    /** After a message was sent: there may be more. */
    val linger: Long = 30_000,
    /** How often the resting relays are visited. */
    val round: Long = 15 * 60_000L,
    /** Pauses between attempts to connect: they double from the first to the longest. */
    val first: Long = 1_000,
    val most: Long = 5 * 60_000L,
    /** How far back a relay is asked again after a break. Senders date their events up to ten minutes back, and may be late. */
    val lookBack: Long = 3_600,
    /** Once in a while everything is asked for, for the sake of what was sent very late. */
    val whole: Long = 6 * 3_600_000L,
    /**
     * After so long without a word from any relay everything is asked for as well. Somebody without a signal may have
     * written hours ago and sent it only now, under the old date.
     */
    val blind: Long = 10 * 60_000L,
    /** A relay that knew something the others didn't is kept this long. */
    val trust: Long = 24 * 3_600_000L,
)
