package com.fetch.feature.settings

import org.junit.Assert.assertEquals
import org.junit.Test

class RelayErrorTest {
    @Test fun `errors seen on real relays read as plain English`() {
        assertEquals("relay is down (server error)", friendlyRelayError("Expected HTTP 101 response but was '503 Service Unavailable'"))
        assertEquals(
            "unreachable, timed out",
            friendlyRelayError("failed to connect to relay.nostr.band/95.216.33.150 (port 443) from /10.0.2.16 (port 40718) after 10000ms"),
        )
        assertEquals("rate limited, backing off", friendlyRelayError("rate-limited: you are noting too much"))
        assertEquals("address not found", friendlyRelayError("java.net.UnknownHostException: Unable to resolve host"))
        assertEquals("can't connect", friendlyRelayError("something odd"))
    }
}
