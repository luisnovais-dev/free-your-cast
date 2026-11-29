package dev.freeyourcast.receiver

import org.junit.Assert.assertEquals
import org.junit.Test

class NotificationTextTest {

    @Test
    fun `receptor parado nao diz que esta em escuta`() {
        assertEquals(NotificationText.STOPPED, NotificationText.of(running = false, groupActive = false))
    }

    @Test
    fun `receptor rodando sem grupo aguarda o grupo`() {
        assertEquals(NotificationText.WAITING, NotificationText.of(running = true, groupActive = false))
    }

    @Test
    fun `grupo ativo so vale quando o grupo esta formado`() {
        assertEquals(NotificationText.ACTIVE, NotificationText.of(running = true, groupActive = true))
    }
}
