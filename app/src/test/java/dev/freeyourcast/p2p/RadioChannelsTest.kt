package dev.freeyourcast.p2p

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class RadioChannelsTest {

    @Test
    fun `2_4 GHz comum vira o canal esperado`() {
        assertEquals(1, RadioChannels.frequencyMhzToChannel(2412))
        assertEquals(6, RadioChannels.frequencyMhzToChannel(2437))
        assertEquals(11, RadioChannels.frequencyMhzToChannel(2462))
        assertEquals(14, RadioChannels.frequencyMhzToChannel(2484))
    }

    @Test
    fun `5 GHz vira o canal esperado`() {
        assertEquals(36, RadioChannels.frequencyMhzToChannel(5180))
        assertEquals(44, RadioChannels.frequencyMhzToChannel(5220))
        assertEquals(149, RadioChannels.frequencyMhzToChannel(5745))
    }

    @Test
    fun `frequencia desconhecida nao vira canal`() {
        assertNull(RadioChannels.frequencyMhzToChannel(0))
        assertNull(RadioChannels.frequencyMhzToChannel(900))
    }

    @Test
    fun `canal vira frequencia no sentido inverso`() {
        for (channel in 1..13) {
            assertEquals(
                "canal $channel (2,4 GHz)",
                RadioChannels.frequencyMhzToChannel(RadioChannels.channelToFrequencyMhz(channel)!!),
                channel,
            )
        }
        assertEquals(5180, RadioChannels.channelToFrequencyMhz(36))
        assertEquals(5745, RadioChannels.channelToFrequencyMhz(149))
    }

    @Test
    fun `canal invalido nao vira frequencia`() {
        assertNull(RadioChannels.channelToFrequencyMhz(0))
        assertNull(RadioChannels.channelToFrequencyMhz(15))
        assertNull(RadioChannels.channelToFrequencyMhz(179))
    }
}
