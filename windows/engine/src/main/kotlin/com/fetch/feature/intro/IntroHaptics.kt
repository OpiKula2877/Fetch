package com.fetch.feature.intro

import android.content.Context

/** Nothing to buzz in a computer. */
internal class IntroHaptics(context: Context) {
    fun onFrame(elapsed: Long, tl: Timeline) = Unit
    fun stop() = Unit

    companion object {
        /** How many laughs have started by [elapsed]. */
        fun dueLaughs(elapsed: Long, tl: Timeline): Int = tl.laughTimes().count { it <= elapsed }
    }
}
