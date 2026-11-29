package dev.freeyourcast.p2p

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.security.SecureRandom

class GroupCredentialsTest {

    @Test
    fun `SSID tem prefixo DIRECT- e cabe no limite de 32 bytes`() {
        val creds = GroupCredentials.generate(SecureRandom())
        assertTrue(creds.networkName.startsWith("DIRECT-"))
        assertTrue(creds.networkName.toByteArray(Charsets.UTF_8).size <= 32)
    }

    @Test
    fun `senha WPA2 tem entre 8 e 63 caracteres ASCII`() {
        val creds = GroupCredentials.generate(SecureRandom())
        assertTrue(creds.passphrase.length in 8..63)
        assertTrue(creds.passphrase.all { it.code in 0x21..0x7E })
    }

    @Test
    fun `cada geracao produz credenciais diferentes`() {
        val random = SecureRandom()
        val a = GroupCredentials.generate(random)
        val b = GroupCredentials.generate(random)
        assertFalse(a.passphrase == b.passphrase)
    }

    @Test
    fun `toString nao expoe a senha`() {
        val creds = GroupCredentials("DIRECT-abcd-FreeYourCast", "segredo-muito-longo")
        assertFalse(creds.toString().contains("segredo-muito-longo"))
        assertEquals("GroupCredentials(networkName=DIRECT-abcd-FreeYourCast, passphrase=***)", creds.toString())
    }
}
