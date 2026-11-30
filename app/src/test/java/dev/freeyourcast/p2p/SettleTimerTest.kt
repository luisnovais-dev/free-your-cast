package dev.freeyourcast.p2p

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class SettleTimerTest {

    private val cap = GroupStateMachine.MAX_SETTLE_DEFER_MS

    /** Registra as chamadas ao agendador. Não há Handler nem relógio real. */
    private class FakeDelayed : DelayedAction {
        val replaced = mutableListOf<Long>()
        var cancelled = 0
        var fire: (() -> Unit)? = null

        override fun replace(delayMs: Long, action: () -> Unit) {
            replaced += delayMs
            fire = action
        }

        override fun cancelPending() {
            cancelled++
            fire = null
        }
    }

    private fun newTimer(delayed: FakeDelayed, fired: MutableList<Int>) =
        SettleTimer(delayed, SettleBurst(cap)) { fired += 1 }

    @Test
    fun `evento do STA agenda a reavaliacao no atraso de settle`() {
        val delayed = FakeDelayed()
        val timer = newTimer(delayed, mutableListOf())
        timer.onEvent(nowMs = 0)
        assertEquals(listOf(GroupStateMachine.SETTLE_MS), delayed.replaced)
    }

    @Test
    fun `cancelar pelo caminho unico zera a rajada (F-M1, regressao)`() {
        // Antes do fix, o cancelamento removia o runnable mas não zerava a rajada. Eventos depois
        // de 10 s ficavam sem agendamento. Este teste exige o cancelamento pela porta do SettleTimer.
        val delayed = FakeDelayed()
        val timer = newTimer(delayed, mutableListOf())
        timer.onEvent(nowMs = 0)
        timer.cancel()
        assertEquals(1, delayed.cancelled)
        timer.onEvent(nowMs = 20_000)
        assertEquals(2, delayed.replaced.size)
    }

    @Test
    fun `eventos continuos param de adiar depois do teto (F-L3)`() {
        val delayed = FakeDelayed()
        val timer = newTimer(delayed, mutableListOf())
        timer.onEvent(nowMs = 0)
        timer.onEvent(nowMs = cap - 1)
        timer.onEvent(nowMs = cap)
        assertEquals(2, delayed.replaced.size)
    }

    @Test
    fun `disparo do runnable zera a rajada e reavalia`() {
        val delayed = FakeDelayed()
        val fired = mutableListOf<Int>()
        val timer = newTimer(delayed, fired)
        timer.onEvent(nowMs = 0)
        delayed.fire?.invoke()
        assertEquals(1, fired.size)
        timer.onEvent(nowMs = cap + 1)
        assertEquals(2, delayed.replaced.size)
    }

    @Test
    fun `agendamento pelo efeito usa o atraso dado e reinicia a rajada`() {
        val delayed = FakeDelayed()
        val timer = newTimer(delayed, mutableListOf())
        timer.onEvent(nowMs = 0)
        timer.scheduleSettle(delayMs = 1_000)
        assertEquals(1_000L, delayed.replaced.last())
        assertTrue(delayed.replaced.size == 2)
        timer.onEvent(nowMs = cap + 5)
        assertEquals(3, delayed.replaced.size)
    }
}
