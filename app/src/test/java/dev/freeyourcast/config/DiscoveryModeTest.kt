package dev.freeyourcast.config

import org.junit.Assert.assertEquals
import org.junit.Test

class DiscoveryModeTest {

    @Test
    fun `valor ACTIVE gravado por versoes anteriores volta a passivo`() {
        assertEquals(DiscoveryMode.PASSIVE, DiscoveryMode.fromRaw("ACTIVE"))
    }

    @Test
    fun `ausencia de valor e passiva`() {
        assertEquals(DiscoveryMode.PASSIVE, DiscoveryMode.fromRaw(null))
    }
}
