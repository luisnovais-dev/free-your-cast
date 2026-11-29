package dev.freeyourcast.p2p

import dev.freeyourcast.config.ConfigRepository
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ChannelPolicyTest {

    private val bssid = "38:6b:1c:37:4c:8a"
    private val follow = ConfigRepository.CHANNEL_FOLLOW_STA

    private fun sta(
        networkId: Int = 0,
        connectedMhz: Int = 0,
        bssid: String? = this.bssid,
        scan: List<StaScanEntry> = emptyList(),
    ) = StaSnapshot(networkId, bssid, connectedMhz, scan)

    // ------------------------------------------------------- operatingChoice (AC1)

    @Test
    fun `canal manual valido vence o STA`() {
        val choice = ChannelPolicy.operatingChoice(6, sta(networkId = 0, connectedMhz = 2412))
        assertEquals(2437, choice.frequencyMhz)
        assertEquals(FrequencySource.MANUAL, choice.source)
    }

    @Test
    fun `STA associado usa a frequencia atual`() {
        val choice = ChannelPolicy.operatingChoice(follow, sta(networkId = 3, connectedMhz = 2412))
        assertEquals(2412, choice.frequencyMhz)
        assertEquals(FrequencySource.STA, choice.source)
    }

    @Test
    fun `STA sem associacao usa a frequencia do scan com o mesmo BSSID`() {
        val choice = ChannelPolicy.operatingChoice(
            follow,
            sta(networkId = -1, connectedMhz = 2412, scan = listOf(StaScanEntry(bssid, 2437))),
        )
        assertEquals(2437, choice.frequencyMhz)
        assertEquals(FrequencySource.SCAN, choice.source)
    }

    @Test
    fun `scan de outro BSSID nao conta`() {
        val choice = ChannelPolicy.operatingChoice(
            follow,
            sta(networkId = -1, scan = listOf(StaScanEntry("00:11:22:33:44:55", 2437))),
        )
        assertNull(choice.frequencyMhz)
        assertEquals(FrequencySource.UNKNOWN, choice.source)
    }

    @Test
    fun `STA desconhecido devolve nulo, sem chutar canal`() {
        val choice = ChannelPolicy.operatingChoice(follow, sta(networkId = -1, bssid = null))
        assertNull(choice.frequencyMhz)
        assertEquals(FrequencySource.UNKNOWN, choice.source)
    }

    @Test
    fun `canal manual invalido cai para o STA`() {
        val choice = ChannelPolicy.operatingChoice(15, sta(networkId = 1, connectedMhz = 2412))
        assertEquals(2412, choice.frequencyMhz)
        assertEquals(FrequencySource.STA, choice.source)
    }

    @Test
    fun `frequencia zero no STA nao conta como conhecida`() {
        val choice = ChannelPolicy.operatingChoice(follow, sta(networkId = 2, connectedMhz = 0))
        assertNull(choice.frequencyMhz)
    }

    @Test
    fun `descricao da origem nao expoe BSSID nem SSID`() {
        val choice = ChannelPolicy.operatingChoice(follow, sta(networkId = 1, connectedMhz = 2412))
        val text = ChannelPolicy.describeSource(choice)
        assertEquals("origem=sta", text)
        assertFalse(text.contains(bssid))
    }

    // -------------------------------------------------------- retry (AC2)

    @Test
    fun `retry com backoff de 2, 4, 8 e 16 segundos`() {
        assertEquals(2_000L, ChannelPolicy.retryDelayMs(0))
        assertEquals(4_000L, ChannelPolicy.retryDelayMs(1))
        assertEquals(8_000L, ChannelPolicy.retryDelayMs(2))
        assertEquals(16_000L, ChannelPolicy.retryDelayMs(3))
    }

    @Test
    fun `depois do limite repete a cada 60 segundos, sem canal do driver`() {
        assertEquals(60_000L, ChannelPolicy.retryDelayMs(4))
        assertEquals(60_000L, ChannelPolicy.retryDelayMs(40))
    }

    @Test
    fun `sem frequencia a decisao e esperar, nunca criar`() {
        assertEquals(GroupDecision.Wait, ChannelPolicy.decide(frequencyMhz = null, ownFrequencyMhz = null))
        assertEquals(GroupDecision.Wait, ChannelPolicy.decide(frequencyMhz = null, ownFrequencyMhz = 2412))
    }

    // ------------------------------------------- decide (AC3 troca, AC4 sem duplicidade)

    @Test
    fun `sem grupo proprio, cria na frequencia do STA`() {
        assertEquals(GroupDecision.Create(2412), ChannelPolicy.decide(2412, ownFrequencyMhz = null))
    }

    @Test
    fun `grupo proprio na mesma frequencia fica como esta`() {
        assertEquals(GroupDecision.Keep, ChannelPolicy.decide(2412, ownFrequencyMhz = 2412))
    }

    @Test
    fun `troca de frequencia com grupo proprio recria na nova`() {
        assertEquals(GroupDecision.Recreate(2437), ChannelPolicy.decide(2437, ownFrequencyMhz = 2412))
    }

    // ----------------------------------------------- CreateGate (AC4, I2)

    @Test
    fun `tres pedidos seguidos geram uma unica criacao`() {
        val gate = CreateGate()
        assertTrue(gate.tryAcquire())
        assertFalse(gate.tryAcquire())
        assertFalse(gate.tryAcquire())
    }

    @Test
    fun `depois de liberar, um novo pedido passa`() {
        val gate = CreateGate()
        assertTrue(gate.tryAcquire())
        gate.release()
        assertTrue(gate.tryAcquire())
    }
}
