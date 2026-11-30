package dev.freeyourcast.p2p

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Broadcast de conexão sem grupo (E2E da TV, 30/11): logo depois de criar o grupo, o sistema manda
 * CONNECTION_CHANGED sem grupo. Antes do fix, o receptor tratava isso como grupo perdido, zerava a
 * frequência própria e criava de novo. A criação dava BUSY, o grupo era removido e recriado em
 * loop (19 criações e 19 BUSY em 40 s).
 */
class NoGroupBroadcastTest {

    @Test
    fun `broadcast sem grupo com grupo proprio ativo pede confirmacao e nao zera a frequencia (loop E2E)`() {
        val m = GroupStateMachine().apply { start() }
        val create = m.reevaluate(2412).filterIsInstance<GroupEffect.CreateGroup>().single()
        m.onCreateSucceeded(create.generation, 2412)

        val effects = m.onNoGroupBroadcast(m.generation, desired = 2412)

        assertEquals(listOf(GroupEffect.ConfirmGroupAbsent(create.generation)), effects)
        assertEquals(2412, m.ownFrequencyMhz)
    }

    @Test
    fun `broadcast sem grupo sem grupo proprio segue a reavaliacao e cria no canal do STA`() {
        val m = GroupStateMachine().apply { start() }

        val effects = m.onNoGroupBroadcast(m.generation, desired = 2412)

        val create = effects.filterIsInstance<GroupEffect.CreateGroup>().single()
        assertEquals(2412, create.frequencyMhz)
    }

    @Test
    fun `broadcast sem grupo com grupo proprio e de outra geracao e descartado`() {
        val m = GroupStateMachine().apply { start() }
        val create = m.reevaluate(2412).filterIsInstance<GroupEffect.CreateGroup>().single()
        m.onCreateSucceeded(create.generation, 2412)
        val antiga = m.generation
        m.stop()

        assertTrue(m.onNoGroupBroadcast(antiga, desired = 2412).isEmpty())
    }
}
