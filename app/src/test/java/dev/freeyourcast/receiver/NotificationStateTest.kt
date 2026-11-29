package dev.freeyourcast.receiver

import org.junit.Assert.assertEquals
import org.junit.Test

class NotificationStateTest {

    @Test
    fun `receptor parado nao diz que esta em escuta`() {
        assertEquals(NotificationState.STOPPED, NotificationState.of(running = false, groupActive = false))
    }

    @Test
    fun `receptor rodando sem grupo aguarda o grupo`() {
        assertEquals(NotificationState.WAITING, NotificationState.of(running = true, groupActive = false))
    }

    @Test
    fun `grupo ativo so vale quando o grupo esta formado`() {
        assertEquals(NotificationState.ACTIVE, NotificationState.of(running = true, groupActive = true))
    }
}
