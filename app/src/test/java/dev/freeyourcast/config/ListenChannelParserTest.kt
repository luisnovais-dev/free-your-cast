package dev.freeyourcast.config

import org.junit.Assert.assertEquals
import org.junit.Test

class ListenChannelParserTest {

    @Test
    fun `valor ausente ou vazio segue o canal do STA`() {
        assertEquals(0, ListenChannelParser.parse(null))
        assertEquals(0, ListenChannelParser.parse(""))
    }

    @Test
    fun `texto nao numerico segue o canal do STA`() {
        assertEquals(0, ListenChannelParser.parse("abc"))
    }

    @Test
    fun `canal fora da faixa segue o canal do STA`() {
        assertEquals(0, ListenChannelParser.parse("15"))
        assertEquals(0, ListenChannelParser.parse("179"))
    }

    @Test
    fun `canal valido em texto vira inteiro`() {
        assertEquals(6, ListenChannelParser.parse("6"))
        assertEquals(6, ListenChannelParser.parse(" 6 "))
        assertEquals(36, ListenChannelParser.parse("36"))
    }

    @Test
    fun `canal valido ja inteiro e aceito`() {
        assertEquals(6, ListenChannelParser.parse(6))
    }

    @Test
    fun `zero explicito segue o canal do STA`() {
        assertEquals(0, ListenChannelParser.parse("0"))
    }
}
