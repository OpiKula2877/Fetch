package com.fetch.core.call

import com.fetch.core.model.CallQuality
import org.junit.Assert.assertEquals
import org.junit.Test

class QualityTest {
    @Test fun autoClimbsOnlyAfterSteadyRoom() {
        val l = QualityLadder()
        assertEquals(Tier.P360, l.next(CallQuality.AUTO, 3_000, 1))
        assertEquals(Tier.P360, l.next(CallQuality.AUTO, 3_000, 1))
        assertEquals(Tier.P360, l.next(CallQuality.AUTO, 750, 1)) // resets the count
        assertEquals(Tier.P360, l.next(CallQuality.AUTO, 3_000, 1))
        assertEquals(Tier.P360, l.next(CallQuality.AUTO, 3_000, 1))
        assertEquals(Tier.P540, l.next(CallQuality.AUTO, 3_000, 1))
    }

    @Test fun autoReachesTheTopAndDropsAtOnce() {
        val l = QualityLadder()
        repeat(QualityLadder.CLIMB * 3) { l.next(CallQuality.AUTO, 9_000, 1) }
        assertEquals(Tier.P1080, l.tier)
        assertEquals(Tier.P360, l.next(CallQuality.AUTO, 500, 1))
        assertEquals(Tier.P180, l.next(CallQuality.AUTO, 60, 1))
    }

    @Test fun noEstimateKeepsTheStep() = assertEquals(Tier.P360, QualityLadder().next(CallQuality.AUTO, null, 1))

    @Test fun fixedSettingIsHonouredForOnePerson() {
        assertEquals(Tier.P1080, QualityLadder().next(CallQuality.HIGH, 100, 1))
        assertEquals(Tier.P720, QualityLadder().next(CallQuality.MEDIUM, null, 2))
        assertEquals(Tier.P360, QualityLadder().next(CallQuality.LOW, 9_000, 1))
    }

    @Test fun moreReceiversMeanSmallerPictures() {
        assertEquals(Tier.P720, QualityLadder.ceiling(CallQuality.HIGH, 2))
        assertEquals(Tier.P540, QualityLadder.ceiling(CallQuality.AUTO, 4))
        assertEquals(Tier.P360, QualityLadder.ceiling(CallQuality.HIGH, 7))
    }
}
