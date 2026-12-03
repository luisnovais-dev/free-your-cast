package dev.freeyourcast.p2p

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Decisão D4 (b), 30/11: com o modo "Receptor deste app" ativo, o grupo do fabricante no canal do
 * STA é removido, para o grupo deste app ocupar o slot. Sem o modo, a regra F-L2 continua: grupo
 * alheio não é removido. Há um limite de remoções para não entrar em loop.
 */
class ForeignGroupRemovalTest {

    @Test
    fun `com o modo ativo, grupo alheio e removido`() {
        val m = GroupStateMachine().apply { start(); removeForeignAllowed = true }

        val effects = m.onOtherGroup(m.generation)

        assertTrue(effects.contains(GroupEffect.RemoveForeignGroup(m.generation)))
    }

    @Test
    fun `sem o modo, grupo alheio continua intocado (F-L2)`() {
        val m = GroupStateMachine().apply { start() }

        val effects = m.onOtherGroup(m.generation)

        assertFalse(effects.any { it is GroupEffect.RemoveForeignGroup })
        assertTrue(effects.contains(GroupEffect.ScheduleRetry(ChannelPolicy.WAIT_INTERVAL_MS)))
    }

    @Test
    fun `depois da remocao, a reavaliacao cria o grupo deste app`() {
        val m = GroupStateMachine().apply { start(); removeForeignAllowed = true }
        m.onOtherGroup(m.generation)

        val after = m.onRemoveDone(m.generation, desired = 2412, success = true)

        assertEquals(2412, after.filterIsInstance<GroupEffect.CreateGroup>().single().frequencyMhz)
    }

    @Test
    fun `o limite de remocoes evita loop com grupo que volta sempre`() {
        val m = GroupStateMachine().apply { start(); removeForeignAllowed = true }
        val gen = m.generation

        repeat(GroupStateMachine.MAX_FOREIGN_REMOVALS) {
            assertTrue(m.onOtherGroup(gen).any { it is GroupEffect.RemoveForeignGroup })
            m.onRemoveDone(gen, desired = 2412, success = true)
        }

        val last = m.onOtherGroup(gen)
        assertFalse(last.any { it is GroupEffect.RemoveForeignGroup })
        assertTrue(last.contains(GroupEffect.ScheduleRetry(ChannelPolicy.WAIT_INTERVAL_MS)))
    }
}
