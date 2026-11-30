package dev.freeyourcast.p2p

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class SettleBurstTest {

    private val cap = GroupStateMachine.MAX_SETTLE_DEFER_MS

    @Test
    fun `evento isolado agenda a reavaliacao`() {
        val burst = SettleBurst(cap)
        assertTrue(burst.onEvent(nowMs = 0))
    }

    @Test
    fun `eventos continuos sao adiados ate o teto e depois param de adiar (F-L3)`() {
        val burst = SettleBurst(cap)
        assertTrue(burst.onEvent(nowMs = 0))
        assertTrue(burst.onEvent(nowMs = 500))
        assertTrue(burst.onEvent(nowMs = cap - 1))
        assertFalse(burst.onEvent(nowMs = cap))
        assertFalse(burst.onEvent(nowMs = cap + 500))
    }

    @Test
    fun `cancelar a reavaliacao zera a rajada e o proximo evento agenda de novo (F-M1)`() {
        // Reprodução do F-M1: a rajada começou em 0 e o timer foi cancelado depois de 20 s.
        // Sem zerar a rajada, o evento seguinte seria descartado pelo teto.
        val burst = SettleBurst(cap)
        assertTrue(burst.onEvent(nowMs = 0))
        burst.reset()
        assertTrue(burst.onEvent(nowMs = 20_000))
    }

    @Test
    fun `reset depois do teto libera a rajada seguinte`() {
        val burst = SettleBurst(cap)
        assertTrue(burst.onEvent(nowMs = 0))
        assertFalse(burst.onEvent(nowMs = cap))
        burst.reset()
        assertTrue(burst.onEvent(nowMs = cap + 1))
    }
}
